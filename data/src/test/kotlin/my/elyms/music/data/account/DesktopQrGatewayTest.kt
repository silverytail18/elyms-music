@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package my.elyms.music.data.account

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import my.elyms.music.domain.QrDriver
import my.elyms.music.domain.QrLoginCommand.*
import my.elyms.music.domain.QrLoginSnapshot
import my.elyms.music.domain.QrLoginState.*
import my.elyms.music.rustbridge.*
import org.junit.Assert.*
import org.junit.Test

class DesktopQrGatewayTest {
    private val store = MemoryStore()
    private val vault = AccountVault(store, TestKeys())
    private var probes = 0
    private var owner = 7
    private val sender = AccountHttpSender { _, body, cookie ->
        probes++
        check(requireNotNull(cookie).contains("qm_keyst=synthetic"))
        val data = when {
            "CgiGetDiss" in body -> """{"dirinfo":{"id":10,"dirid":201,"title":"我喜欢","uin":"7",
                "creator":{"musicid":$owner,"nick":"合成昵称"}},"songlist":[],"songlist_size":0,
                "total_song_num":0,"hasmore":0,"code":0,"subcode":0}"""
            "GetPlaylistByUin" in body -> """{"total":0,"bFinish":true,"v_playlist":[]}"""
            else -> error("候选探针以外的请求")
        }
        HttpResponse(200, """{"code":0,"req_0":{"code":0,"data":$data}}""")
    }

    private class Fake : LoginBridge by RustLoginBridge() {
        override val isAvailable = true
        var mobile = 0
        var desktop = 0
        var polls = 0
        var destroyed = 0
        var cancelled = 0
        var onCancel: () -> Unit = {}
        var poll: () -> String = { "WaitingScan" }
        var expiresAt = 1_120_000L
        var mobileAvailable = true
        private var handle: LoginAttemptHandle? = null

        override fun createAttempt() = LoginAttemptHandle()
        override fun checkExpired(credentialJson: String) = false
        override fun createMobileQrJson(attempt: LoginAttemptHandle): String {
            mobile++
            if (!mobileAvailable) throw LoginBridgeFailure(LoginBridgeError.UNAVAILABLE, -17L)
            return """{"qrcodeId":"id","imagePngBase64":"iVBORw0KGgo=","mime":"image/png"}"""
        }
        override fun buildMobileQrLaunchUrl(qrcodeId: String) = "synthetic-launch"
        override fun createDesktopQrJson(attempt: LoginAttemptHandle): String {
            desktop++
            handle = attempt
            return """{"imagePngBase64":"iVBORw0KGgo=","mime":"image/png","expiresAtMs":$expiresAt}"""
        }
        override fun pollDesktopQrJson(attempt: LoginAttemptHandle): String {
            check(attempt === handle)
            polls++
            val status = poll()
            if (status != "Confirmed") return """{"status":"$status"}"""
            return """{"status":"Confirmed","session":{"musicid":7,"str_musicid":"7","musickey":"synthetic",
                "openid":"fixture","refresh_key":"fixture","refresh_token":"fixture",
                "encrypt_uin":"fixture","login_type":2,"key_expires_in":100}}"""
        }
        override fun cancelAttempt(attempt: LoginAttemptHandle) {
            cancelled++
            onCancel()
        }
        override fun destroyAttempt(attempt: LoginAttemptHandle?) { destroyed++ }
    }

    private fun TestScope.runtime(fake: Fake) = AccountRuntime.assemble(
        vault = vault, sender = sender, workerScope = this, now = { testScheduler.currentTime },
        spec = PollSpec(intervalMs = 250), ioDispatcher = StandardTestDispatcher(testScheduler),
        loginBridge = fake, nowEpochMs = { 1_000_000 + testScheduler.currentTime }
    )

