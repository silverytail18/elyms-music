package my.elyms.music.data.account

import java.security.GeneralSecurityException
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.SecretKey
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import my.elyms.music.data.catalog.CatalogFailure
import my.elyms.music.data.catalog.CatalogOwner
import my.elyms.music.data.protocol.Call
import my.elyms.music.data.protocol.ResultKind
import my.elyms.music.data.protocol.Session
import my.elyms.music.data.protocol.body
import my.elyms.music.data.protocol.wire
import my.elyms.music.domain.AccountScope
import org.junit.Assert.*
import org.junit.Test

class VaultAccountPortTest {
    private val keys = TestKeys()
    private val store = MemoryStore()
    private val vault = AccountVault(store, keys)
    private val port = VaultAccountPort(vault)

    private fun syntheticSession(
        musicid: Long = 77L,
        musickey: String = "synthetic_musickey_v1",
        encryptUin: String? = "enc_77",
        loginType: Int? = 2
    ) = Session(
        musicid = musicid,
        musickey = musickey,
        str_musicid = musicid.toString(),
        encryptUin = encryptUin,
        loginType = loginType
    )

    private fun loginSynthetic(
        musicid: Long = 77L,
        nickname: String? = "合成测试用户",
        musickey: String = "synthetic_musickey_v1",
        encryptUin: String? = "enc_77"
    ): AccountScope {
        val active = vault.login(
            expectedGeneration = vault.pointer().generation,
            account = musicid.toString(),
            channel = Channel.QR,
            bytes = encodeStoredSession(syntheticSession(musicid, musickey, encryptUin), nickname)
        )
        return AccountScope(requireNotNull(active.accountKey), active.generation)
    }

    @Test fun currentAndCatalogOwnerMatchActiveGenerationAndHideSecrets() = runTest {
        assertNull(port.current())
        assertNull(port.catalogOwner())
        assertNull(port.currentScope())

        val scope = loginSynthetic()
        val snapshot = requireNotNull(port.current())
        assertEquals(scope, snapshot.scope)
        assertEquals("合成测试用户", snapshot.nickname)
        assertFalse(snapshot.toString().contains("synthetic_musickey_v1"))

        assertEquals(CatalogOwner(scope, "77", "enc_77"), port.catalogOwner())
        assertEquals(scope, port.currentScope())
    }

    @Test fun logoutRejectsWrongGenerationAndWrongAccountWithoutDestroyingSession() = runTest {
        val scope = loginSynthetic(musicid = 77L)

        // 错代次拒绝
        assertTrue(
            runCatching { port.logout(scope.copy(generation = scope.generation + 1)) }
                .exceptionOrNull() is IllegalStateException
        )
        // 错账号键但同代次也必须拒绝
        assertTrue(
            runCatching { port.logout(AccountScope("88", scope.generation)) }
                .exceptionOrNull() is IllegalStateException
        )

        // 原会话完好
        assertEquals(scope, port.current()?.scope)
        assertEquals(setOf(KEY_PREFIX + scope.generation), keys.aliases())
    }

    @Test fun logoutDestroysVaultKeyAndRevokesReads() = runTest {
        val scope = loginSynthetic(musicid = 77L)
        port.logout(scope)

        assertNull(port.current())
        assertNull(port.catalogOwner())
        assertNull(port.currentScope())
        assertTrue(keys.aliases().isEmpty())
        assertEquals(State.INACTIVE, vault.pointer().state)
        assertEquals(scope.generation + 1, vault.pointer().generation)

        // 重复注销旧代次被拒绝
        assertTrue(
            runCatching { port.logout(scope) }.exceptionOrNull() is IllegalStateException
        )
    }

