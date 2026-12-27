@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package my.elyms.music.data.account

import java.io.IOException
import java.net.ProtocolException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.*
import my.elyms.music.data.protocol.*
import my.elyms.music.domain.QrLoginCommand.*
import my.elyms.music.domain.QrLoginState.*
import org.junit.Assert.*
import org.junit.Test

private fun confirmation(id: String, account: String = "7") = QrEvent(id, "cookies", wire.decodeFromString<QrPayload>(
    """{"cookies":{"qqmusic_uin":{"value":"$account"},"qqmusic_key":{"value":"fake"}},"extra":1}"""
))

private class FakeQrGateway(val clock: () -> Long) : QrGateway {
    val polls = mutableListOf<Long>()
    var created = 0
    var exchanges = 0
    var closed = 0
    val bytes = byteArrayOf(4, 5)
    var deadline: Long? = null
    var reply: suspend (String) -> QrEvent? = {
        if (polls.size == 1) QrEvent(it, "scanned") else confirmation(it)
    }

    override suspend fun create(attemptId: String): Challenge {
        created++
        val image = wire.decodeFromString<QrImage>(
            """{"qrcode":"data:image/png;base64,ZGVtbw==","qrcodeID":"demo","extra":1}"""
        )
        return Challenge(image, deadline)
    }

    override suspend fun poll(attemptId: String, subscription: QrRequests.Subscription): QrEvent? {
        assertEquals("management.qrcode_login/demo", subscription.topic)
        polls.add(clock())
        return reply(attemptId)
    }

    override suspend fun exchange(attemptId: String, request: Request<QrExchange>?): Candidate {
        requireNotNull(request)
        assertEquals(6, request.comm.tmeLoginType)
        assertEquals("demo", request.req_0.param.qrCodeID)
        exchanges++
        return Candidate("7", bytes)
    }

    override fun close(attemptId: String) { closed++ }
}

class QrLoginMachineTest {
    private val keys = TestKeys()
    private val store = MemoryStore()
    private val vault = AccountVault(store, keys)
    private lateinit var gateway: FakeQrGateway
    private lateinit var machine: QrLoginMachine
    private val id get() = machine.snapshot.attemptId!!

    private val publishedNicknames = mutableListOf<Pair<String, String>>()

    private fun TestScope.setup(probe: CandidateProbe = CandidateProbe { fakeIdentity(confirmed = false) }) {
        gateway = FakeQrGateway { testScheduler.currentTime }
        machine = QrLoginMachine(
            scope = this,
            vault = vault,
            gateway = gateway,
            verifier = CandidateVerifier(probe),
            spec = PollSpec(10, 45),
            now = { testScheduler.currentTime },
            onCommittedNickname = { account, nick -> publishedNicknames.add(account to nick) }
        )
        machine.submit(Start)
    }

    @Test fun transientPollFailureAfterScanResumesSameAttempt() = runTest {
        setup()
        val start = machine.snapshot
        gateway.reply = {
            when (gateway.polls.size) {
                1 -> QrEvent(it, "scanned")
                2 -> throw SocketTimeoutException()
                else -> confirmation(it)
            }
        }
        advanceTimeBy(21)
        assertEquals(Scanned, machine.snapshot.state)
        assertTrue(machine.canReattach())
        advanceTimeBy(10)
        assertEquals(CandidateConfirm, machine.snapshot.state)
        assertEquals(start.attemptId, id)
        assertEquals(start.expiresAtMs, machine.snapshot.expiresAtMs)
        machine.submit(ConfirmCandidate(id, requireNotNull(machine.snapshot.candidateToken)))
        advanceUntilIdle()
        assertEquals(Committed, machine.snapshot.state)
        assertEquals(listOf(10L, 20L, 30L), gateway.polls)
        assertEquals(1, gateway.created)
        assertEquals(1, gateway.exchanges)
        assertEquals(1, gateway.closed)
    }

