package my.elyms.music.ui.login

import my.elyms.music.domain.QrDriver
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

    fun switchDriver(rendered: QrLoginSnapshot): Boolean {
        if (!isCurrentSnapshot(rendered) || !rendered.canSwitchDriver) return false
        val target = if (rendered.driver == QrDriver.Mobile) QrDriver.Desktop else QrDriver.Mobile
        port.submit(QrLoginCommand.SwitchDriver(rendered.attemptId, target))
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

    // 仅拉起当前有效二维码的授权页，不提交登录命令。没有处理应用时保留二维码。
    internal fun openOnDevice(rendered: QrLoginSnapshot, now: Long, open: (String) -> Unit): Boolean {
        if (!isCurrentSnapshot(rendered) || rendered.state != QrLoginState.ChallengeReady) return false
        if (rendered.attemptId.isNullOrBlank() || now >= (rendered.expiresAtMs ?: return false)) return false
        val url = rendered.launchUrl?.let(::musicAuthorizationUrl) ?: return false
        return try {
            open(url)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun isCurrentSnapshot(rendered: QrLoginSnapshot): Boolean {
        val current = port.snapshot
        return rendered === current || (
            rendered.state == current.state &&
                rendered.driver == current.driver &&
                rendered.attemptId == current.attemptId &&
                rendered.expiresAtMs == current.expiresAtMs &&
                rendered.payload == current.payload &&
                rendered.launchUrl == current.launchUrl &&
                rendered.candidateNickname == current.candidateNickname &&
                rendered.candidateToken == current.candidateToken
            )
    }

    private companion object {
        val STARTABLE_STATES = setOf(
            QrLoginState.Idle,
            QrLoginState.Cancelled,
            QrLoginState.Interrupted,
            QrLoginState.ExchangeFailed,
        )

        val CANCELLABLE_STATES = setOf(
            QrLoginState.Starting,
            QrLoginState.ChallengeReady,
            QrLoginState.Scanned,
            QrLoginState.CandidateConfirm,
        )
    }
}