    @Test fun authorizedPostInjectsCredentialsAndRejectsStaleScopeWithoutAnonymousFallback() = runTest {
        val calls = AtomicInteger(0)
        var capturedBody: String? = null
        var capturedCookie: String? = null
        val sender = AccountHttpSender { _, body, cookie ->
            calls.incrementAndGet()
            capturedBody = body
            capturedCookie = cookie
            HttpResponse(200, """{"code":0,"req_0":{"code":0,"data":{"ok":true}}}""")
        }

        val sampleRequest = Call("music.demo.Svr", "TestMethod", mapOf("x" to 1)).body()

        // 未登录态直接拒绝，不发起任何网络发送（严禁回退匿名）
        val guestAttempt = AuthorizedPost(vault, AccountScope("77", 1L), sender)
        val beforeLoginError = runCatching { guestAttempt.send(sampleRequest) }.exceptionOrNull()
        assertTrue(beforeLoginError is CatalogFailure)
        assertEquals(ResultKind.NeedsReview, (beforeLoginError as CatalogFailure).kind)
        assertEquals(0, calls.get())

        // 登录后同代发送成功并携带 Cookie 与 comm 鉴权材料
        val scope1 = loginSynthetic(musicid = 77L, musickey = "synthetic_token_abc", encryptUin = "enc_77")
        val postGen1 = AuthorizedPost(vault, scope1, sender)
        val okReply = postGen1.send(sampleRequest)
        assertTrue(okReply.contains("\"ok\":true"))
        assertEquals(1, calls.get())
        val parsedComm = wire.parseToJsonElement(requireNotNull(capturedBody)).jsonObject
            .getValue("comm").jsonObject
        assertEquals("77", parsedComm.getValue("uin").jsonPrimitive.content)
        assertEquals("synthetic_token_abc", parsedComm.getValue("authst").jsonPrimitive.content)
        assertEquals("enc_77", parsedComm.getValue("euin").jsonPrimitive.content)
        val cookie = requireNotNull(capturedCookie)
        assertTrue(cookie.contains("uin=77"))
        assertTrue(cookie.contains("qm_keyst=synthetic_token_abc"))
        assertTrue(cookie.contains("qqmusic_key=synthetic_token_abc"))

        // 错代次与错账号均被直接拒绝，绝不调用 sender（不回退匿名）
        for (wrong in listOf(scope1.copy(generation = 99L), AccountScope("88", scope1.generation))) {
            val err = runCatching { AuthorizedPost(vault, wrong, sender).send(sampleRequest) }.exceptionOrNull()
            assertTrue(err is CatalogFailure)
            assertEquals(ResultKind.NeedsReview, (err as CatalogFailure).kind)
        }
        assertEquals(1, calls.get())

        // 退出后原代 AuthorizedPost 立即拒绝，绝不回退匿名
        port.logout(scope1)
        val afterLogoutError = runCatching { postGen1.send(sampleRequest) }.exceptionOrNull()
        assertTrue(afterLogoutError is CatalogFailure)
        assertEquals(ResultKind.NeedsReview, (afterLogoutError as CatalogFailure).kind)
        assertEquals(1, calls.get())

        // 切新代后，旧代 postGen1 依然拒绝，不触达网络
        loginSynthetic(musicid = 77L, musickey = "synthetic_token_new")
        val afterReloginError = runCatching { postGen1.send(sampleRequest) }.exceptionOrNull()
        assertTrue(afterReloginError is CatalogFailure)
        assertEquals(ResultKind.NeedsReview, (afterReloginError as CatalogFailure).kind)
        assertEquals(1, calls.get())
    }

    @Test fun authorizedPostRejectsInFlightGenerationSwitch() = runTest {
        val scope1 = loginSynthetic(musicid = 77L, musickey = "synthetic_token_inflight")
        val sender = AccountHttpSender { _, _, _ ->
            // 模拟请求在途期间注销
            assertTrue(vault.logout(scope1.generation))
            HttpResponse(200, """{"code":0,"req_0":{"code":0,"data":{"ok":true}}}""")
        }
        val err = runCatching {
            AuthorizedPost(vault, scope1, sender).send(Call("music.demo.Svr", "Test", mapOf("a" to 1)).body())
        }.exceptionOrNull()
        assertTrue(err is CatalogFailure)
        assertEquals(ResultKind.NeedsReview, (err as CatalogFailure).kind)
    }

