@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package my.elyms.music.data.account

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import my.elyms.music.domain.LoginIssue
import my.elyms.music.domain.QrLoginCommand.*
import my.elyms.music.domain.QrLoginSnapshot
import my.elyms.music.domain.QrLoginState.*
import my.elyms.music.rustbridge.*
import org.junit.Assert.*
import org.junit.Test

class BridgeQrGatewayTest {
    private val store = MemoryStore()
    private val vault = AccountVault(store, TestKeys())
    private var probes = 0
    private val sender = AccountHttpSender { _, body, cookie ->
        probes++
        check(requireNotNull(cookie).contains("qm_keyst=synthetic"))
        val data = when {
            "CgiGetDiss" in body -> """{"dirinfo":{"id":10,"dirid":201,"title":"我喜欢","uin":"7",
                "creator":{"musicid":7,"nick":"合成昵称"}},"songlist":[],"songlist_size":0,
                "total_song_num":0,"hasmore":0,"code":0,"subcode":0}"""
            "GetPlaylistByUin" in body -> """{"total":0,"bFinish":true,"v_playlist":[]}"""
            else -> error("候选探针以外的请求")
        }
        HttpResponse(200, """{"code":0,"req_0":{"code":0,"data":$data}}""")
    }

    private class Fake : LoginBridge by RustLoginBridge() {
        override var isAvailable = true
        var created = 0
        var cancelled = 0
        var destroyed = 0
        var onRun: () -> Unit = {}
        var onCancel: () -> Unit = {}
        var onDrain: () -> Unit = {}
        val limits = mutableListOf<Long>()
        @Volatile var events = "[]"
        var image = """{"qrcodeId":"qr-id","imagePngBase64":"iVBORw0KGgo=","mime":"image/png"}"""

        override fun checkExpired(credentialJson: String) = false
        override fun createAttempt() = LoginAttemptHandle().also { created++ }
        override fun createMobileQrJson(attempt: LoginAttemptHandle) = image
        override fun buildMobileQrLaunchUrl(qrcodeId: String): String {
            check(qrcodeId == "qr-id")
            return "synthetic-launch"
        }
        override fun runMobileQr(attempt: LoginAttemptHandle, timeoutMs: Long) {
            limits.add(timeoutMs)
            onRun()
        }
        override fun pollEventsJson(attempt: LoginAttemptHandle): String {
            val result = events
            events = "[]"
            if (result != "[]") onDrain()
            return result
        }
        override fun cancelAttempt(attempt: LoginAttemptHandle) {
            cancelled++
            onCancel()
        }
        override fun destroyAttempt(attempt: LoginAttemptHandle?) { destroyed++ }
    }

    private fun TestScope.runtime(fake: Fake) = AccountRuntime.assemble(
        vault = vault, sender = sender, workerScope = this, now = { testScheduler.currentTime },
        spec = PollSpec(intervalMs = 10), ioDispatcher = StandardTestDispatcher(testScheduler),
        loginBridge = fake
    )

    private val exchanged = """{"type":"exchanged","credential":{"musicid":7,"musickey":"synthetic",
        "openid":"fixture","refresh_key":"fixture","refresh_token":"fixture",
        "encrypt_uin":"fixture","login_type":2,"key_expires_in":100}}"""

    @Test fun bridgeBatchVerifiesBothProbesAndSealsOnlyAfterExplicitConfirmation() = runTest {
        val fake = Fake()
        fake.onRun = {
            fake.events = """[{"type":"connected"},{"type":"subscribed"},{"type":"scanned"},
                {"type":"exchanging"},$exchanged]"""
        }
        val runtime = runtime(fake)
        assertNull(runtime.accounts.current())
        val machine = runtime.newQrLogin()
        machine.submit(Start)
        runCurrent()
        assertEquals(Starting, machine.snapshot.state)
        val id = requireNotNull(machine.snapshot.attemptId)
        advanceTimeBy(11)
        assertEquals(Scanned, machine.snapshot.state)
        assertSame(machine, runtime.newQrLogin())
        advanceTimeBy(10)
        assertEquals(Exchanging, machine.snapshot.state)
        advanceTimeBy(10)
        val pending = machine.snapshot
        assertEquals(CandidateConfirm, pending.state)
        assertEquals("合成昵称", pending.candidateNickname)
        assertNull(pending.launchUrl)
        assertEquals(2, probes)
        machine.submit(ConfirmCandidate(id, "wrong"))
        runCurrent()
        assertTrue(store.read().rows.isEmpty())
        assertSame(machine, runtime.newQrLogin())
        machine.submit(ConfirmCandidate(id, requireNotNull(pending.candidateToken)))
        advanceUntilIdle()
        assertEquals(Committed, machine.snapshot.state)
        assertEquals("合成昵称", runtime.accounts.current()?.nickname)
        assertEquals(Channel.QR, vault.pointer().channel)
        assertTrue(vault.withSession(vault.pointer()) {
            val session = decodeStoredSession(it).session
            assertEquals(2, session.loginType)
            assertEquals("fixture", session.encryptUin)
            assertEquals(100L, session.keyExpiresIn)
            assertTrue(SessionCredentialCodec.hasRequiredRefreshFields(session))
        })
        assertEquals(listOf(180_000L), fake.limits)
        assertEquals(1, fake.cancelled)
        assertEquals(1, fake.destroyed)
    }

