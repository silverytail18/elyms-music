package my.elyms.music.ui.login

import my.elyms.music.domain.LoginIssue
import my.elyms.music.domain.QrLoginSnapshot
import my.elyms.music.domain.QrLoginState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrLoginUiStateMapperTest {
    @Test fun exchangeFailureShowsOnlyTypedHintAndOptionalNumericCodeAndAllowsManualRestart() {
        val failed = QrLoginSnapshot(QrLoginState.ExchangeFailed, "a", issue = LoginIssue.Binding, errorCode = 20274)
        val state = mapQrLoginUiState(failed, 0)
        assertEquals("扫码换票失败", state.headline)
        assertEquals(LoginIssue.Binding.message + "（错误码 20274）", state.detail)
        assertFalse(state.showQr)
        assertTrue(failed.canSwitchDriver)
        assertEquals(QrLoginPrimaryAction.Start, state.primaryAction)
        val port = FakeQrLoginPort(failed)
        assertTrue(QrLoginCommandDispatcher(port).start(failed))
        assertEquals(1, port.submittedCommands.size)
        val noCode = QrLoginSnapshot(QrLoginState.ExchangeFailed, issue = LoginIssue.Network)
        assertEquals(LoginIssue.Network.message, mapQrLoginUiState(noCode, 0).detail)
        assertEquals("扫码流程中断", mapQrLoginUiState(QrLoginSnapshot(QrLoginState.Interrupted), 0).headline)
    }

    @Test fun specificCopyPreservesStoppedActionsAndDistinguishesRefusal() {
        fun show(state: QrLoginState, issue: LoginIssue?) =
            mapQrLoginUiState(QrLoginSnapshot(state, issue = issue), 0)
        val stopped = show(QrLoginState.ChallengeStopped, LoginIssue.DeviceLimit)
        assertTrue(stopped.detail.contains("管理设备"))
        assertTrue(stopped.autoRetryStopped)
        assertEquals(QrLoginPrimaryAction.None, stopped.primaryAction)
        assertTrue(show(QrLoginState.Cancelled, LoginIssue.Refused).headline.contains("拒绝"))
        assertTrue(show(QrLoginState.Cancelled, null).headline.contains("取消"))
        assertEquals("登录已过期，请重新登录", show(QrLoginState.Expired, LoginIssue.Expired).detail)
        assertTrue(show(QrLoginState.Interrupted, LoginIssue.Network).detail.contains("重试"))
    }


    @Test
    fun allQrLoginStatesMapWithNonBlankCopy() {
        for (state in QrLoginState.entries) {
            val snapshot = QrLoginSnapshot(
                state = state,
                attemptId = if (state == QrLoginState.Idle) null else "attempt-1",
                expiresAtMs = if (state == QrLoginState.ChallengeReady) 25_000L else null,
                payload = if (state == QrLoginState.ChallengeReady) FakeQrLoginPort.FAKE_QR_PNG_BASE64 else null,
                candidateNickname = if (state == QrLoginState.CandidateConfirm) "测试昵称" else null,
                candidateToken = if (state == QrLoginState.CandidateConfirm) "token-1" else null,
            )
            val ui = mapQrLoginUiState(snapshot, nowElapsedMs = 10_000L)
            assertEquals(state, ui.state)
            assertTrue("headline blank for $state", ui.headline.isNotBlank())
            assertTrue("detail blank for $state", ui.detail.isNotBlank())
        }
    }

    @Test
    fun candidateConfirmShowsNicknameConfirmActionAndCancel() {
        val ui = mapQrLoginUiState(
            QrLoginSnapshot(
                state = QrLoginState.CandidateConfirm,
                attemptId = "a-confirm",
                expiresAtMs = 30_000L,
                candidateNickname = "银拾测试",
                candidateToken = "tok-confirm",
            ),
            nowElapsedMs = 5_000L,
        )
        assertTrue(ui.detail.contains("银拾测试"))
        assertEquals(QrLoginPrimaryAction.ConfirmCandidate, ui.primaryAction)
        assertNotNull(ui.primaryActionLabel)
        assertTrue(ui.canCancel)
        assertFalse(ui.isLoading)
        assertFalse(ui.isSuccess)
    }

    @Test
    fun idleStateShowsStartAction() {
        val ui = mapQrLoginUiState(QrLoginSnapshot(QrLoginState.Idle), nowElapsedMs = 0L)
        assertEquals(QrLoginPrimaryAction.Start, ui.primaryAction)
        assertNotNull(ui.primaryActionLabel)
        assertFalse(ui.showQr)
        assertFalse(ui.isLoading)
        assertFalse(ui.canCancel)
        assertFalse(ui.autoRetryStopped)
    }

    @Test
    fun challengeReadyShowsQrPromptAndCountdown() {
        val snapshot = QrLoginSnapshot(
            state = QrLoginState.ChallengeReady,
            attemptId = "a-1",
            expiresAtMs = 45_500L,
            payload = FakeQrLoginPort.FAKE_QR_PNG_BASE64,
        )
        val ui = mapQrLoginUiState(snapshot, nowElapsedMs = 15_000L)
        assertTrue(ui.showQr)
        assertTrue(ui.headline.contains("请用 QQ 音乐 App 扫码"))
        assertEquals(31, ui.countdownSeconds)
        assertNotNull(ui.countdownLabel)
        assertTrue(ui.canCancel)
        assertEquals(QrLoginPrimaryAction.None, ui.primaryAction)
    }

    @Test
    fun countdownAtOrPastExpiryDoesNotSelfTransitionToExpired() {
        val snapshot = QrLoginSnapshot(
            state = QrLoginState.ChallengeReady,
            attemptId = "a-1",
            expiresAtMs = 10_000L,
            payload = FakeQrLoginPort.FAKE_QR_PNG_BASE64,
        )
        val ui = mapQrLoginUiState(snapshot, nowElapsedMs = 20_000L)
        assertEquals(QrLoginState.ChallengeReady, ui.state)
        assertTrue(ui.showQr)
        assertEquals(0, ui.countdownSeconds)
        assertEquals(QrLoginPrimaryAction.None, ui.primaryAction)
    }

    @Test
    fun inProgressStatesShowLoadingAndNoPrimaryAction() {
        val inProgress = listOf(
            QrLoginState.Starting,
            QrLoginState.Scanned,
            QrLoginState.Confirmed,
            QrLoginState.Exchanging,
            QrLoginState.CandidateVerify,
        )
        for (state in inProgress) {
            val ui = mapQrLoginUiState(
                QrLoginSnapshot(state = state, attemptId = "a-2"),
                nowElapsedMs = 1_000L,
            )
            assertTrue("expected loading for $state", ui.isLoading)
            assertFalse("expected no QR for $state", ui.showQr)
            assertEquals(QrLoginPrimaryAction.None, ui.primaryAction)
            assertNull(ui.countdownSeconds)
        }
    }

    @Test
    fun committedStateMarksSuccess() {
        val ui = mapQrLoginUiState(
            QrLoginSnapshot(QrLoginState.Committed, attemptId = "a-3"),
            nowElapsedMs = 5_000L,
        )
        assertTrue(ui.isSuccess)
        assertFalse(ui.isLoading)
        assertFalse(ui.canCancel)
        assertEquals(QrLoginPrimaryAction.None, ui.primaryAction)
    }

    @Test
    fun expiredCancelledInterruptedProvideRecoveryActions() {
        val expired = mapQrLoginUiState(
            QrLoginSnapshot(QrLoginState.Expired, attemptId = "a-4"),
            nowElapsedMs = 5_000L,
        )
        assertEquals(QrLoginPrimaryAction.Refresh, expired.primaryAction)
        assertFalse(expired.canCancel)

        val cancelled = mapQrLoginUiState(
            QrLoginSnapshot(QrLoginState.Cancelled, attemptId = "a-4"),
            nowElapsedMs = 5_000L,
        )
        assertEquals(QrLoginPrimaryAction.Start, cancelled.primaryAction)

        val interrupted = mapQrLoginUiState(
            QrLoginSnapshot(QrLoginState.Interrupted, attemptId = "a-4"),
            nowElapsedMs = 5_000L,
        )
        assertEquals(QrLoginPrimaryAction.Start, interrupted.primaryAction)
    }

    @Test
    fun challengeStoppedFlagsAutoRetryStoppedWithNoPrimaryAction() {
        val ui = mapQrLoginUiState(
            QrLoginSnapshot(QrLoginState.ChallengeStopped, attemptId = "a-5"),
            nowElapsedMs = 5_000L,
        )
        assertTrue(ui.autoRetryStopped)
        assertFalse(ui.isLoading)
        assertFalse(ui.canCancel)
        assertEquals(QrLoginPrimaryAction.None, ui.primaryAction)
    }
}
