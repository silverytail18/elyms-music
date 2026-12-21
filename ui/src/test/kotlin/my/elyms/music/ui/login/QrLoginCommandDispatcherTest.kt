package my.elyms.music.ui.login

import my.elyms.music.domain.QrLoginCommand
import my.elyms.music.domain.QrLoginSnapshot
import my.elyms.music.domain.QrLoginState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QrLoginCommandDispatcherTest {

    @Test
    fun startSubmitsOnlyFromStartableCurrentSnapshot() {
        val port = FakeQrLoginPort(QrLoginSnapshot(QrLoginState.Idle))
        val dispatcher = QrLoginCommandDispatcher(port)

        val idleSnapshot = port.snapshot
        assertTrue(dispatcher.start(idleSnapshot))
        assertEquals(listOf(QrLoginCommand.Start), port.submittedCommands)

        // Old idle snapshot is now stale and must be rejected.
        assertFalse(dispatcher.start(idleSnapshot))
        assertEquals(1, port.submittedCommands.size)
    }

    @Test
    fun refreshBindsCurrentAttemptIdAndRejectsStaleSnapshot() {
        val expiredA1 = QrLoginSnapshot(QrLoginState.Expired, attemptId = "attempt-1")
        val port = FakeQrLoginPort(expiredA1)
        val dispatcher = QrLoginCommandDispatcher(port)

        // Advance port to a new attempt before user clicks stale UI snapshot.
        port.setSnapshot(QrLoginSnapshot(QrLoginState.Expired, attemptId = "attempt-2"))
        assertFalse(dispatcher.refresh(expiredA1))
        assertTrue(port.submittedCommands.isEmpty())

        // Current snapshot submits Refresh with its own attemptId.
        val currentExpired = port.snapshot
        assertTrue(dispatcher.refresh(currentExpired))
        assertEquals(listOf(QrLoginCommand.Refresh("attempt-2")), port.submittedCommands)
        assertEquals(QrLoginState.ChallengeReady, port.snapshot.state)
    }

    @Test
    fun cancelBindsCurrentAttemptIdAndRejectsStaleOrBlankAttempt() {
        val missingAttempt = QrLoginSnapshot(QrLoginState.ChallengeReady, attemptId = null)
        val port = FakeQrLoginPort(missingAttempt)
        val dispatcher = QrLoginCommandDispatcher(port)

        assertFalse(dispatcher.cancel(missingAttempt))
        assertTrue(port.submittedCommands.isEmpty())

        val activeA1 = QrLoginSnapshot(
            state = QrLoginState.ChallengeReady,
            attemptId = "attempt-1",
            expiresAtMs = 30_000L,
            payload = FakeQrLoginPort.FAKE_QR_PNG_BASE64,
        )
        port.setSnapshot(activeA1)
        assertTrue(dispatcher.cancel(activeA1))
        assertEquals(listOf(QrLoginCommand.Cancel("attempt-1")), port.submittedCommands)
        assertEquals(QrLoginState.Cancelled, port.snapshot.state)

        // Stale activeA1 cannot cancel again.
        assertFalse(dispatcher.cancel(activeA1))
        assertEquals(1, port.submittedCommands.size)
    }

    @Test
    fun fakePortDrivesSuccessExpiredAndChallengeStoppedScenarios() {
        // 1. Success sequence: ChallengeReady -> Scanned -> Confirmed -> Exchanging -> CandidateVerify -> Committed
        val successPort = FakeQrLoginPort()
        successPort.programScenario(FakeQrLoginScenario.Success, attemptId = "s-1")
        val dispatcher = QrLoginCommandDispatcher(successPort)
        assertTrue(dispatcher.start(successPort.snapshot))
        assertEquals(QrLoginState.Starting, successPort.snapshot.state)
        assertEquals(QrLoginState.ChallengeReady, successPort.advance().state)
        assertEquals(QrLoginState.Scanned, successPort.advance().state)
        assertEquals(QrLoginState.Confirmed, successPort.advance().state)
        assertEquals(QrLoginState.Exchanging, successPort.advance().state)
        assertEquals(QrLoginState.CandidateVerify, successPort.advance().state)
        assertEquals(QrLoginState.Committed, successPort.advance().state)

        // 2. Expired sequence followed by Refresh
        val expiredPort = FakeQrLoginPort()
        expiredPort.programScenario(FakeQrLoginScenario.Expired, attemptId = "e-1")
        val expiredDispatcher = QrLoginCommandDispatcher(expiredPort)
        assertTrue(expiredDispatcher.start(expiredPort.snapshot))
        assertEquals(QrLoginState.ChallengeReady, expiredPort.advance().state)
        assertEquals(QrLoginState.Expired, expiredPort.advance().state)
        assertTrue(expiredDispatcher.refresh(expiredPort.snapshot))
        assertEquals(QrLoginState.ChallengeReady, expiredPort.snapshot.state)

        // 3. ChallengeStopped sequence stops and disallows Start/Refresh/Cancel
        val stoppedPort = FakeQrLoginPort()
        stoppedPort.programScenario(FakeQrLoginScenario.ChallengeStopped, attemptId = "c-1")
        val stoppedDispatcher = QrLoginCommandDispatcher(stoppedPort)
        assertTrue(stoppedDispatcher.start(stoppedPort.snapshot))
        assertEquals(QrLoginState.ChallengeReady, stoppedPort.advance().state)
        assertEquals(QrLoginState.ChallengeStopped, stoppedPort.advance().state)
        assertFalse(stoppedDispatcher.start(stoppedPort.snapshot))
        assertFalse(stoppedDispatcher.refresh(stoppedPort.snapshot))
        assertFalse(stoppedDispatcher.cancel(stoppedPort.snapshot))
    }
}