    @Test fun publishesImageAndLinkOnlyAfterSubscriptionAndKeepsOriginalDeadline() = runBlocking {
        val fake = Fake()
        val connected = CountDownLatch(1)
        val release = CountDownLatch(1)
        fake.onRun = {
            fake.events = """[{"type":"connected"}]"""
            check(release.await(5, TimeUnit.SECONDS))
        }
        val allowSubscription = CountDownLatch(1)
        fake.onDrain = {
            connected.countDown()
            check(allowSubscription.await(5, TimeUnit.SECONDS))
        }
        fake.onCancel = { release.countDown() }
        val job = SupervisorJob()
        val machine = AccountRuntime.assemble(
            vault = vault, sender = sender, workerScope = CoroutineScope(job + Dispatchers.IO),
            now = { 0L }, spec = PollSpec(intervalMs = 10), loginBridge = fake
        ).newQrLogin()
        try {
            machine.submit(Start)
            assertTrue(connected.await(5, TimeUnit.SECONDS))
            assertEquals(Starting, machine.snapshot.state)
            assertNull(machine.snapshot.launchUrl)
            assertNull(machine.snapshot.payload)
            fake.events = """[{"type":"subscribed"}]"""
            allowSubscription.countDown()
            withTimeout(5_000) { while (machine.snapshot.state == Starting) delay(10) }
            val ready = machine.snapshot
            assertEquals(ChallengeReady, ready.state)
            assertEquals("synthetic-launch", ready.launchUrl)
            assertEquals("iVBORw0KGgo=", ready.payload)
            assertEquals(180_000L, ready.expiresAtMs)
            machine.submit(Cancel(requireNotNull(ready.attemptId)))
            withTimeout(5_000) { job.children.toList().joinAll() }
            assertEquals(1, fake.destroyed)
        } finally {
            release.countDown()
            job.cancelAndJoin()
        }
    }

    @Test fun subscribedUnicastLossRequiresNewAttempt() = runTest {
        val result = failedRun(
            """[{"type":"subscribed"},{"type":"scanned"},{"type":"failed","code":-10}]""",
            LoginBridgeFailure(LoginBridgeError.NETWORK, -10, """{"retryable":true}""")
        )
        assertEquals(Interrupted, result.state)
        assertEquals(LoginIssue.Network, result.issue)
        assertNull(result.launchUrl)
    }

    @Test fun cancelledRunCanReturnLateSuccessWithoutPublishingOrBlockingClose() = runBlocking {
        val fake = Fake()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        fake.onRun = {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            fake.events = "[$exchanged]"
        }
        fake.onCancel = { release.countDown() }
        val job = SupervisorJob()
        val machine = AccountRuntime.assemble(
            vault = vault, sender = sender, workerScope = CoroutineScope(job + Dispatchers.IO),
            now = { System.nanoTime() / 1_000_000 }, spec = PollSpec(intervalMs = 10), loginBridge = fake
        ).newQrLogin()
        try {
            machine.submit(Start)
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            machine.submit(Cancel(requireNotNull(machine.snapshot.attemptId)))
            withTimeout(5_000) { job.children.toList().joinAll() }
            assertEquals(1, fake.destroyed)
            assertEquals("[$exchanged]", fake.events)
            assertEquals(Cancelled, machine.snapshot.state)
            assertTrue(store.read().rows.isEmpty())
            assertEquals(0, probes)
        } finally {
            release.countDown()
            job.cancelAndJoin()
        }
    }

    @Test fun changedGenerationDuringDrainRejectsExchangedBeforeProbe() = runTest {
        val fake = Fake()
        fake.onRun = { fake.events = "[$exchanged]" }
        fake.onDrain = { vault.login(0, "other", Channel.QQ_OAUTH, byteArrayOf(1)) }
        val machine = runtime(fake).newQrLogin()
        machine.submit(Start)
        advanceUntilIdle()
        assertEquals(Interrupted, machine.snapshot.state)
        assertEquals("other", vault.pointer().accountKey)
        assertEquals(1L, vault.pointer().generation)
        assertEquals(0, probes)
        assertEquals(1, fake.destroyed)
    }

