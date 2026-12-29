package my.elyms.music.ui.login

import my.elyms.music.domain.QrLoginCommand
import my.elyms.music.domain.QrDriver
import my.elyms.music.domain.QrLoginSnapshot
import my.elyms.music.domain.QrLoginState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrLoginCommandDispatcherTest {
    @Test fun unavailableOffersExplicitSwitchAndRejectsStaleClicks() {
        val missing = QrLoginSnapshot(QrLoginState.Unavailable, "first")
        val port = FakeQrLoginPort(missing)
        val dispatcher = QrLoginCommandDispatcher(port)
        assertTrue(mapQrLoginUiState(missing, 0).detail.contains("备用"))
        assertTrue(dispatcher.switchDriver(missing))
        assertFalse(dispatcher.switchDriver(missing))
        assertEquals(listOf(QrLoginCommand.SwitchDriver("first", QrDriver.Desktop)), port.submittedCommands)
        val ready = port.snapshot
        assertEquals(QrDriver.Desktop, ready.driver)
        assertTrue(mapQrLoginUiState(ready, 0).headline.contains("手机 QQ"))
        assertTrue(dispatcher.switchDriver(ready))
        assertEquals(QrDriver.Mobile, port.snapshot.driver)
    }

    @Test fun switchingIsDisabledDuringVerificationAndAfterStop() {
        for (state in listOf(QrLoginState.CandidateConfirm, QrLoginState.ChallengeStopped, QrLoginState.Committed)) {
            val port = FakeQrLoginPort(QrLoginSnapshot(state, "a"))
            assertFalse(QrLoginCommandDispatcher(port).switchDriver(port.snapshot))
            assertTrue(port.submittedCommands.isEmpty())
        }
    }

    @Test fun openOnDeviceKeepsSessionOnFailureAndRejectsExpiredOrStaleLinks() {
        val link = "https://y.qq.com/m/client/qr_code_login/authorize.html?qrcode_id=example"
        val ready = QrLoginSnapshot(QrLoginState.ChallengeReady, "a", 100, launchUrl = link)
        val port = FakeQrLoginPort(ready)
        val dispatcher = QrLoginCommandDispatcher(port)
        assertFalse(dispatcher.openOnDevice(ready, 1) { throw SecurityException() })
        assertTrue(port.snapshot === ready)
        assertTrue(dispatcher.openOnDevice(ready, 99) { assertEquals(link, it) })
        assertFalse(dispatcher.openOnDevice(ready, 100) { throw AssertionError() })
        port.setSnapshot(QrLoginSnapshot(QrLoginState.ChallengeReady, "b", 200, launchUrl = "new"))
        assertFalse(dispatcher.openOnDevice(ready, 2) { throw AssertionError() })
        assertTrue(port.submittedCommands.isEmpty())
    }

    @Test fun authorizationNormalizesOneIdentifierWithoutChangingTheTarget() {
        val prefix = "https://y.qq.com/m/client/qr_code_login/authorize.html?qrcode_id="
        assertEquals(prefix + "a~b%2Bc%2Fd%3De%26f", musicAuthorizationUrl(prefix + "a%7Eb%2Bc%2fd%3De%26f"))
        assertEquals(prefix + "x%2By%20z", musicAuthorizationUrl(prefix + "x+y%20z"))
        assertEquals(prefix + "s".repeat(512), musicAuthorizationUrl(prefix + "s".repeat(512)))
        val ready = QrLoginSnapshot(QrLoginState.ChallengeReady, "a", 100, launchUrl = prefix + "x")
        assertTrue(mapQrLoginUiState(ready, 0).detail.contains("电脑端"))
    }

    @Test fun invalidAuthorizationNeverReachesExternalApp() {
        val prefix = "https://y.qq.com/m/client/qr_code_login/authorize.html?qrcode_id="
        val invalid = listOf(
            prefix.replace("https:", "http:") + "x", prefix.replace("y.qq.com", "y.qq.com.invalid") + "x",
            prefix.replace("y.qq.com", "other@y.qq.com") + "x", prefix.replace(".html", ".html/") + "x",
            prefix, prefix + "x&other=y", prefix + "x&qrcode_id=y", prefix + "x#fragment",
            prefix + "%00", prefix + "%0a", prefix + "%20x", prefix + "%", prefix + "%ff",
            prefix + "a".repeat(513), prefix + "%E4%B8%AD".repeat(171), prefix + "z".repeat(2049)
        )
        for (url in invalid) {
            val ready = QrLoginSnapshot(QrLoginState.ChallengeReady, "a", 100, launchUrl = url)
            val dispatcher = QrLoginCommandDispatcher(FakeQrLoginPort(ready))
            assertFalse(dispatcher.openOnDevice(ready, 1) { throw AssertionError() })
        }
    }

    @Test fun unavailableHasExplicitCopyAndNoStartAction() {
        val ui = mapQrLoginUiState(QrLoginSnapshot(QrLoginState.Unavailable), 0)
        assertTrue(ui.headline.contains("不可用"))
        assertEquals(QrLoginPrimaryAction.None, ui.primaryAction)
        assertFalse(ui.showQr)
    }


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
        // 1. Success sequence: ChallengeReady -> Scanned -> Confirmed -> Exchanging -> CandidateVerify -> CandidateConfirm -> ConfirmCandidate -> Committed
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
        val pendingConfirm = successPort.advance()
        assertEquals(QrLoginState.CandidateConfirm, pendingConfirm.state)
        assertEquals("合成账号", pendingConfirm.candidateNickname)
        assertEquals("candidate-s-1", pendingConfirm.candidateToken)
        // 未确认前继续 advance 不会自动提交
        assertEquals(QrLoginState.CandidateConfirm, successPort.advance().state)
        // 错令牌提交无效
        successPort.submit(QrLoginCommand.ConfirmCandidate("s-1", "wrong-token"))
        assertEquals(QrLoginState.CandidateConfirm, successPort.snapshot.state)
        // 显式确认后才提交
        assertTrue(dispatcher.confirmCandidate(successPort.snapshot))
        assertEquals(QrLoginState.Committed, successPort.snapshot.state)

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

    @Test
    fun renderFrameWiringCapturesImmutableSnapshotSoStaleCallbacksSubmitNoCommands() {
        // 1. Cancel race: save A's cancel callback, advance state & port to cancellable B, invoke old A callback.
        val snapshotA = QrLoginSnapshot(
            state = QrLoginState.ChallengeReady,
            attemptId = "attempt-A",
            expiresAtMs = 60_000L,
            payload = FakeQrLoginPort.FAKE_QR_PNG_BASE64,
        )
        val snapshotB = QrLoginSnapshot(
            state = QrLoginState.ChallengeReady,
            attemptId = "attempt-B",
            expiresAtMs = 90_000L,
            payload = FakeQrLoginPort.FAKE_QR_PNG_BASE64,
        )
        val cancelPort = FakeQrLoginPort(snapshotA)
        val cancelDispatcher = QrLoginCommandDispatcher(cancelPort)
        var screenState = cancelPort.snapshot
        val frameA = createQrLoginRenderFrame(
            renderedSnapshot = screenState,
            nowElapsedMs = 10_000L,
            dispatcher = cancelDispatcher,
            onAfterCommand = { screenState = cancelPort.snapshot },
        )
        val savedCancelA = frameA.onCancel

        // State and port both advance to B before recomposition replaces savedCancelA.
        cancelPort.setSnapshot(snapshotB)
        screenState = cancelPort.snapshot

        assertFalse(savedCancelA())
        assertTrue(cancelPort.submittedCommands.isEmpty())
        assertEquals("attempt-B", cancelPort.snapshot.attemptId)
        assertEquals(QrLoginState.ChallengeReady, cancelPort.snapshot.state)

        // 2. Refresh race: save Expired A's primaryAction callback, advance state & port to Expired B.
        val expiredA = QrLoginSnapshot(QrLoginState.Expired, attemptId = "exp-A")
        val expiredB = QrLoginSnapshot(QrLoginState.Expired, attemptId = "exp-B")
        val refreshPort = FakeQrLoginPort(expiredA)
        val refreshDispatcher = QrLoginCommandDispatcher(refreshPort)
        var refreshScreenState = refreshPort.snapshot
        val expiredFrameA = createQrLoginRenderFrame(
            renderedSnapshot = refreshScreenState,
            nowElapsedMs = 10_000L,
            dispatcher = refreshDispatcher,
            onAfterCommand = { refreshScreenState = refreshPort.snapshot },
        )
        val savedRefreshA = expiredFrameA.onPrimaryAction

        refreshPort.setSnapshot(expiredB)
        refreshScreenState = refreshPort.snapshot

        assertFalse(savedRefreshA())
        assertTrue(refreshPort.submittedCommands.isEmpty())
        assertEquals("exp-B", refreshPort.snapshot.attemptId)
        assertEquals(QrLoginState.Expired, refreshPort.snapshot.state)
    }

    @Test
    fun fakePortCancelTerminatesOldScriptAndRestartAssignsNewAttemptId() {
        val port = FakeQrLoginPort()
        port.programScenario(FakeQrLoginScenario.Success, attemptId = "old-1")

        port.submit(QrLoginCommand.Start)
        assertEquals(QrLoginState.Starting, port.snapshot.state)
        assertEquals("old-1", port.snapshot.attemptId)

        assertEquals(QrLoginState.ChallengeReady, port.advance().state)
        assertEquals("old-1", port.snapshot.attemptId)

        // Cancel active attempt -> script must be discarded, advance must not resurrect Scanned.
        port.submit(QrLoginCommand.Cancel("old-1"))
        assertEquals(QrLoginState.Cancelled, port.snapshot.state)
        assertEquals("old-1", port.snapshot.attemptId)
        assertEquals(QrLoginState.Cancelled, port.advance().state)

        // Restarting after Cancel must allocate a brand-new attemptId and never replay old-1's Scanned/Committed.
        port.submit(QrLoginCommand.Start)
        val restarted = port.snapshot
        assertEquals(QrLoginState.ChallengeReady, restarted.state)
        assertNotNull(restarted.attemptId)
        assertNotEquals("old-1", restarted.attemptId)
        assertEquals(restarted.attemptId, port.advance().attemptId)
        assertEquals(QrLoginState.ChallengeReady, port.snapshot.state)
    }

    @Test
    fun fakePortTerminalStatesDoNotRevertAndStaleCancelIsIgnored() {
        // 1. Committed cannot be reverted by Cancel or Refresh with same attemptId.
        val port = FakeQrLoginPort()
        port.programScenario(FakeQrLoginScenario.Success, attemptId = "commit-1")
        port.submit(QrLoginCommand.Start)
        repeat(6) { port.advance() }
        assertEquals(QrLoginState.CandidateConfirm, port.snapshot.state)
        port.submit(QrLoginCommand.ConfirmCandidate("commit-1", port.snapshot.candidateToken!!))
        assertEquals(QrLoginState.Committed, port.snapshot.state)

        port.submit(QrLoginCommand.Cancel("commit-1"))
        assertEquals(QrLoginState.Committed, port.snapshot.state)
        assertEquals("commit-1", port.snapshot.attemptId)

        port.submit(QrLoginCommand.Refresh("commit-1"))
        assertEquals(QrLoginState.Committed, port.snapshot.state)
        assertEquals("commit-1", port.snapshot.attemptId)

        // 2. Stale Cancel with wrong attemptId does not cancel active attempt.
        val activePort = FakeQrLoginPort()
        activePort.submit(QrLoginCommand.Start)
        val activeId = activePort.snapshot.attemptId!!
        activePort.submit(QrLoginCommand.Cancel("wrong-attempt-id"))
        assertEquals(QrLoginState.ChallengeReady, activePort.snapshot.state)
        assertEquals(activeId, activePort.snapshot.attemptId)

        // 3. Cancel on Expired/ChallengeStopped/Interrupted terminal states does not overwrite them.
        val stoppedPort = FakeQrLoginPort(
            QrLoginSnapshot(QrLoginState.ChallengeStopped, attemptId = "stop-1"),
        )
        stoppedPort.submit(QrLoginCommand.Cancel("stop-1"))
        assertEquals(QrLoginState.ChallengeStopped, stoppedPort.snapshot.state)
    }

    @Test
    fun fakePortAlignsStartAndRefreshSemanticsWithQrLoginMachine() {
        // 1. Duplicate Start while active is ignored and preserves active attempt & script.
        val activePort = FakeQrLoginPort()
        activePort.programScenario(FakeQrLoginScenario.Success, attemptId = "dup-1")
        activePort.submit(QrLoginCommand.Start)
        assertEquals(QrLoginState.Starting, activePort.snapshot.state)
        activePort.submit(QrLoginCommand.Start)
        assertEquals(QrLoginState.Starting, activePort.snapshot.state)
        assertEquals("dup-1", activePort.snapshot.attemptId)
        assertEquals(QrLoginState.ChallengeReady, activePort.advance().state)

        // 2. Start while Expired is ignored (must Refresh instead).
        val expiredPort = FakeQrLoginPort()
        expiredPort.programScenario(FakeQrLoginScenario.Expired, attemptId = "exp-1")
        expiredPort.submit(QrLoginCommand.Start)
        expiredPort.advance() // ChallengeReady
        expiredPort.advance() // Expired
        assertEquals(QrLoginState.Expired, expiredPort.snapshot.state)
        expiredPort.submit(QrLoginCommand.Start)
        assertEquals(QrLoginState.Expired, expiredPort.snapshot.state)
        assertEquals("exp-1", expiredPort.snapshot.attemptId)

        // 3. Refresh matching an active attempt terminates old script and starts a new attemptId.
        val refreshActivePort = FakeQrLoginPort()
        refreshActivePort.programScenario(FakeQrLoginScenario.Success, attemptId = "act-1")
        refreshActivePort.submit(QrLoginCommand.Start)
        assertEquals(QrLoginState.ChallengeReady, refreshActivePort.advance().state)
        refreshActivePort.submit(QrLoginCommand.Refresh("act-1"))
        val refreshed = refreshActivePort.snapshot
        assertEquals(QrLoginState.ChallengeReady, refreshed.state)
        assertNotEquals("act-1", refreshed.attemptId)
        // Old act-1 script must not resurrect on advance.
        assertEquals(QrLoginState.ChallengeReady, refreshActivePort.advance().state)
        assertEquals(refreshed.attemptId, refreshActivePort.snapshot.attemptId)
    }

    @Test
    fun fakePortDefaultClockAlignsWithScreenClock() {
        val port = FakeQrLoginPort(ttlMs = 120_000L)
        port.submit(QrLoginCommand.Start)
        val ui = mapQrLoginUiState(
            snapshot = port.snapshot,
            nowElapsedMs = defaultElapsedRealtimeMs(),
        )
        assertTrue(ui.showQr)
        val remaining = ui.countdownSeconds
        assertNotNull(remaining)
        assertTrue("expected fresh QR to have positive countdown, got $remaining", remaining!! > 60)
    }

    @Test
    fun fakePortCancelAndRestartAvoidsScriptedAttemptIdCollision() {
        val port = FakeQrLoginPort()
        port.programScenario(FakeQrLoginScenario.Success, attemptId = "fake-attempt-1")

        port.submit(QrLoginCommand.Start)
        assertEquals(QrLoginState.Starting, port.snapshot.state)
        assertEquals("fake-attempt-1", port.snapshot.attemptId)

        assertEquals(QrLoginState.ChallengeReady, port.advance().state)
        assertEquals("fake-attempt-1", port.snapshot.attemptId)

        port.submit(QrLoginCommand.Cancel("fake-attempt-1"))
        assertEquals(QrLoginState.Cancelled, port.snapshot.state)
        assertEquals("fake-attempt-1", port.snapshot.attemptId)

        // Restarting must avoid reusing "fake-attempt-1" introduced by programScenario.
        port.submit(QrLoginCommand.Start)
        val restarted = port.snapshot
        assertEquals(QrLoginState.ChallengeReady, restarted.state)
        assertNotNull(restarted.attemptId)
        assertNotEquals("fake-attempt-1", restarted.attemptId)

        // Replaying the stale Cancel for "fake-attempt-1" must not affect the new attempt.
        port.submit(QrLoginCommand.Cancel("fake-attempt-1"))
        assertEquals(restarted.attemptId, port.snapshot.attemptId)
        assertEquals(QrLoginState.ChallengeReady, port.snapshot.state)
        assertEquals(restarted.attemptId, port.advance().attemptId)
        assertEquals(QrLoginState.ChallengeReady, port.snapshot.state)
    }

    @Test
    fun fakePortRefreshAvoidsScriptedAndSnapshotAttemptIdCollisions() {
        // 1. Active attempt Refresh avoids both scripted and prior snapshot attempt IDs.
        val port = FakeQrLoginPort(
            initialSnapshot = QrLoginSnapshot(QrLoginState.Idle, attemptId = "fake-attempt-2"),
        )
        port.programScenario(FakeQrLoginScenario.Success, attemptId = "fake-attempt-1")

        port.submit(QrLoginCommand.Start)
        assertEquals(QrLoginState.ChallengeReady, port.advance().state)
        assertEquals("fake-attempt-1", port.snapshot.attemptId)

        port.submit(QrLoginCommand.Refresh("fake-attempt-1"))
        val refreshed = port.snapshot
        assertEquals(QrLoginState.ChallengeReady, refreshed.state)
        assertNotNull(refreshed.attemptId)
        assertNotEquals("fake-attempt-1", refreshed.attemptId)
        assertNotEquals("fake-attempt-2", refreshed.attemptId)

        // Stale commands carrying old attempt IDs must have no effect on the refreshed attempt.
        port.submit(QrLoginCommand.Cancel("fake-attempt-1"))
        port.submit(QrLoginCommand.Refresh("fake-attempt-1"))
        port.submit(QrLoginCommand.Cancel("fake-attempt-2"))
        assertEquals(refreshed.attemptId, port.snapshot.attemptId)
        assertEquals(QrLoginState.ChallengeReady, port.snapshot.state)
        assertEquals(refreshed.attemptId, port.advance().attemptId)
        assertEquals(QrLoginState.ChallengeReady, port.snapshot.state)

        // 2. Refresh from an initial Expired snapshot also avoids colliding with its attempt ID.
        val expiredPort = FakeQrLoginPort(
            initialSnapshot = QrLoginSnapshot(QrLoginState.Expired, attemptId = "fake-attempt-1"),
        )
        expiredPort.submit(QrLoginCommand.Refresh("fake-attempt-1"))
        val newAttempt = expiredPort.snapshot
        assertEquals(QrLoginState.ChallengeReady, newAttempt.state)
        assertNotNull(newAttempt.attemptId)
        assertNotEquals("fake-attempt-1", newAttempt.attemptId)

        expiredPort.submit(QrLoginCommand.Cancel("fake-attempt-1"))
        expiredPort.submit(QrLoginCommand.Refresh("fake-attempt-1"))
        assertEquals(newAttempt.attemptId, expiredPort.snapshot.attemptId)
        assertEquals(QrLoginState.ChallengeReady, expiredPort.snapshot.state)
    }
}