    @Test fun pollFailuresAreBoundedByAttemptAndShorterDeadline() = runTest {
        setup()
        gateway.reply = { throw IOException() }
        advanceUntilIdle()
        assertEquals(listOf(10L, 20L, 30L), gateway.polls)
        assertEquals(Interrupted, machine.snapshot.state)
        assertEquals(1, gateway.closed)

        val start = testScheduler.currentTime
        setup()
        gateway.deadline = start + 15
        gateway.reply = { throw IOException() }
        advanceTimeBy(14)
        assertEquals(start + 15, machine.snapshot.expiresAtMs)
        assertTrue(machine.canReattach())
        advanceTimeBy(1)
        assertFalse(machine.canReattach())
        advanceUntilIdle()
        assertEquals(Expired, machine.snapshot.state)
        assertEquals(listOf(start + 10), gateway.polls)
        assertEquals(1, gateway.closed)
    }

    @Test fun terminalSignalsAndProtocolErrorsNeverRetry() = runTest {
        for ((event, expected) in listOf(
            QrEvent("id", "error", code = 20279) to ChallengeStopped,
            QrEvent("id", "error", code = 1000) to Expired,
            QrEvent("id", "timeout") to Expired,
            QrEvent("id", "canceled") to Cancelled,
            QrEvent("id", "error", signals = setOf(Signal.MALFORMED)) to Interrupted,
            null to Interrupted
        )) {
            setup()
            gateway.reply = {
                if (event == null) throw ProtocolException()
                QrEvent(it, event.type, code = event.code, signals = event.signals)
            }
            advanceUntilIdle()
            assertEquals(expected, machine.snapshot.state)
            assertEquals(1, gateway.polls.size)
            assertEquals(1, gateway.closed)
        }
    }

    @Test fun repeatedReattachAcrossLaunchPollAndConfirmationObservesOneCommit() = runTest {
        fun checkLive() {
            repeat(20) { assertTrue(machine.canReattach()) }
            assertEquals(0L, store.read().counter)
            assertEquals(0L, vault.pointer().generation)
        }
        setup {
            assertEquals(CandidateVerify, machine.snapshot.state)
            checkLive()
            fakeIdentity(confirmed = false)
        }
        assertEquals(Starting, machine.snapshot.state)
        checkLive()
        gateway.deadline = 35
        gateway.reply = {
            delay(2)
            confirmation(it)
        }
        runCurrent()
        assertEquals(35L, machine.snapshot.expiresAtMs)
        checkLive()
        advanceTimeBy(11)
        checkLive()
        advanceTimeBy(2)
        assertEquals(CandidateConfirm, machine.snapshot.state)
        checkLive()
        machine.submit(ConfirmCandidate(id, requireNotNull(machine.snapshot.candidateToken)))
        checkLive()
        advanceUntilIdle()
        assertEquals(Committed, machine.snapshot.state)
        assertFalse(machine.canReattach())
        assertEquals(1L, store.read().counter)
        assertEquals(1L, vault.pointer().generation)
        assertEquals(listOf("7" to "demo"), publishedNicknames)
    }

    @Test fun generationChangeBetweenFinalPointerAndLoginRejectsCommit() = runTest {
        for (logout in listOf(false, true)) {
            val backing = MemoryStore()
            // 最后一次 valid 读到旧快照，模拟外部写入抢在 login 的下一次读之前发布。
            var afterRead: (() -> Unit)? = null
            val racing = AccountVault(object : VaultStore by backing {
                override fun read(): VaultImage = backing.read().also {
                    val action = afterRead
                    afterRead = null
                    action?.invoke()
                }
            }, TestKeys())
            val old = racing.login(0, "old", Channel.QQ_OAUTH, byteArrayOf(1))
            gateway = FakeQrGateway { testScheduler.currentTime }
            machine = QrLoginMachine(this, racing, gateway, CandidateVerifier { fakeIdentity(confirmed = false) },
                PollSpec(10, 45), now = { testScheduler.currentTime },
                onCommittedNickname = { _, _ -> fail("stale candidate published") })
            machine.submit(Start)
            advanceTimeBy(21)
            machine.submit(ConfirmCandidate(id, requireNotNull(machine.snapshot.candidateToken)))
            afterRead = {
                if (logout) assertTrue(racing.logout(old.generation))
                else racing.login(old.generation, "other", Channel.QQ_OAUTH, byteArrayOf(2))
            }
            advanceUntilIdle()
            assertEquals(Interrupted, machine.snapshot.state)
            assertEquals(2L, backing.read().counter)
            assertEquals(if (logout) null else "other", racing.pointer().accountKey)
            assertArrayEquals(byteArrayOf(0, 0), gateway.bytes)
        }
    }