    @Test fun candidateProbeUsesBorrowedCandidateOnlyDoesNotAutoConfirmAndPropagatesAuthStopped() {
        // 先登录旧会话 11，确保探针绝不借用活动会话
        loginSynthetic(musicid = 11L, musickey = "active_session_secret_11")

        val seenCookies = mutableListOf<String>()
        val sender = AccountHttpSender { _, body, cookie ->
            seenCookies.add(requireNotNull(cookie))
            val req = wire.parseToJsonElement(body).jsonObject.getValue("req_0").jsonObject
            val method = req.getValue("method").jsonPrimitive.content
            when (method) {
                "CgiGetDiss" -> HttpResponse(
                    200,
                    """{"code":0,"req_0":{"code":0,"data":{
                        "dirinfo":{"id":10,"dirid":201,"title":"我喜欢","uin":"99","creator":{"musicid":99,"nick":"候选昵称"}},
                        "songlist":[],"songlist_size":0,"total_song_num":0,"hasmore":0,"code":0,"subcode":0}}}"""
                )
                "GetPlaylistByUin" -> HttpResponse(
                    200,
                    """{"code":0,"req_0":{"code":0,"data":{
                        "total":1,"bFinish":true,
                        "v_playlist":[{"tid":20,"dirId":2,"dirName":"私有歌单","songNum":0,"uin":"99","creator":{"musicid":99,"nick":"候选昵称"}}]}}}"""
                )
                else -> error("Unexpected method $method")
            }
        }
        val probe = MusicuCandidateProbe(sender)
        val candidate = Candidate(
            "99",
            encodeStoredSession(syntheticSession(musicid = 99L, musickey = "candidate_only_secret_99", encryptUin = "enc_99"))
        )

        val evidence = requireNotNull(probe.read(candidate))
        assertEquals("99", evidence.account)
        // 探针绝不代用户自动确认
        assertFalse(evidence.userConfirmed)
        val verifier = CandidateVerifier(probe)
        assertFalse(verifier.verify(candidate))
        val verified = requireNotNull(verifier.verifyOwnership(candidate))
        assertEquals("候选昵称", verified.nickname)
        assertFalse(verifier.verifyConfirmed(candidate, verified, userConfirmed = false))
        assertTrue(verifier.verifyConfirmed(candidate, verified, userConfirmed = true))
        assertTrue(seenCookies.all { it.contains("candidate_only_secret_99") && !it.contains("active_session_secret_11") })

        // HTTP 451 / 429 立即传播 AuthStopped
        val regionProbe = MusicuCandidateProbe(AccountHttpSender { _, _, _ -> HttpResponse(451, "") })
        val regionStop = assertThrows(AuthStopped::class.java) { regionProbe.read(candidate) }
        assertEquals(StopReason.REGION, regionStop.reason)

        val rateProbe = MusicuCandidateProbe(AccountHttpSender { _, _, _ -> HttpResponse(429, "") })
        val rateStop = assertThrows(AuthStopped::class.java) { rateProbe.read(candidate) }
        assertEquals(StopReason.RATE_LIMIT, rateStop.reason)
    }

