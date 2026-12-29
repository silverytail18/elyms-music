package my.elyms.music.ui.login

import my.elyms.music.domain.LoginIssue
import my.elyms.music.domain.QrDriver
import my.elyms.music.domain.QrLoginSnapshot
import my.elyms.music.domain.QrLoginState

enum class QrLoginPrimaryAction {
    None,
    Start,
    Refresh,
    ConfirmCandidate,
}

data class QrLoginUiState(
    val state: QrLoginState,
    val attemptId: String?,
    val headline: String,
    val detail: String,
    val showQr: Boolean,
    val isLoading: Boolean,
    val isSuccess: Boolean,
    val autoRetryStopped: Boolean,
    val countdownSeconds: Int?,
    val countdownLabel: String?,
    val primaryAction: QrLoginPrimaryAction,
    val primaryActionLabel: String?,
    val canCancel: Boolean,
)

/**
 * Pure presentation mapper from [QrLoginSnapshot] to [QrLoginUiState].
 *
 * Countdown is calculated strictly for display using the elapsed-realtime [nowElapsedMs] clock
 * and never transitions [QrLoginState.ChallengeReady] into [QrLoginState.Expired]; expiration is
 * authoritative only when the snapshot itself reports [QrLoginState.Expired].
 */
fun mapQrLoginUiState(
    snapshot: QrLoginSnapshot,
    nowElapsedMs: Long,
): QrLoginUiState {
    val desktop = snapshot.driver == QrDriver.Desktop
    val hasAttempt = !snapshot.attemptId.isNullOrBlank()
    return when (snapshot.state) {
        QrLoginState.Idle -> QrLoginUiState(
            state = snapshot.state,
            attemptId = snapshot.attemptId,
            headline = "QQ 音乐扫码登录",
            detail = "点击下方按钮生成二维码，使用 QQ 音乐 App 扫码确认登录。",
            showQr = false,
            isLoading = false,
            isSuccess = false,
            autoRetryStopped = false,
            countdownSeconds = null,
            countdownLabel = null,
            primaryAction = QrLoginPrimaryAction.Start,
            primaryActionLabel = "开始扫码登录",
            canCancel = false,
        )

        QrLoginState.Starting -> QrLoginUiState(
            state = snapshot.state,
            attemptId = snapshot.attemptId,
            headline = "正在生成二维码…",
            detail = "正在申请扫码会话，请稍候。",
            showQr = false,
            isLoading = true,
            isSuccess = false,
            autoRetryStopped = false,
            countdownSeconds = null,
            countdownLabel = null,
            primaryAction = QrLoginPrimaryAction.None,
            primaryActionLabel = null,
            canCancel = hasAttempt,
        )

        QrLoginState.ChallengeReady -> {
            val countdownSeconds = snapshot.expiresAtMs?.let { expiresAtMs ->
                val remainingMs = (expiresAtMs - nowElapsedMs).coerceAtLeast(0L)
                ((remainingMs + 999L) / 1000L).toInt()
            }
            val countdownLabel = countdownSeconds?.let { seconds ->
                if (seconds > 0) {
                    "剩余有效时间 ${seconds} 秒"
                } else {
                    "即将过期，等待状态更新"
                }
            }
            QrLoginUiState(
                state = snapshot.state,
                attemptId = snapshot.attemptId,
                headline = if (desktop) "请用手机 QQ 扫码" else "请用 QQ 音乐 App 扫码",
                detail = if (desktop) "请用另一台设备上的 QQ 扫描二维码并确认登录。"
                    else "本次申请电脑端登录，可在本机打开 QQ 音乐确认，或用另一台设备扫码。",
                showQr = true,
                isLoading = false,
                isSuccess = false,
                autoRetryStopped = false,
                countdownSeconds = countdownSeconds,
                countdownLabel = countdownLabel,
                primaryAction = QrLoginPrimaryAction.None,
                primaryActionLabel = null,
                canCancel = hasAttempt,
            )
        }

        QrLoginState.Scanned -> QrLoginUiState(
            state = snapshot.state,
            attemptId = snapshot.attemptId,
            headline = "已扫码，待确认",
            detail = if (desktop) "请在手机 QQ 中确认登录。" else "请在 QQ 音乐 App 中确认本次电脑端登录。",
            showQr = false,
            isLoading = true,
            isSuccess = false,
            autoRetryStopped = false,
            countdownSeconds = null,
            countdownLabel = null,
            primaryAction = QrLoginPrimaryAction.None,
            primaryActionLabel = null,
            canCancel = hasAttempt,
        )

        QrLoginState.Confirmed -> QrLoginUiState(
            state = snapshot.state,
            attemptId = snapshot.attemptId,
            headline = "已确认登录",
            detail = "正在建立登录会话，请稍候…",
            showQr = false,
            isLoading = true,
            isSuccess = false,
            autoRetryStopped = false,
            countdownSeconds = null,
            countdownLabel = null,
            primaryAction = QrLoginPrimaryAction.None,
            primaryActionLabel = null,
            canCancel = false,
        )

        QrLoginState.Exchanging -> QrLoginUiState(
            state = snapshot.state,
            attemptId = snapshot.attemptId,
            headline = "正在交换凭据",
            detail = "正在完成授权交换，请稍候…",
            showQr = false,
            isLoading = true,
            isSuccess = false,
            autoRetryStopped = false,
            countdownSeconds = null,
            countdownLabel = null,
            primaryAction = QrLoginPrimaryAction.None,
            primaryActionLabel = null,
            canCancel = false,
        )

        QrLoginState.CandidateVerify -> QrLoginUiState(
            state = snapshot.state,
            attemptId = snapshot.attemptId,
            headline = "正在核验账号信息",
            detail = "正在核验候选身份与曲库归属，请稍候…",
            showQr = false,
            isLoading = true,
            isSuccess = false,
            autoRetryStopped = false,
            countdownSeconds = null,
            countdownLabel = null,
            primaryAction = QrLoginPrimaryAction.None,
            primaryActionLabel = null,
            canCancel = false,
        )

        QrLoginState.CandidateConfirm -> {
            val nickname = snapshot.candidateNickname?.trim().orEmpty()
            val canConfirm = hasAttempt && !snapshot.candidateToken.isNullOrBlank() && nickname.isNotEmpty()
            QrLoginUiState(
                state = snapshot.state,
                attemptId = snapshot.attemptId,
                headline = "请确认登录账号",
                detail = if (nickname.isNotEmpty()) {
                    "已核验候选账号昵称：$nickname。请确认是本人账号后再完成登录。"
                } else {
                    "已核验候选账号，请确认是否为本人账号。"
                },
                showQr = false,
                isLoading = false,
                isSuccess = false,
                autoRetryStopped = false,
                countdownSeconds = null,
                countdownLabel = null,
                primaryAction = if (canConfirm) QrLoginPrimaryAction.ConfirmCandidate else QrLoginPrimaryAction.None,
                primaryActionLabel = if (canConfirm) "确认登录此账号" else null,
                canCancel = hasAttempt,
            )
        }

        QrLoginState.Committed -> QrLoginUiState(
            state = snapshot.state,
            attemptId = snapshot.attemptId,
            headline = "登录成功",
            detail = "已完成扫码登录并切换至新账号会话。",
            showQr = false,
            isLoading = false,
            isSuccess = true,
            autoRetryStopped = false,
            countdownSeconds = null,
            countdownLabel = null,
            primaryAction = QrLoginPrimaryAction.None,
            primaryActionLabel = null,
            canCancel = false,
        )

        QrLoginState.Expired -> QrLoginUiState(
            state = snapshot.state,
            attemptId = snapshot.attemptId,
            headline = if (snapshot.issue == LoginIssue.Expired) "登录已过期" else "二维码已过期",
            detail = snapshot.issue?.message ?: "当前二维码已失效，请刷新获取新的二维码。",
            showQr = false,
            isLoading = false,
            isSuccess = false,
            autoRetryStopped = false,
            countdownSeconds = null,
            countdownLabel = null,
            primaryAction = QrLoginPrimaryAction.Refresh,
            primaryActionLabel = "刷新二维码",
            canCancel = false,
        )

        QrLoginState.Cancelled -> QrLoginUiState(
            state = snapshot.state,
            attemptId = snapshot.attemptId,
            headline = if (snapshot.issue == LoginIssue.Refused) "登录已被拒绝" else "已取消登录",
            detail = snapshot.issue?.message ?: "本次扫码已取消，可重新开始登录。",
            showQr = false,
            isLoading = false,
            isSuccess = false,
            autoRetryStopped = false,
            countdownSeconds = null,
            countdownLabel = null,
            primaryAction = QrLoginPrimaryAction.Start,
            primaryActionLabel = "重新开始",
            canCancel = false,
        )

        QrLoginState.Unavailable -> QrLoginUiState(
            state = snapshot.state,
            attemptId = snapshot.attemptId,
            headline = "登录组件暂不可用",
            detail = if (desktop) "QQ 扫码暂不可用。若两种方式都不可用，请安装包含完整登录组件的版本。"
                else "QQ 音乐扫码暂不可用，可切换到备用的 QQ 扫码。两种方式都需要登录组件。",
            showQr = false,
            isLoading = false,
            isSuccess = false,
            autoRetryStopped = false,
            countdownSeconds = null,
            countdownLabel = null,
            primaryAction = QrLoginPrimaryAction.None,
            primaryActionLabel = null,
            canCancel = false,
        )

        QrLoginState.Interrupted, QrLoginState.ExchangeFailed -> QrLoginUiState(
            state = snapshot.state,
            attemptId = snapshot.attemptId,
            headline = if (snapshot.state == QrLoginState.ExchangeFailed) "扫码换票失败" else "扫码流程中断",
            detail = if (snapshot.state == QrLoginState.ExchangeFailed) {
                (snapshot.issue ?: LoginIssue.Unsuccessful).message +
                    (snapshot.errorCode?.let { "（错误码 $it）" } ?: "")
            } else snapshot.issue?.message ?: "网络连接或会话已中断，请重试。",
            showQr = false,
            isLoading = false,
            isSuccess = false,
            autoRetryStopped = false,
            countdownSeconds = null,
            countdownLabel = null,
            primaryAction = QrLoginPrimaryAction.Start,
            primaryActionLabel = "重试",
            canCancel = false,
        )

        QrLoginState.ChallengeStopped -> QrLoginUiState(
            state = snapshot.state,
            attemptId = snapshot.attemptId,
            headline = "扫码已停止",
            detail = snapshot.issue?.message ?: "触发安全校验或地区限制，已停止自动重试，请稍后再检查网络与账号状态。",
            showQr = false,
            isLoading = false,
            isSuccess = false,
            autoRetryStopped = true,
            countdownSeconds = null,
            countdownLabel = null,
            primaryAction = QrLoginPrimaryAction.None,
            primaryActionLabel = null,
            canCancel = false,
        )
    }
}