    @Test fun fullFlowUsesBothProbesAndWaitsForExplicitConfirmation() = runTest {
        val fake = Fake()
        val times = mutableListOf<Long>()
        val steps = ArrayDeque(listOf("WaitingScan", "WaitingConfirm", "Confirmed"))
        fake.poll = { times.add(testScheduler.currentTime); steps.removeFirst() }
        val runtime = runtime(fake)
        assertNull(runtime.accounts.current())
        val port = runtime.newQrLogin()
        port.submit(SwitchDriver(null, QrDriver.Desktop))
        runCurrent()
        val ready = port.snapshot
        assertEquals(ChallengeReady, ready.state)
        assertEquals(QrDriver.Desktop, ready.driver)
        assertEquals(120_000L, ready.expiresAtMs)
        assertEquals("iVBORw0KGgo=", ready.payload)
        assertNull(ready.launchUrl)
        advanceTimeBy(3_001)
        assertEquals(Scanned, port.snapshot.state)
        assertSame(port, runtime.newQrLogin())
        advanceTimeBy(750)
        assertEquals(listOf(1500L, 3000L, 3750L), times)
        val pending = port.snapshot
        assertEquals(CandidateConfirm, pending.state)
        assertEquals("合成昵称", pending.candidateNickname)
        assertEquals(2, probes)
        val id = requireNotNull(pending.attemptId)
        port.submit(SwitchDriver(id, QrDriver.Mobile))
        port.submit(ConfirmCandidate(id, "wrong"))
        runCurrent()
        assertSame(pending, port.snapshot)
        assertTrue(store.read().rows.isEmpty())
        port.submit(ConfirmCandidate(id, requireNotNull(pending.candidateToken)))
        advanceUntilIdle()
        assertEquals(Committed, port.snapshot.state)
        assertEquals("合成昵称", runtime.accounts.current()?.nickname)
        assertEquals(Channel.QR, vault.pointer().channel)
        assertTrue(vault.withSession(vault.pointer()) {
            val session = decodeStoredSession(it).session
            session.musicid == 7L && session.loginType == 2 && session.encryptUin == "fixture" &&
                SessionCredentialCodec.hasRequiredRefreshFields(session)
        })
        assertEquals(0, fake.mobile)
        assertEquals(1, fake.cancelled)
        assertEquals(1, fake.destroyed)
    }

    @Test fun ownershipMismatchBlocksSealing() = runTest {
        owner = 8
        val fake = Fake().apply { poll = { "Confirmed" } }
        val port = runtime(fake).newQrLogin()
        port.submit(SwitchDriver(null, QrDriver.Desktop))
        advanceUntilIdle()
        assertEquals(Interrupted, port.snapshot.state)
        assertTrue(probes > 0)
        assertTrue(store.read().rows.isEmpty())
    }

    @Test fun expiredAndRejectedStopPolling() = runTest {
        for ((status, state) in listOf("Expired" to Expired, "Rejected" to Cancelled)) {
            val fake = Fake().apply { expiresAt += testScheduler.currentTime; poll = { status } }
            val port = runtime(fake).newQrLogin()
            port.submit(SwitchDriver(null, QrDriver.Desktop))
            advanceUntilIdle()
            assertEquals(state, port.snapshot.state)
            assertEquals(1, fake.polls)
            assertEquals(1, fake.destroyed)
            assertEquals(0, probes)
        }
    }

    @Test fun earlierOfChallengeAndOverallDeadlineStopsEvenRetryableFailures() = runTest {
        for ((ttl, expected) in listOf(120_000L to 120_000L, 250_000L to 180_000L, 0L to 0L)) {
            val start = testScheduler.currentTime
            val fake = Fake().apply {
                expiresAt = 1_000_000L + start + ttl
                poll = { throw LoginBridgeFailure(LoginBridgeError.NETWORK, -10, """{"retryable":true}""") }
            }
            val port = runtime(fake).newQrLogin()
            port.submit(SwitchDriver(null, QrDriver.Desktop))
            advanceUntilIdle()
            assertEquals(Expired, port.snapshot.state)
            assertEquals(expected, testScheduler.currentTime - start)
            assertEquals(1, fake.destroyed)
            if (ttl == 0L) assertEquals(0, fake.polls)
        }
    }

    @Test fun delayAndBackoffMatchPollInterval() {
        assertEquals(1500L, desktopPollDelayMs(false, 0))
        assertEquals(750L, desktopPollDelayMs(true, 0))
        for (scanned in listOf(false, true)) {
            assertEquals(1500L, desktopPollDelayMs(scanned, 1))
            assertEquals(3000L, desktopPollDelayMs(scanned, 2))
            assertEquals(3000L, desktopPollDelayMs(scanned, Int.MAX_VALUE))
        }
    }

