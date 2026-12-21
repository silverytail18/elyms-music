@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package my.elyms.music.data.account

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

    override suspend fun exchange(request: Request<QrExchange>): Candidate {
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

    private fun TestScope.setup(probe: CandidateProbe = CandidateProbe { fakeIdentity() }) {
        gateway = FakeQrGateway { testScheduler.currentTime }
        machine = QrLoginMachine(this, vault, gateway, CandidateVerifier(probe),
            PollSpec(10, 45), now = { testScheduler.currentTime })
        machine.submit(Start)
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

    @Test fun commitsOnceAndRestores() = runTest {
        setup {
            assertEquals(CandidateVerify, machine.snapshot.state)
            fakeIdentity()
        }
        runCurrent()
        assertEquals(ChallengeReady, machine.snapshot.state)
        assertEquals("ZGVtbw==", machine.snapshot.payload)
        advanceTimeBy(11)
        assertEquals(Scanned, machine.snapshot.state)
        advanceUntilIdle()
        assertEquals(Committed, machine.snapshot.state)
        assertNull(machine.snapshot.payload)
        assertEquals(listOf(10L, 20L), gateway.polls)
        assertEquals(1, gateway.exchanges)
        assertEquals(1, gateway.closed)
        assertArrayEquals(byteArrayOf(0, 0), gateway.bytes)
        val restarted = AccountVault(store, keys)
        val active = restarted.pointer()
        assertEquals(Channel.QR, active.channel)
        assertEquals(1L, active.generation)
        assertTrue(restarted.withSession(active) { assertArrayEquals(byteArrayOf(4, 5), it) })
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