    @Test fun mobileTerminalMessagesDistinguishRefusalBusinessAndRateLimit() = runTest {
        for ((event, issue) in listOf(
            """{"type":"refused"}""" to LoginIssue.Refused,
            """{"type":"failed","code":20274}""" to LoginIssue.Binding,
            """{"type":"failed","code":104604}""" to LoginIssue.RateLimited,
            """{"type":"failed","code":104401}""" to LoginIssue.Expired,
        )) {
            val fake = Fake()
            fake.onRun = { fake.events = "[$event]" }
            val machine = runtime(fake).newQrLogin()
            machine.submit(Start)
            advanceUntilIdle()
            assertEquals(issue, machine.snapshot.issue)
            assertEquals(1, fake.limits.size)
        }
    }

    @Test fun terminalEventsAndBusinessStopsAreNotRetried() = runTest {
        for ((event, expected) in listOf(
            """{"type":"refused"}""" to Cancelled,
            """{"type":"expired"}""" to Expired,
            """{"type":"failed"}""" to Interrupted,
            """{"type":"failed","code":20279}""" to ChallengeStopped,
            """{"type":"failed","code":104401}""" to Expired
        )) {
            val fake = Fake()
            fake.onRun = {
                fake.events = "[$event]"
                throw LoginBridgeFailure(LoginBridgeError.QR_FLOW, -14)
            }
            val machine = runtime(fake).newQrLogin()
            machine.submit(Start)
            advanceUntilIdle()
            assertEquals(expected, machine.snapshot.state)
            assertEquals(1, fake.limits.size)
            assertEquals(1, fake.destroyed)
            assertTrue(store.read().rows.isEmpty())
        }
    }

    @Test fun networkRetriesOnlyBeforeExchangeAndWithinOriginalBudget() = runTest {
        for ((prefix, expectedRuns) in listOf("" to 3, """{"type":"exchanging"},""" to 1)) {
            val fake = Fake()
            fake.onRun = {
                fake.events = """[$prefix{"type":"failed","code":-10}]"""
                throw LoginBridgeFailure(LoginBridgeError.NETWORK, -10, """{"retryable":true}""")
            }
            val machine = runtime(fake).newQrLogin()
            machine.submit(Start)
            advanceUntilIdle()
            assertEquals(if (prefix.isEmpty()) Interrupted else ExchangeFailed, machine.snapshot.state)
            assertNull(machine.snapshot.errorCode)
            assertEquals(LoginIssue.Network, machine.snapshot.issue)
            assertEquals(expectedRuns, fake.limits.size)
            assertTrue(fake.limits.zipWithNext().all { (a, b) -> a > b })
            assertEquals(1, fake.created)
            assertEquals(1, fake.destroyed)
        }
    }

    private fun TestScope.failedRun(events: String, failure: LoginBridgeFailure): QrLoginSnapshot {
        val fake = Fake()
        fake.onRun = {
            fake.events = events
            throw failure
        }
        val machine = runtime(fake).newQrLogin()
        machine.submit(Start)
        advanceUntilIdle()
        assertEquals(1, fake.limits.size)
        assertEquals(1, fake.destroyed)
        assertEquals(0, probes)
        assertTrue(store.read().rows.isEmpty())
        return machine.snapshot
    }

    @Test fun exchangeFailureKeepsBusinessCodeFromEventOrSlotAndClearsOnRetry() = runTest {
        val fake = Fake()
        fake.onRun = {
            fake.events = """[{"type":"scanned"},{"type":"exchanging"},{"type":"failed","code":20261}]"""
            throw LoginBridgeFailure(LoginBridgeError.LOGIN_BUSINESS, -13)
        }
        val machine = runtime(fake).newQrLogin()
        machine.submit(Start)
        advanceTimeBy(11)
        assertEquals(Scanned, machine.snapshot.state)
        advanceTimeBy(10)
        assertEquals(Exchanging, machine.snapshot.state)
        advanceUntilIdle()
        assertEquals(ExchangeFailed, machine.snapshot.state)
        assertEquals(LoginIssue.Unsuccessful, machine.snapshot.issue)
        assertEquals(20261L, machine.snapshot.errorCode)
        assertNull(machine.snapshot.payload)
        assertNull(machine.snapshot.launchUrl)
        assertEquals(1, fake.limits.size)
        fake.onRun = {
            fake.events = """[{"type":"exchanging"}]"""
            throw LoginBridgeFailure(LoginBridgeError.LOGIN_BUSINESS, -13, """{"code":20274,"message":"private-marker"}""")
        }
        machine.submit(Start)
        assertNull(machine.snapshot.errorCode)
        advanceUntilIdle()
        assertEquals(ExchangeFailed, machine.snapshot.state)
        assertEquals(LoginIssue.Binding, machine.snapshot.issue)
        assertEquals(20274L, machine.snapshot.errorCode)
        assertEquals(2, fake.destroyed)
        assertEquals(0, probes)
        assertTrue(store.read().rows.isEmpty())
    }