    @Test fun successfulPollResetsBackoffAndRateLimitStops() = runTest {
        val times = mutableListOf<Long>()
        val fake = Fake().apply {
            poll = {
                times.add(testScheduler.currentTime)
                when (polls) {
                    1, 4 -> "WaitingConfirm"
                    6 -> throw LoginBridgeFailure(LoginBridgeError.NETWORK, 429, """{"code":429,"retryable":true}""")
                    else -> throw LoginBridgeFailure(LoginBridgeError.NETWORK, -10, """{"retryable":true}""")
                }
            }
        }
        val port = runtime(fake).newQrLogin()
        port.submit(SwitchDriver(null, QrDriver.Desktop))
        advanceUntilIdle()
        assertEquals(listOf(1500L, 2250L, 3750L, 6750L, 7500L, 9000L), times)
        assertEquals(ChallengeStopped, port.snapshot.state)
    }

    @Test fun unavailableRequiresUserSwitchAndOldClicksCannotRestart() = runTest {
        val fake = Fake().apply { mobileAvailable = false }
        val port = runtime(fake).newQrLogin()
        port.submit(Start)
        runCurrent()
        assertEquals(Unavailable, port.snapshot.state)
        assertEquals(QrDriver.Mobile, port.snapshot.driver)
        assertEquals(0, fake.desktop)
        val oldId = port.snapshot.attemptId
        port.submit(SwitchDriver(oldId, QrDriver.Desktop))
        runCurrent()
        assertEquals(ChallengeReady, port.snapshot.state)
        assertNotEquals(oldId, port.snapshot.attemptId)
        port.submit(SwitchDriver(oldId, QrDriver.Mobile))
        runCurrent()
        assertEquals(1, fake.mobile)
        fake.mobileAvailable = true
        port.submit(SwitchDriver(port.snapshot.attemptId, QrDriver.Mobile))
        runCurrent()
        assertEquals(Starting, port.snapshot.state)
        assertNull(port.snapshot.launchUrl)
        assertEquals(2, fake.mobile)
        port.submit(Cancel(requireNotNull(port.snapshot.attemptId)))
        advanceUntilIdle()
        assertEquals(0, fake.polls)
        assertEquals(3, fake.destroyed)
    }

    @Test fun generationChangeWhilePollingDiscardsConfirmed() = runTest {
        val fake = Fake().apply {
            poll = {
                vault.login(0, "other", Channel.QQ_OAUTH, byteArrayOf(1))
                "Confirmed"
            }
        }
        val port = runtime(fake).newQrLogin()
        port.submit(SwitchDriver(null, QrDriver.Desktop))
        advanceUntilIdle()
        assertEquals(Interrupted, port.snapshot.state)
        assertEquals("other", vault.pointer().accountKey)
        assertEquals(0, probes)
    }

    @Test fun cancelDuringPollReleasesNativeCallAndDropsLateSuccess() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val job = SupervisorJob()
        val fake = Fake().apply {
            poll = {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                "Confirmed"
            }
            onCancel = { release.countDown() }
        }
        val port = AccountRuntime.assemble(
            vault = vault, sender = sender, workerScope = CoroutineScope(job + Dispatchers.IO),
            now = { System.nanoTime() / 1_000_000 }, nowEpochMs = { 1_000_000 }, loginBridge = fake
        ).newQrLogin()
        try {
            port.submit(SwitchDriver(null, QrDriver.Desktop))
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            port.submit(Cancel(requireNotNull(port.snapshot.attemptId)))
            withTimeout(5_000) { job.children.toList().joinAll() }
            assertEquals(Cancelled, port.snapshot.state)
            assertEquals(1, fake.polls)
            assertEquals(1, fake.destroyed)
            assertTrue(store.read().rows.isEmpty())
            assertEquals(0, probes)
        } finally {
            release.countDown()
            job.cancelAndJoin()
        }
    }

    @Test fun visibleChallengeAndBridgeTypesHaveNoAttemptSecretField() {
        val types = listOf(Challenge::class.java, QrLoginSnapshot::class.java, QrEvent::class.java,
            LoginAttemptHandle::class.java, DesktopQrGateway::class.java) + DesktopQrGateway::class.java.declaredClasses
        assertTrue(types.flatMap { it.declaredFields.toList() }.none { it.name.equals("qrsig", ignoreCase = true) })
    }
}