    @Test fun transientActiveReadFailureThrowsSanitizedErrorAndRecoversWithoutDestroyingData() = runTest {
        var failFind = false
        val delegateKeys = TestKeys()
        val flakyKeys = object : KeyProvider {
            override fun create(alias: String): SecretKey = delegateKeys.create(alias)
            override fun find(alias: String): SecretKey? {
                if (failFind) throw GeneralSecurityException("raw keystore secret detail")
                return delegateKeys.find(alias)
            }
            override fun aliases(): Set<String> = delegateKeys.aliases()
            override fun destroy(alias: String) = delegateKeys.destroy(alias)
        }
        val localStore = MemoryStore()
        val localVault = AccountVault(localStore, flakyKeys)
        val localPort = VaultAccountPort(localVault)

        val active = localVault.login(
            0L,
            "77",
            Channel.QR,
            encodeStoredSession(syntheticSession(musicid = 77L), "稳定用户")
        )
        val expectedScope = AccountScope("77", active.generation)
        assertEquals(expectedScope, localPort.current()?.scope)

        // 模拟宿主同步状态：读取抛异常时撤下界面但严禁销毁旧代数据
        var destroyed = false
        var visibleScope: AccountScope? = expectedScope
        suspend fun hostSync() {
            try {
                val target = localPort.current()?.scope
                if (target == null) {
                    destroyed = true
                    visibleScope = null
                } else {
                    visibleScope = target
                }
            } catch (_: AccountUnavailableException) {
                visibleScope = null
            }
        }

        // 活动代临时解封/找键失败：抛脱敏异常，不返回 null，不触发宿主销毁
        failFind = true
        val err = runCatching { localPort.current() }.exceptionOrNull()
        assertTrue(err is AccountUnavailableException)
        assertNull(err?.cause)
        assertFalse(err.toString().contains("raw keystore secret"))

        hostSync()
        assertNull(visibleScope)
        assertFalse(destroyed)

        // 故障恢复后重新读取：原代次与昵称完好恢复
        failFind = false
        hostSync()
        assertEquals(expectedScope, visibleScope)
        assertFalse(destroyed)
        assertEquals("稳定用户", localPort.current()?.nickname)
    }

    @Test fun pointerChangeDuringBorrowRereadsNewGenerationWithoutReturningNull() = runTest {
        val backing = MemoryStore()
        val localKeys = TestKeys()
        var triggerSwitchOnce = false
        var readCount = 0
        lateinit var localVault: AccountVault

        val switchingStore = object : VaultStore {
            override fun read(): VaultImage {
                readCount++
                val snapshot = backing.read()
                // 第 1 次读取供 current() 拿到第 1 代指针；第 2 次读取发生在 withSession(gen1) 内，
                // 此时切到第 2 代使首次借用返回 false，验证 current() 确实重读并返回第 2 代。
                if (triggerSwitchOnce && readCount == 2 && snapshot.active.generation == 1L) {
                    triggerSwitchOnce = false
                    localVault.login(
                        1L,
                        "88",
                        Channel.QR,
                        encodeStoredSession(syntheticSession(musicid = 88L), "新代用户")
                    )
                }
                return backing.read()
            }

            override fun transaction(change: (VaultImage) -> VaultImage) = backing.transaction(change)
        }

        localVault = AccountVault(switchingStore, localKeys)
        val localPort = VaultAccountPort(localVault)
        localVault.login(
            0L,
            "77",
            Channel.QR,
            encodeStoredSession(syntheticSession(musicid = 77L), "旧代用户")
        )

        // 触发借用中换代：current() 应重读并返回第 2 代，绝不返回 null 误判为访客
        readCount = 0
        triggerSwitchOnce = true
        val afterSwitch = requireNotNull(localPort.current())
        assertEquals(AccountScope("88", 2L), afterSwitch.scope)
        assertEquals("新代用户", afterSwitch.nickname)
        assertTrue(readCount >= 4)

        // 若借用中发生退出（State.INACTIVE），重读确认非活动后才返回 null
        var triggerLogoutOnce = false
        var logoutReadCount = 0
        val logoutSwitchingStore = object : VaultStore {
            override fun read(): VaultImage {
                logoutReadCount++
                val snapshot = backing.read()
                if (triggerLogoutOnce && logoutReadCount == 2 && snapshot.active.generation == 2L) {
                    triggerLogoutOnce = false
                    localVault.logout(2L)
                }
                return backing.read()
            }

            override fun transaction(change: (VaultImage) -> VaultImage) = backing.transaction(change)
        }
        val logoutPort = VaultAccountPort(AccountVault(logoutSwitchingStore, localKeys))
        logoutReadCount = 0
        triggerLogoutOnce = true
        assertNull(logoutPort.current())
        assertTrue(logoutReadCount >= 3)
    }
}