    @Test fun directExchangeErrorsKeepNumericCodesButNeverInventOneFromJniStatusOrText() = runTest {
        for ((code, expected) in listOf(-1L to -1L, 403L to 403L, -16L to null, 0L to null)) {
            val result = failedRun(
                """[{"type":"exchanging"},{"type":"failed","code":$code}]""",
                LoginBridgeFailure(LoginBridgeError.PROTOCOL, -16, """{"code":$code,"message":"private-marker 20261"}""")
            )
            assertEquals(ExchangeFailed, result.state)
            assertEquals(LoginIssue.Unexpected, result.issue)
            assertEquals(expected, result.errorCode)
        }
        val missing = failedRun(
            """[{"type":"exchanging"},{"type":"failed"}]""",
            LoginBridgeFailure(LoginBridgeError.LOGIN_BUSINESS, -13, "{broken")
        )
        assertEquals(ExchangeFailed, missing.state)
        assertEquals(LoginIssue.Unsuccessful, missing.issue)
        assertNull(missing.errorCode)
    }

    @Test fun exchangeDoesNotOverrideStopExpiryOrCancellationAndScannedAloneIsNotExchange() = runTest {
        for ((code, state) in listOf(429 to ChallengeStopped, 451 to ChallengeStopped, 20279 to ChallengeStopped, 104401 to Expired)) {
            val result = failedRun(
                """[{"type":"exchanging"},{"type":"failed","code":$code}]""",
                LoginBridgeFailure(LoginBridgeError.QR_FLOW, -14)
            )
            assertEquals(state, result.state)
            assertNull(result.errorCode)
        }
        val cancelled = failedRun("""[{"type":"exchanging"}]""", LoginBridgeFailure(LoginBridgeError.CANCELLED, -15))
        assertEquals(Cancelled, cancelled.state)
        assertNull(cancelled.issue)
        val early = failedRun(
            """[{"type":"scanned"},{"type":"failed","code":-14}]""",
            LoginBridgeFailure(LoginBridgeError.QR_FLOW, -14, """{"reason":"login_failed"}""")
        )
        assertEquals(Interrupted, early.state)
        assertNull(early.errorCode)
    }

    @Test fun nonRetryableNetworkFailureStopsImmediately() = runTest {
        val fake = Fake()
        fake.onRun = {
            fake.events = """[{"type":"failed","code":-10}]"""
            throw LoginBridgeFailure(LoginBridgeError.NETWORK, -10, """{"retryable":false}""")
        }
        val machine = runtime(fake).newQrLogin()
        machine.submit(Start)
        advanceUntilIdle()
        assertEquals(Interrupted, machine.snapshot.state)
        assertEquals(1, fake.limits.size)
        assertEquals(1, fake.destroyed)
    }

    @Test fun missingLibraryIsVisibleWithoutAnyFallback() = runTest {
        val fake = Fake().apply { isAvailable = false }
        val machine = runtime(fake).newQrLogin()
        machine.submit(Start)
        advanceUntilIdle()
        assertEquals(Unavailable, machine.snapshot.state)
        assertEquals(0, fake.created)
        assertEquals(0, probes)
        assertTrue(store.read().rows.isEmpty())
    }

    @Test fun malformedImageAndIncompleteCredentialFailClosed() = runTest {
        for (badImage in listOf(true, false)) {
            val fake = Fake()
            if (badImage) fake.image = fake.image.replace("iVBORw0KGgo=", "AA==")
            fake.onRun = { fake.events = """[{"type":"exchanged","credential":{"musicid":7}}]""" }
            val machine = runtime(fake).newQrLogin()
            machine.submit(Start)
            advanceUntilIdle()
            assertEquals(Interrupted, machine.snapshot.state)
            assertEquals(if (badImage) 0 else 1, fake.limits.size)
            assertEquals(1, fake.destroyed)
            assertEquals(0, probes)
            assertTrue(store.read().rows.isEmpty())
        }
    }
}
