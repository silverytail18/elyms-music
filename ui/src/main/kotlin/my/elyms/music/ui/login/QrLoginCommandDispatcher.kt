package my.elyms.music.ui.login

import my.elyms.music.domain.QrLoginCommand
import my.elyms.music.domain.QrLoginPort
import my.elyms.music.domain.QrLoginSnapshot
import my.elyms.music.domain.QrLoginState

/**
 * Pure Kotlin command dispatcher that binds commands to the currently active [QrLoginSnapshot].
 * Stale snapshots are rejected before reaching [QrLoginPort.submit].
 */
class QrLoginCommandDispatcher(
    private val port: QrLoginPort,
) {
    fun start(renderedSnapshot: QrLoginSnapshot): Boolean {
        if (!isCurrentSnapshot(renderedSnapshot)) return false
        if (renderedSnapshot.state !in STARTABLE_STATES) return false
        port.submit(QrLoginCommand.Start)
        return true
    }

    fun refresh(renderedSnapshot: QrLoginSnapshot): Boolean {
        if (!isCurrentSnapshot(renderedSnapshot)) return false
        if (renderedSnapshot.state != QrLoginState.Expired) return false
        val attemptId = renderedSnapshot.attemptId?.takeIf { it.isNotBlank() } ?: return false
        port.submit(QrLoginCommand.Refresh(attemptId))
        return true
    }

    fun confirmCandidate(renderedSnapshot: QrLoginSnapshot): Boolean {
        if (!isCurrentSnapshot(renderedSnapshot)) return false
        if (renderedSnapshot.state != QrLoginState.CandidateConfirm) return false
        val attemptId = renderedSnapshot.attemptId?.takeIf { it.isNotBlank() } ?: return false
        val token = renderedSnapshot.candidateToken?.takeIf { it.isNotBlank() } ?: return false
        if (renderedSnapshot.candidateNickname.isNullOrBlank()) return false
        port.submit(QrLoginCommand.ConfirmCandidate(attemptId, token))
        return true
    }

    fun cancel(renderedSnapshot: QrLoginSnapshot): Boolean {
        if (!isCurrentSnapshot(renderedSnapshot)) return false
        if (renderedSnapshot.state !in CANCELLABLE_STATES) return false
        val attemptId = renderedSnapshot.attemptId?.takeIf { it.isNotBlank() } ?: return false
        port.submit(QrLoginCommand.Cancel(attemptId))
        return true
    }

    private fun isCurrentSnapshot(rendered: QrLoginSnapshot): Boolean {
        val current = port.snapshot
        return rendered === current || (
            rendered.state == current.state &&
                rendered.attemptId == current.attemptId &&
                rendered.expiresAtMs == current.expiresAtMs &&
                rendered.payload == current.payload &&
                rendered.candidateNickname == current.candidateNickname &&
                rendered.candidateToken == current.candidateToken
            )
    }

    private companion object {
        val STARTABLE_STATES = setOf(
            QrLoginState.Idle,
            QrLoginState.Cancelled,
            QrLoginState.Interrupted,
        )

        val CANCELLABLE_STATES = setOf(
            QrLoginState.Starting,
            QrLoginState.ChallengeReady,
            QrLoginState.Scanned,
            QrLoginState.CandidateConfirm,
        )
    }
}
