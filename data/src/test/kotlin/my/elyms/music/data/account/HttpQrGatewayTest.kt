@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package my.elyms.music.data.account

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CompletableFuture
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import my.elyms.music.data.protocol.PlaybackSourceProvider
import my.elyms.music.data.protocol.QrCookies
import my.elyms.music.data.protocol.QrRequests
import my.elyms.music.data.protocol.QrValue
import my.elyms.music.data.protocol.Signal
import my.elyms.music.data.protocol.wire
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.LyricsResult
import my.elyms.music.domain.Quality
import my.elyms.music.domain.QrLoginCommand
import my.elyms.music.domain.QrLoginState
import my.elyms.music.domain.Refusal
import my.elyms.music.sourceapi.PlaybackSourcePort
import my.elyms.music.sourceapi.PreparedPlayback
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HttpQrGatewayTest {
    @get:Rule val temp = TemporaryFolder()

    private class FakeQrSocket(
        val url: String,
        val listener: QrSocketListener
    ) : QrSocket {
        val sent = mutableListOf<ByteArray>()
        var closed = false
            private set

        override fun send(bytes: ByteArray): Boolean {
            if (closed) return false
            sent.add(bytes.copyOf())
            return true
        }

        override fun close() {
            closed = true
        }
    }

    private class FakeQrSocketFactory : QrSocketFactory {
        val opened = mutableListOf<FakeQrSocket>()
        var autoOpen = true

        override fun open(url: String, listener: QrSocketListener): QrSocket {
            val socket = FakeQrSocket(url, listener)
            opened.add(socket)
            if (autoOpen) listener.onOpen()
            return socket
        }
    }

    @Test fun createAndExchangeBuildWireRequestsAndClassifyStops() = runTest {
        val requests = mutableListOf<String>()
        val sender = AccountHttpSender { _, body, cookie ->
            assertNull(cookie)
            requests.add(body)
            val root = wire.parseToJsonElement(body).jsonObject
            val call = root.getValue("req_0").jsonObject
            when (call.getValue("method").jsonPrimitive.content) {
                "CreateQRCode" -> {
                    val comm = root.getValue("comm").jsonObject
                    assertEquals(23, comm.getValue("ct").jsonPrimitive.int)
                    assertEquals(0, comm.getValue("cv").jsonPrimitive.int)
                    val param = call.getValue("param").jsonObject
                    assertEquals("qqmusic", param.getValue("tmeAppID").jsonPrimitive.content)
                    HttpResponse(
                        200,
                        """{"code":0,"req_0":{"code":0,"data":{"qrcode":"data:image/png;base64,ZGVtbw==","qrcodeID":"qr-synthetic-1"}}}"""
                    )
                }
                "Login" -> {
                    val comm = root.getValue("comm").jsonObject
                    assertEquals(6, comm.getValue("tmeLoginType").jsonPrimitive.int)
                    val param = call.getValue("param").jsonObject
                    assertEquals(77L, param.getValue("musicid").jsonPrimitive.content.toLong())
                    assertEquals("qr-synthetic-1", param.getValue("qrCodeID").jsonPrimitive.content)
                    assertEquals("synthetic_qr_token", param.getValue("token").jsonPrimitive.content)
                    HttpResponse(
                        200,
                        """{"code":0,"req_0":{"code":0,"data":{
                            "musicid":77,"str_musicid":"77","musickey":"synthetic_session_key",
                            "encryptUin":"enc_77","loginType":2,"nick":"扫码用户"}}}"""
                    )
                }
                else -> error("Unexpected method")
            }
        }
        val gateway = HttpQrGateway(sender, FakeQrSocketFactory())
        val challenge = gateway.create("attempt-1")
        assertEquals("qr-synthetic-1", challenge.image.qrcodeID)
        assertEquals("ZGVtbw==", challenge.image.qrcode.substringAfterLast(','))

        val exchangeReq = QrRequests.exchange(
            "qr-synthetic-1",
            QrCookies(QrValue("77"), QrValue("synthetic_qr_token"))
        )
        val candidate = gateway.exchange("attempt-1", exchangeReq)
        assertEquals("77", candidate.account)
        val stored = decodeStoredSession(candidate.bytes)
        assertEquals(77L, stored.session.musicid)
        assertEquals("synthetic_session_key", stored.session.musickey)
        assertEquals("enc_77", stored.session.encryptUin)
        assertEquals("扫码用户", stored.nickname)
        assertEquals(2, requests.size)

        // 地区拒绝与挑战停机分类传播 AuthStopped
        val regionGw = HttpQrGateway(AccountHttpSender { _, _, _ -> HttpResponse(451, "") }, FakeQrSocketFactory())
        assertEquals(StopReason.REGION, runCatching { regionGw.create("a") }.exceptionOrNull().let { (it as AuthStopped).reason })

        val rateGw = HttpQrGateway(AccountHttpSender { _, _, _ -> HttpResponse(429, "") }, FakeQrSocketFactory())
        assertEquals(StopReason.RATE_LIMIT, runCatching { rateGw.create("b") }.exceptionOrNull().let { (it as AuthStopped).reason })

        val challengeGw = HttpQrGateway(
            AccountHttpSender { _, _, _ -> HttpResponse(200, """{"code":0,"req_0":{"code":20279}}""") },
            FakeQrSocketFactory()
        )
        assertEquals(StopReason.CHALLENGE, runCatching { challengeGw.create("c") }.exceptionOrNull().let { (it as AuthStopped).reason })
    }

    @Test fun mqttHandshakeSyntheticFramesAndCloseCleanup() = runTest {
        val sockets = FakeQrSocketFactory()
        val gateway = HttpQrGateway(AccountHttpSender { _, _, _ -> error("no http") }, sockets)
        val sub = QrRequests.Subscription("qr-demo-42")

        // 首次 poll 建立一条 WebSocket 并发送 MQTT 5.0 CONNECT
        assertNull(gateway.poll("attempt-a", sub))
        assertEquals(1, sockets.opened.size)
        val sock = sockets.opened.single()
        assertEquals(QrRequests.socket, sock.url)
        assertEquals(1, sock.sent.size)
        val connectPacket = sock.sent[0]
        assertEquals(0x10, connectPacket[0].toInt() and 0xFF)
        val connectUtf8 = String(connectPacket, Charsets.UTF_8)
        assertTrue(connectUtf8.contains("MQTT"))
        assertTrue(connectUtf8.contains("pass"))
        assertTrue(connectUtf8.contains("tmeAppID"))
        assertTrue(connectUtf8.contains("qr-demo-42"))

        // 注入 CONNACK(0) -> 自动发送 SUBSCRIBE
        sock.listener.onBinary(buildConnAck(0))
        assertEquals(2, sock.sent.size)
        val subscribePacket = sock.sent[1]
        assertEquals(0x82, subscribePacket[0].toInt() and 0xFF)
        val subUtf8 = String(subscribePacket, Charsets.UTF_8)
        assertTrue(subUtf8.contains("management.qrcode_login/qr-demo-42"))
        assertTrue(subUtf8.contains("tmelogin"))
        assertTrue(subUtf8.contains("unicast"))

        // 注入 SUBACK(QoS 0 granted)
        sock.listener.onBinary(buildSubAck(1, 0))
        assertNull(gateway.poll("attempt-a", sub))

        // 分片注入 scanned 推送（验证跨帧重组）与 QoS 1 cookies 推送（验证 PUBACK）
        val scannedFrame = buildPublish(
            topic = sub.topic,
            qos = 0,
            packetId = null,
            userProps = mapOf("type" to "scanned"),
            payload = ""
        )
        sock.listener.onBinary(scannedFrame.copyOfRange(0, 7))
        assertNull(gateway.poll("attempt-a", sub))
        sock.listener.onBinary(scannedFrame.copyOfRange(7, scannedFrame.size))

        val cookiesFrame = buildPublish(
            topic = sub.topic,
            qos = 1,
            packetId = 9,
            userProps = mapOf("type" to "cookies"),
            payload = """{"cookies":{"qqmusic_uin":{"value":"77"},"qqmusic_key":{"value":"synthetic_qr_key"}}}"""
        )
        sock.listener.onBinary(cookiesFrame)
        assertEquals(3, sock.sent.size)
        assertArrayEquals(byteArrayOf(0x40, 0x02, 0x00, 0x09), sock.sent[2])

        val first = requireNotNull(gateway.poll("attempt-a", sub))
        assertEquals("attempt-a", first.attemptId)
        assertEquals("scanned", first.type)

        val second = requireNotNull(gateway.poll("attempt-a", sub))
        assertEquals("attempt-a", second.attemptId)
        assertEquals("cookies", second.type)
        assertEquals("77", second.payload.cookies?.qqmusic_uin?.value)
        assertEquals("synthetic_qr_key", second.payload.cookies?.qqmusic_key?.value)

        // close 后立即关闭底层连接，幂等且不再重开
        gateway.close("attempt-a")
        gateway.close("attempt-a")
        assertTrue(sock.closed)
        assertNull(gateway.poll("attempt-a", sub))
        assertEquals(1, sockets.opened.size)
    }

    @Test fun socketErrorsAndMalformedFramesProduceClassifiedSignals() = runTest {
        val sockets = FakeQrSocketFactory()
        val gateway = HttpQrGateway(AccountHttpSender { _, _, _ -> error("no http") }, sockets)
        val sub = QrRequests.Subscription("qr-err-1")

        assertNull(gateway.poll("a-region", sub))
        sockets.opened.last().listener.onFailure(451)
        val regionEvent = requireNotNull(gateway.poll("a-region", sub))
        assertTrue(Signal.REGION in regionEvent.signals)

        assertNull(gateway.poll("a-rate", sub))
        sockets.opened.last().listener.onFailure(429)
        val rateEvent = requireNotNull(gateway.poll("a-rate", sub))
        assertTrue(Signal.RATE_LIMIT in rateEvent.signals)

        assertNull(gateway.poll("a-malformed", sub))
        sockets.opened.last().listener.onBinary(byteArrayOf(0x36, 0x02, 0x00, 0x00)) // QoS 3 非法
        val badEvent = requireNotNull(gateway.poll("a-malformed", sub))
        assertTrue(Signal.MALFORMED in badEvent.signals)

        gateway.close()
        assertTrue(sockets.opened.all { it.closed })
    }

    private fun legacyGateway(sockets: QrSocketFactory): QrGatewayFactory =
        { sender, io, now ->
            HttpQrGateway(sender, sockets, ioDispatcher = io, now = now)
        }

    private fun TestScope.qrRuntime(
        vault: AccountVault = AccountVault(MemoryStore(), TestKeys()),
        status: Int = 200,
        sockets: QrSocketFactory = FakeQrSocketFactory(),
        limitMs: Long = 45
    ) = AccountRuntime.assemble(
        vault = vault,
        sender = AccountHttpSender { _, _, _ ->
            HttpResponse(status, """{"code":0,"req_0":{"code":0,"data":{"qrcode":"ZGVtbw==","qrcodeID":"demo"}}}""")
        },
        qrGatewayFactory = legacyGateway(sockets),
        workerScope = this,
        now = { testScheduler.currentTime },
        spec = PollSpec(intervalMs = 10, limitMs = limitMs),
        ioDispatcher = StandardTestDispatcher(testScheduler)
    )

    @Test fun socketLossAfterScanResubscribesOnNextPollAndIgnoresLateFrames() = runTest {
        val sockets = FakeQrSocketFactory()
        val runtime = qrRuntime(sockets = sockets, limitMs = 80)
        val qr = runtime.newQrLogin()
        qr.submit(QrLoginCommand.Start)
        val start = qr.snapshot
        advanceTimeBy(11)
        val first = sockets.opened.single()
        val topic = QrRequests.Subscription("demo").topic
        first.listener.onBinary(buildConnAck(0))
        first.listener.onBinary(buildSubAck(1, 0))
        first.listener.onBinary(buildPublish(topic, 0, null, mapOf("type" to "scanned"), ""))
        first.listener.onFailure(null)
        advanceTimeBy(20)
        assertEquals(QrLoginState.Scanned, qr.snapshot.state)
        assertTrue(first.closed)
        assertEquals(1, sockets.opened.size)
        assertSame(qr, runtime.newQrLogin())
        advanceTimeBy(10)
        assertEquals(2, sockets.opened.size)
        val second = sockets.opened.last()
        second.listener.onBinary(buildConnAck(0))
        second.listener.onBinary(buildSubAck(1, 0))
        assertArrayEquals(first.sent[1], second.sent[1])
        first.listener.onBinary(buildPublish(topic, 0, null, mapOf("type" to "timeout"), ""))
        second.listener.onBinary(buildPublish(topic, 0, null, mapOf("type" to "canceled"), ""))
        advanceUntilIdle()
        assertEquals(QrLoginState.Cancelled, qr.snapshot.state)
        assertEquals(start.attemptId, qr.snapshot.attemptId)
        assertEquals(start.expiresAtMs, qr.snapshot.expiresAtMs)
        assertTrue(second.closed)
        assertEquals(2, sockets.opened.size)
    }

    @Test fun socketRetryDoesNotSurviveGenerationChangeOrCancellation() = runTest {
        for (cancel in listOf(false, true)) {
            val vault = AccountVault(MemoryStore(), TestKeys())
            val sockets = FakeQrSocketFactory()
            val runtime = qrRuntime(vault, sockets = sockets)
            val qr = runtime.newQrLogin()
            qr.submit(QrLoginCommand.Start)
            advanceTimeBy(11)
            sockets.opened.single().listener.onFailure(null)
            advanceTimeBy(10)
            assertSame(qr, runtime.newQrLogin())
            if (cancel) qr.submit(QrLoginCommand.Cancel(requireNotNull(qr.snapshot.attemptId)))
            else vault.login(0, "other", Channel.QQ_OAUTH, byteArrayOf(1))
            advanceUntilIdle()
            assertEquals(if (cancel) QrLoginState.Cancelled else QrLoginState.Interrupted, qr.snapshot.state)
            assertTrue(sockets.opened.single().closed)
            assertEquals(QrLoginState.Idle, runtime.newQrLogin().snapshot.state)
        }
    }

    @Test fun explicitSocketStopsNeverResubscribe() = runTest {
        fun checkStop(expected: QrLoginState, stop: (QrSocketListener) -> Unit) {
            val sockets = FakeQrSocketFactory()
            val qr = qrRuntime(sockets = sockets).newQrLogin()
            qr.submit(QrLoginCommand.Start)
            advanceTimeBy(11)
            val listener = sockets.opened.single().listener
            stop(listener)
            listener.onFailure(null)
            advanceUntilIdle()
            assertEquals(expected, qr.snapshot.state)
            assertTrue(sockets.opened.single().closed)
        }
        checkStop(QrLoginState.ChallengeStopped) { it.onFailure(429) }
        checkStop(QrLoginState.ChallengeStopped) { it.onFailure(451) }
        checkStop(QrLoginState.Interrupted) { it.onFailure(403) }
        checkStop(QrLoginState.Interrupted) { it.onFailure(null, SSLHandshakeException("test")) }
        checkStop(QrLoginState.Interrupted) { it.onFailure(null, IllegalStateException()) }
        checkStop(QrLoginState.Interrupted) { it.onBinary(buildConnAck(0x87)) }
        checkStop(QrLoginState.Interrupted) { it.onBinary(buildSubAck(1, 0x87)) }
        checkStop(QrLoginState.Interrupted) { it.onBinary(byteArrayOf(0xE0.toByte(), 0)) }
        checkStop(QrLoginState.Interrupted) { it.onClosed() }
    }

    @Test fun socketOpenAndCallbackFailuresShareOneRetryBudget() = runTest {
        val sockets = FakeQrSocketFactory()
        var opens = 0
        val factory = QrSocketFactory { url, listener ->
            if (++opens == 1) throw IOException()
            sockets.open(url, listener)
        }
        val qr = qrRuntime(sockets = factory, limitMs = 100).newQrLogin()
        qr.submit(QrLoginCommand.Start)
        advanceTimeBy(21)
        sockets.opened.single().listener.onFailure(null, SocketTimeoutException())
        advanceTimeBy(20)
        assertEquals(2, sockets.opened.size)
        sockets.opened.last().listener.onFailure(null, IOException())
        advanceUntilIdle()
        assertEquals(3, opens)
        assertEquals(QrLoginState.Interrupted, qr.snapshot.state)
        assertTrue(sockets.opened.all { it.closed })
    }

    @Test fun closingGatewayAloneDoesNotCancelJobOrReopenSocket() = runTest {
        val sockets = FakeQrSocketFactory()
        val gateway = HttpQrGateway(
            AccountHttpSender { _, _, _ ->
                HttpResponse(200, """{"code":0,"req_0":{"code":0,"data":{"qrcode":"ZGVtbw==","qrcodeID":"demo"}}}""")
            }, sockets, ioDispatcher = StandardTestDispatcher(testScheduler), now = { testScheduler.currentTime }
        )
        val qr = QrLoginMachine(this, AccountVault(MemoryStore(), TestKeys()), gateway,
            CandidateVerifier { error("no candidate") }, PollSpec(10, 45), now = { testScheduler.currentTime })
        qr.submit(QrLoginCommand.Start)
        advanceTimeBy(11)
        gateway.close()
        assertTrue(qr.canReattach())
        advanceUntilIdle()
        assertEquals(QrLoginState.Expired, qr.snapshot.state)
        assertTrue(sockets.opened.single().closed)
    }

    @Test fun runtimeReattachmentRejectsUnreadableVaultAndReturnsFreshIdle() = runTest {
        val backing = MemoryStore()
        var unavailable = false
        val vault = AccountVault(object : VaultStore by backing {
            override fun read(): VaultImage {
                if (unavailable) throw IOException()
                return backing.read()
            }
        }, TestKeys())
        val runtime = qrRuntime(vault)
        val qr = runtime.newQrLogin()
        qr.submit(QrLoginCommand.Start)
        advanceTimeBy(11)
        unavailable = true
        val next = runtime.newQrLogin()
        assertEquals(QrLoginState.Interrupted, qr.snapshot.state)
        assertNotSame(qr, next)
        assertEquals(QrLoginState.Idle, next.snapshot.state)
        next.submit(QrLoginCommand.Start)
        assertEquals(QrLoginState.Interrupted, next.snapshot.state)
        assertNull(next.snapshot.attemptId)
        unavailable = false
        assertEquals(QrLoginState.Idle, runtime.newQrLogin().snapshot.state)
        assertEquals(0L, vault.pointer().generation)
    }

    @Test fun runtimeReattachesToSameAttemptWithoutRestartingItsDeadline() = runTest {
        val runtime = qrRuntime()
        val qr = runtime.newQrLogin()
        assertSame(qr, runtime.newQrLogin())
        qr.submit(QrLoginCommand.Start)
        val id = requireNotNull(qr.snapshot.attemptId)
        val deadline = qr.snapshot.expiresAtMs
        assertSame(qr, runtime.newQrLogin())
        val lookups = List(8) {
            CompletableFuture.runAsync { repeat(50) { assertSame(qr, runtime.newQrLogin()) } }
        }
        advanceTimeBy(11)
        lookups.forEach { it.join() }
        val restored = runtime.newQrLogin()
        assertSame(qr, restored)
        assertEquals(QrLoginState.ChallengeReady, restored.snapshot.state)
        assertEquals(id, restored.snapshot.attemptId)
        assertEquals(deadline, restored.snapshot.expiresAtMs)
        restored.submit(QrLoginCommand.Cancel(id))
    }

    @Test fun runtimeReplacesCancelledAttemptAndIgnoresItsLateCancel() = runTest {
        val runtime = qrRuntime()
        val qr = runtime.newQrLogin()
        qr.submit(QrLoginCommand.Start)
        runCurrent()
        val id = requireNotNull(qr.snapshot.attemptId)
        qr.submit(QrLoginCommand.Cancel(id))
        assertEquals(QrLoginState.Cancelled, qr.snapshot.state)
        val next = runtime.newQrLogin()
        assertNotSame(qr, next)
        next.submit(QrLoginCommand.Start)
        val nextId = requireNotNull(next.snapshot.attemptId)
        assertNotEquals(id, nextId)
        next.submit(QrLoginCommand.Cancel(id))
        assertSame(next, runtime.newQrLogin())
        next.submit(QrLoginCommand.Cancel(nextId))
    }

    @Test fun runtimeReplacesExpiredInterruptedAndStoppedAttempts() = runTest {
        for ((status, terminal) in listOf(
            200 to QrLoginState.Expired,
            500 to QrLoginState.Interrupted,
            429 to QrLoginState.ChallengeStopped
        )) {
            val runtime = qrRuntime(status = status)
            val qr = runtime.newQrLogin()
            qr.submit(QrLoginCommand.Start)
            advanceUntilIdle()
            assertEquals(terminal, qr.snapshot.state)
            val next = runtime.newQrLogin()
            assertNotSame(qr, next)
            assertEquals(QrLoginState.Idle, next.snapshot.state)
        }
    }

    @Test fun runtimeUsesGenerationAtStartAndRejectsOldAttemptBeforeNextPoll() = runTest {
        val vault = AccountVault(MemoryStore(), TestKeys())
        val runtime = qrRuntime(vault)
        val qr = runtime.newQrLogin()
        val first = vault.login(0, "first", Channel.QQ_OAUTH, byteArrayOf(1))
        qr.submit(QrLoginCommand.Start)
        runCurrent()
        assertSame(qr, runtime.newQrLogin())
        assertTrue(vault.logout(first.generation))
        val guest = runtime.newQrLogin()
        assertNotSame(qr, guest)
        assertEquals(QrLoginState.Interrupted, qr.snapshot.state)

        guest.submit(QrLoginCommand.Start)
        runCurrent()
        vault.login(vault.pointer().generation, "second", Channel.QQ_OAUTH, byteArrayOf(2))
        assertNotSame(guest, runtime.newQrLogin())
        assertEquals(QrLoginState.Interrupted, guest.snapshot.state)
    }

    @Test fun endToEndAccountRuntimeQrLoginCatalogLyricsAndControlledSources() = runTest {
        val dir = temp.newFolder("runtime-e2e")
        val keys = TestKeys()
        val vault = AccountVault(FileVaultStore(dir), keys)
        val sockets = FakeQrSocketFactory()
        val sender = AccountHttpSender { _, body, cookie ->
            val root = wire.parseToJsonElement(body).jsonObject
            val call = root.getValue("req_0").jsonObject
            val method = call.getValue("method").jsonPrimitive.content
            when (method) {
                "CreateQRCode" -> HttpResponse(
                    200,
                    """{"code":0,"req_0":{"code":0,"data":{"qrcode":"data:image/png;base64,ZGVtbw==","qrcodeID":"qr-e2e"}}}"""
                )
                "Login" -> HttpResponse(
                    200,
                    """{"code":0,"req_0":{"code":0,"data":{
                        "musicid":505,"str_musicid":"505","musickey":"synthetic_e2e_key",
                        "encryptUin":"enc_505","loginType":2}}}"""
                )
                "CgiGetDiss" -> {
                    assertTrue(requireNotNull(cookie).contains("qm_keyst=synthetic_e2e_key"))
                    HttpResponse(
                        200,
                        """{"code":0,"req_0":{"code":0,"data":{
                            "dirinfo":{"id":10,"dirid":201,"title":"我喜欢","uin":"505","creator":{"musicid":505,"nick":"银拾测试"}},
                            "songlist":[{"id":1234,"mid":"mid1234","title":"合成曲目"}],
                            "songlist_size":1,"total_song_num":1,"hasmore":0,"code":0,"subcode":0}}}"""
                    )
                }
                "GetPlaylistByUin" -> {
                    assertTrue(requireNotNull(cookie).contains("qm_keyst=synthetic_e2e_key"))
                    HttpResponse(
                        200,
                        """{"code":0,"req_0":{"code":0,"data":{
                            "total":1,"bFinish":true,
                            "v_playlist":[{"tid":20,"dirId":2,"dirName":"私有歌单","songNum":1,"uin":"505","creator":{"musicid":505,"nick":"银拾测试"}}]}}}"""
                    )
                }
                "GetPlayLyricInfo" -> {
                    assertTrue(requireNotNull(cookie).contains("qm_keyst=synthetic_e2e_key"))
                    HttpResponse(
                        200,
                        """{"code":0,"req_0":{"code":0,"data":{"songID":1234,"lyric":""}}}"""
                    )
                }
                "UrlGetVkey" -> {
                    assertTrue(requireNotNull(cookie).contains("qm_keyst=synthetic_e2e_key"))
                    val param = call.getValue("param").jsonObject
                    assertEquals("505", param.getValue("uin").jsonPrimitive.content)
                    HttpResponse(
                        200,
                        """{"code":0,"req_0":{"code":0,"data":{"retcode":0,"sip":[],"midurlinfo":[]}}}"""
                    )
                }
                else -> error("Unexpected method $method")
            }
        }

        val dispatcher = StandardTestDispatcher(testScheduler)
        var locateCalls = 0
        val testSourceProvider = object : PlaybackSourceProvider {
            override fun create(api: my.elyms.music.data.protocol.PlaybackApi, allowDisk: Boolean): PlaybackSourcePort =
                PlaybackSourcePort { _, _ ->
                    api.locate("mid1234", 0, "C400mid1234.m4a")
                    locateCalls++
                    PreparedPlayback.Rejected(Refusal.UNCONFIRMED)
                }
        }
        val runtime = AccountRuntime.assemble(
            vault = vault,
            sender = sender,
            qrGatewayFactory = legacyGateway(sockets),
            workerScope = this,
            now = { testScheduler.currentTime },
            spec = PollSpec(intervalMs = 10, limitMs = 200),
            ioDispatcher = dispatcher,
            sourceProvider = testSourceProvider
        )
        assertNull(runtime.accounts.current())

        val qr = runtime.newQrLogin()
        qr.submit(QrLoginCommand.Start)
        runCurrent()
        assertEquals(QrLoginState.ChallengeReady, qr.snapshot.state)

        // 第一次 poll 打开 WebSocket
        advanceTimeBy(11)
        val sock = sockets.opened.single()
        sock.listener.onBinary(buildConnAck(0))
        sock.listener.onBinary(buildSubAck(1, 0))
        sock.listener.onBinary(
            buildPublish("management.qrcode_login/qr-e2e", 0, null, mapOf("type" to "scanned"), "")
        )
        advanceTimeBy(11)
        assertEquals(QrLoginState.Scanned, qr.snapshot.state)
        assertSame(qr, runtime.newQrLogin())

        sock.listener.onBinary(
            buildPublish(
                "management.qrcode_login/qr-e2e",
                0,
                null,
                mapOf("type" to "cookies"),
                """{"cookies":{"qqmusic_uin":{"value":"505"},"qqmusic_key":{"value":"synthetic_qr_t"}}}"""
            )
        )
        advanceTimeBy(11)
        runCurrent()
        // 核验归属后必须停在 CandidateConfirm 展示候选昵称，未经本人显式确认不得提交
        assertEquals(QrLoginState.CandidateConfirm, qr.snapshot.state)
        assertEquals("银拾测试", qr.snapshot.candidateNickname)
        val attemptId = requireNotNull(qr.snapshot.attemptId)
        val candidateToken = requireNotNull(qr.snapshot.candidateToken)
        assertNull(runtime.accounts.current())

        // 提交绑定本次尝试与候选的显式确认命令后才提交并发布昵称
        val restored = runtime.newQrLogin()
        assertSame(qr, restored)
        restored.submit(QrLoginCommand.ConfirmCandidate(attemptId, candidateToken))
        advanceUntilIdle()
        assertEquals(QrLoginState.Committed, qr.snapshot.state)
        assertTrue(sock.closed)
        val next = runtime.newQrLogin()
        assertNotSame(qr, next)
        assertEquals(QrLoginState.Idle, next.snapshot.state)
        assertEquals(QrLoginState.Committed, qr.snapshot.state)

        val current = requireNotNull(runtime.accounts.current())
        assertEquals(AccountScope("505", 1L), current.scope)
        assertEquals("银拾测试", current.nickname)

        // 实名目录、歌词与不透明同代取源端口全部按同代鉴权工作
        val lists = runtime.catalog.playlists(current.scope)
        assertEquals(1, lists.items.size)
        assertEquals("私有歌单", lists.items.single().title)
        assertEquals(LyricsResult.NoLyrics, runtime.lyrics.lyrics(current.scope, 1234L))
        val prepared = runtime.sources(current.scope).prepare(1234L, Quality.STANDARD)
        assertTrue(prepared is PreparedPlayback.Rejected)
        assertEquals(1, locateCalls)

        // 歌词内部会切换真实线程。扫码使用单独的虚拟时钟，避免等待歌词时自动跳到过期。
        val worker = TestScope()
        val concurrent = AccountRuntime.assemble(
            vault, sender, legacyGateway(sockets), worker, now = { worker.testScheduler.currentTime },
            ioDispatcher = Dispatchers.Unconfined
        )
        val live = concurrent.newQrLogin()
        live.submit(QrLoginCommand.Start)
        worker.advanceTimeBy(1501)
        assertEquals(QrLoginState.ChallengeReady, live.snapshot.state)
        val beforeReads = vault.pointer()
        val account = async(Dispatchers.Default) { concurrent.accounts.current() }
        val playlists = async(Dispatchers.Default) { concurrent.catalog.playlists(current.scope) }
        val lyrics = async(Dispatchers.Default) { concurrent.lyrics.lyrics(current.scope, 1234L) }
        assertEquals(current.scope, account.await()?.scope)
        assertEquals(1, playlists.await().items.size)
        assertEquals(LyricsResult.NoLyrics, lyrics.await())
        assertEquals(beforeReads, vault.pointer())
        assertSame(live, concurrent.newQrLogin())
        live.submit(QrLoginCommand.Cancel(requireNotNull(live.snapshot.attemptId)))
        worker.advanceUntilIdle()
        assertTrue(sockets.opened.last().closed)

        // 注销后同代能力失效且密钥清除
        runtime.accounts.logout(current.scope)
        assertNull(runtime.accounts.current())
        assertTrue(keys.aliases().isEmpty())
    }

    @Test fun longWaitSendsMqttKeepAlivePingReqAndStopsSendingAfterClose() = runTest {
        var clockMs = 0L
        val sockets = FakeQrSocketFactory()
        val gateway = HttpQrGateway(
            sender = AccountHttpSender { _, _, _ -> error("no http") },
            socketFactory = sockets,
            now = { clockMs },
            keepAliveIntervalMs = 25_000L
        )
        val sub = QrRequests.Subscription("qr-keepalive-120s")

        assertNull(gateway.poll("a-long", sub))
        val sock = sockets.opened.single()
        sock.listener.onBinary(buildConnAck(0))
        sock.listener.onBinary(buildSubAck(1, 0))
        // 已发送 CONNECT + SUBSCRIBE
        assertEquals(2, sock.sent.size)

        var pingCount = 0
        var lastSeenSent = sock.sent.size
        while (clockMs < 115_000L) {
            clockMs += 1_500L
            assertNull(gateway.poll("a-long", sub))
            while (lastSeenSent < sock.sent.size) {
                val packet = sock.sent[lastSeenSent++]
                assertArrayEquals(byteArrayOf(0xC0.toByte(), 0x00), packet)
                pingCount++
                // 模拟服务端回包 PINGRESP，确认不产生伪造业务事件
                sock.listener.onBinary(byteArrayOf(0xD0.toByte(), 0x00))
            }
        }
        assertTrue("Expected at least 4 MQTT PINGREQ packets over 115s, got $pingCount", pingCount >= 4)

        // 关闭后继续推进合成时钟与轮询，不再发送任何包
        gateway.close("a-long")
        val countAtClose = sock.sent.size
        assertTrue(sock.closed)
        repeat(40) {
            clockMs += 1_500L
            assertNull(gateway.poll("a-long", sub))
        }
        assertEquals(countAtClose, sock.sent.size)
    }

    private fun buildConnAck(reasonCode: Int): ByteArray = byteArrayOf(
        0x20, 3, 0x00, reasonCode.toByte(), 0x00
    )

    private fun buildSubAck(packetId: Int, reasonCode: Int): ByteArray = byteArrayOf(
        0x90.toByte(), 4,
        ((packetId ushr 8) and 0xFF).toByte(),
        (packetId and 0xFF).toByte(),
        0x00,
        reasonCode.toByte()
    )

    private fun buildPublish(
        topic: String,
        qos: Int,
        packetId: Int?,
        userProps: Map<String, String>,
        payload: String
    ): ByteArray {
        val props = ByteArrayOutputStream()
        for ((k, v) in userProps) {
            props.write(0x26)
            props.writeMqttString(k)
            props.writeMqttString(v)
        }
        val propBytes = props.toByteArray()

        val body = ByteArrayOutputStream()
        body.writeMqttString(topic)
        if (qos > 0) {
            val id = requireNotNull(packetId)
            body.write((id ushr 8) and 0xFF)
            body.write(id and 0xFF)
        }
        body.writeVbi(propBytes.size)
        body.write(propBytes)
        body.write(payload.encodeToByteArray())
        val bodyBytes = body.toByteArray()

        val frame = ByteArrayOutputStream()
        frame.write(0x30 or ((qos and 0x03) shl 1))
        frame.writeVbi(bodyBytes.size)
        frame.write(bodyBytes)
        return frame.toByteArray()
    }

    private fun ByteArrayOutputStream.writeMqttString(text: String) {
        val bytes = text.encodeToByteArray()
        write((bytes.size ushr 8) and 0xFF)
        write(bytes.size and 0xFF)
        write(bytes)
    }

    private fun ByteArrayOutputStream.writeVbi(value: Int) {
        var x = value
        do {
            var encoded = x and 0x7F
            x = x ushr 7
            if (x > 0) encoded = encoded or 0x80
            write(encoded)
        } while (x > 0)
    }
}