    @Test fun externalScopeCancellationInterruptsOnlyActiveRun() = runTest {
        val parent = SupervisorJob()
        gateway = FakeQrGateway { testScheduler.currentTime }
        machine = QrLoginMachine(CoroutineScope(coroutineContext + parent), vault, gateway,
            CandidateVerifier { fakeIdentity(confirmed = false) }, PollSpec(10, 45), now = { testScheduler.currentTime })
        machine.submit(Start)
        advanceTimeBy(21)
        assertEquals(CandidateConfirm, machine.snapshot.state)
        parent.cancel()
        assertFalse(machine.canReattach())
        advanceUntilIdle()
        assertEquals(Interrupted, machine.snapshot.state)
        assertEquals(1, gateway.closed)
        assertArrayEquals(byteArrayOf(0, 0), gateway.bytes)
        assertEquals(0L, vault.pointer().generation)
        machine.submit(Start)
        assertEquals(Interrupted, machine.snapshot.state)
        assertEquals(1, gateway.created)
    }

    @Test fun invalidAccountStopsBeforeExchange() = runTest {
        for (raw in listOf("07", "+7", "", "0", "-1", "9223372036854775808")) {
            setup()
            gateway.reply = { confirmation(it, raw) }
            advanceUntilIdle()
            assertEquals(Interrupted, machine.snapshot.state)
            assertEquals(0, gateway.exchanges)
            assertNull(vault.pointer().accountKey)
        }
    }

    @Test fun commitsOnlyAfterExplicitCandidateConfirmationAndRestores() = runTest {
        setup {
            assertEquals(CandidateVerify, machine.snapshot.state)
            fakeIdentity(confirmed = false)
        }
        runCurrent()
        assertEquals(ChallengeReady, machine.snapshot.state)
        assertEquals("ZGVtbw==", machine.snapshot.payload)
        advanceTimeBy(11)
        assertEquals(Scanned, machine.snapshot.state)
        advanceTimeBy(11)
        runCurrent()
        assertEquals(CandidateConfirm, machine.snapshot.state)
        assertEquals("demo", machine.snapshot.candidateNickname)
        val token = requireNotNull(machine.snapshot.candidateToken)
        assertNull(machine.snapshot.payload)
        // 未确认前不得提交会话，也不得提前发布昵称
        assertEquals(State.INACTIVE, vault.pointer().state)
        assertTrue(publishedNicknames.isEmpty())

        // 错令牌或错尝试号被拒收，仍停留在待确认
        machine.submit(ConfirmCandidate("wrong-attempt", token))
        machine.submit(ConfirmCandidate(id, "wrong-token"))
        runCurrent()
        assertEquals(CandidateConfirm, machine.snapshot.state)
        assertEquals(State.INACTIVE, vault.pointer().state)

        // 绑定本次尝试与候选的显式确认后才提交并发布昵称
        machine.submit(ConfirmCandidate(id, token))
        advanceUntilIdle()
        assertEquals(Committed, machine.snapshot.state)
        assertNull(machine.snapshot.payload)
        assertNull(machine.snapshot.candidateToken)
        assertEquals(listOf(10L, 20L), gateway.polls)
        assertEquals(1, gateway.exchanges)
        assertEquals(1, gateway.closed)
        assertArrayEquals(byteArrayOf(0, 0), gateway.bytes)
        assertEquals(listOf("7" to "demo"), publishedNicknames)
        val restarted = AccountVault(store, keys)
        val active = restarted.pointer()
        assertEquals(Channel.QR, active.channel)
        assertEquals(1L, active.generation)
        assertTrue(restarted.withSession(active) { assertArrayEquals(byteArrayOf(4, 5), it) })
    }

    @Test fun unconfirmedCancelledRefreshedAndMismatchedCandidatePreserveOldSessionAndNickname() = runTest {
        val old = vault.login(0, "old", Channel.QQ_OAUTH, byteArrayOf(2))
        val sharedNicknames = mutableMapOf("old" to "旧账号昵称")

        fun TestScope.setupWithShared(probe: CandidateProbe) {
            gateway = FakeQrGateway { testScheduler.currentTime }
            machine = QrLoginMachine(
                scope = this,
                vault = vault,
                gateway = gateway,
                verifier = CandidateVerifier(probe),
                spec = PollSpec(10, 45),
                now = { testScheduler.currentTime },
                onCommittedNickname = { account, nick -> sharedNicknames[account] = nick }
            )
            machine.submit(Start)
        }

        // 1. 未确认直到过期：保留旧会话与昵称，清零候选字节
        setupWithShared { fakeIdentity(confirmed = false) }
        advanceTimeBy(22)
        runCurrent()
        assertEquals(CandidateConfirm, machine.snapshot.state)
        assertEquals(old, vault.pointer())
        assertEquals(mapOf("old" to "旧账号昵称"), sharedNicknames)
        advanceUntilIdle()
        assertEquals(Expired, machine.snapshot.state)
        assertEquals(old, vault.pointer())
        assertEquals(mapOf("old" to "旧账号昵称"), sharedNicknames)
        assertArrayEquals(byteArrayOf(0, 0), gateway.bytes)

        // 2. 在待确认态主动取消：保留旧会话与昵称，清零候选字节
        setupWithShared { fakeIdentity(confirmed = false) }
        advanceTimeBy(22)
        runCurrent()
        assertEquals(CandidateConfirm, machine.snapshot.state)
        machine.submit(Cancel(id))
        advanceUntilIdle()
        assertEquals(Cancelled, machine.snapshot.state)
        assertEquals(old, vault.pointer())
        assertEquals(mapOf("old" to "旧账号昵称"), sharedNicknames)
        assertArrayEquals(byteArrayOf(0, 0), gateway.bytes)

        // 3. 换码后旧尝试的确认命令失效：保留旧会话，仅对新尝试与新候选确认后才提交
        setupWithShared { fakeIdentity(confirmed = false) }
        advanceTimeBy(22)
        runCurrent()
        assertEquals(CandidateConfirm, machine.snapshot.state)
        val staleAttempt = id
        val staleToken = requireNotNull(machine.snapshot.candidateToken)
        gateway.reply = {
            if (gateway.polls.size % 2 == 1) QrEvent(it, "scanned") else confirmation(it)
        }
        machine.submit(Refresh(staleAttempt))
        runCurrent()
        // 对旧尝试提交确认应被忽略
        machine.submit(ConfirmCandidate(staleAttempt, staleToken))
        runCurrent()
        assertEquals(ChallengeReady, machine.snapshot.state)
        assertEquals(old, vault.pointer())
        assertEquals(mapOf("old" to "旧账号昵称"), sharedNicknames)

        // 新尝试到达待确认态后，拿旧令牌确认仍失效
        advanceTimeBy(22)
        runCurrent()
        assertEquals(CandidateConfirm, machine.snapshot.state)
        val newAttempt = id
        val newToken = requireNotNull(machine.snapshot.candidateToken)
        assertNotEquals(staleAttempt, newAttempt)
        assertNotEquals(staleToken, newToken)
        machine.submit(ConfirmCandidate(staleAttempt, staleToken))
        machine.submit(ConfirmCandidate(newAttempt, staleToken))
        runCurrent()
        assertEquals(CandidateConfirm, machine.snapshot.state)
        assertEquals(old, vault.pointer())
        machine.submit(Cancel(newAttempt))
        advanceUntilIdle()
        assertEquals(old, vault.pointer())
        assertEquals(mapOf("old" to "旧账号昵称"), sharedNicknames)

        // 4. 私单归属不符：直接拒收，不进入待确认，保留旧会话与昵称
        setupWithShared { fakeIdentity(confirmed = false, privateOwner = "999") }
        advanceUntilIdle()
        assertEquals(Interrupted, machine.snapshot.state)
        assertEquals(old, vault.pointer())
        assertEquals(mapOf("old" to "旧账号昵称"), sharedNicknames)
        assertArrayEquals(byteArrayOf(0, 0), gateway.bytes)

        // 5. 待确认期间账号代次变化（例如并发退出）：提交前复核代次并拒绝
        setupWithShared { fakeIdentity(confirmed = false) }
        advanceTimeBy(22)
        runCurrent()
        assertEquals(CandidateConfirm, machine.snapshot.state)
        val attemptBeforeLogout = id
        val tokenBeforeLogout = requireNotNull(machine.snapshot.candidateToken)
        assertTrue(vault.logout(old.generation))
        machine.submit(ConfirmCandidate(attemptBeforeLogout, tokenBeforeLogout))
        advanceUntilIdle()
        assertEquals(Interrupted, machine.snapshot.state)
        assertEquals(State.INACTIVE, vault.pointer().state)
        assertEquals(mapOf("old" to "旧账号昵称"), sharedNicknames)
    }

    @Test fun boundedPollingExpiresUntilExplicitRefresh() = runTest {
        setup()
        gateway.reply = { null }
        advanceUntilIdle()
        assertEquals(listOf(10L, 20L, 30L, 40L), gateway.polls)
        assertEquals(Expired, machine.snapshot.state)
        machine.submit(Start)
        assertEquals(1, gateway.created)
        val old = id
        machine.submit(Refresh(old))
        assertNotEquals(old, id)
        gateway.reply = { confirmation(old) }
        advanceUntilIdle()
        assertEquals(2, gateway.created)
        assertEquals(0, gateway.exchanges)
    }

    @Test fun shortDeadlineRejectsInFlightConfirmation() = runTest {
        setup()
        gateway.deadline = 15
        gateway.reply = {
            try { delay(20) } catch (_: kotlinx.coroutines.CancellationException) { }
            confirmation(it)
        }
        advanceUntilIdle()
        assertEquals(Expired, machine.snapshot.state)
        assertEquals(1, gateway.polls.size)
        assertEquals(0, gateway.exchanges)
    }

    @Test fun cancelStopsPollingAndStaleCancelCannotStopRefresh() = runTest {
        setup()
        runCurrent()
        val old = id
        machine.submit(Refresh(old))
        machine.submit(Cancel(old))
        advanceTimeBy(11)
        assertEquals(Scanned, machine.snapshot.state)
        machine.submit(Cancel(id))
        advanceUntilIdle()
        assertEquals(Cancelled, machine.snapshot.state)
        assertEquals(1, gateway.polls.size)
        assertEquals(0, gateway.exchanges)
    }

    @Test fun stopsOnFirstSignalAndPreservesUnknown() = runTest {
        for (signal in listOf(Signal.REGION, Signal.CHALLENGE, Signal.RATE_LIMIT, Signal.DEVICE_LIMIT)) {
            setup()
            gateway.reply = { QrEvent(it, "scanned", signals = setOf(signal)) }
            advanceUntilIdle()
            assertEquals(ChallengeStopped, machine.snapshot.state)
            assertEquals(1, gateway.polls.size)
        }
        setup()
        gateway.reply = { QrEvent(it, "scanned", code = 104003) }
        advanceUntilIdle()
        assertEquals(Interrupted, machine.snapshot.state)
        assertEquals(1, gateway.polls.size)
    }

    @Test fun failedProbeAndCancellationWipeCandidateAndRetainSession() = runTest {
        val old = vault.login(0, "old", Channel.QQ_OAUTH, byteArrayOf(2))
        for (cancel in listOf(false, true)) {
            setup {
                if (cancel) machine.submit(Cancel(id))
                if (cancel) fakeIdentity() else error("probe failed")
            }
            advanceUntilIdle()
            assertEquals(if (cancel) Cancelled else Interrupted, machine.snapshot.state)
            assertEquals(old, vault.pointer())
            assertArrayEquals(byteArrayOf(0, 0), gateway.bytes)
        }
    }
}
