package my.elyms.music.domain

enum class QrDriver { Mobile, Desktop }

enum class QrLoginState {
    Idle, Starting, ChallengeReady, Scanned, Confirmed, Exchanging, CandidateVerify,
    CandidateConfirm, Committed, Expired, Cancelled, Interrupted, ExchangeFailed, ChallengeStopped, Unavailable
}

// Render the supplied PNG (plain Base64) directly. Never log or persist it.
// expiresAtMs uses elapsed realtime since boot, including sleep.
// candidateNickname and candidateToken are populated only in CandidateConfirm.
class QrLoginSnapshot(
    val state: QrLoginState,
    val attemptId: String? = null,
    val expiresAtMs: Long? = null,
    val payload: String? = null,
    val candidateNickname: String? = null,
    val candidateToken: String? = null,
    // 与二维码同寿命，仅用于当前页面拉起确认，不记录或持久化。
    val launchUrl: String? = null,
    val driver: QrDriver = QrDriver.Mobile,
    val issue: LoginIssue? = null,
    // 仅移动扫码换票失败时随定型提示显示。不得填 JNI 状态码或从错误文案提取。
    val errorCode: Long? = null,
) {
    // 已进入换票、候选确认或安全停机时不允许用切换命令另起一单。
    val canSwitchDriver: Boolean get() = when (state) {
        QrLoginState.Idle, QrLoginState.Starting, QrLoginState.ChallengeReady, QrLoginState.Scanned,
        QrLoginState.Expired, QrLoginState.Cancelled, QrLoginState.Interrupted,
        QrLoginState.ExchangeFailed, QrLoginState.Unavailable -> true
        else -> false
    }
}

sealed interface QrLoginCommand {
    data object Start : QrLoginCommand
    data class SwitchDriver(val attemptId: String?, val target: QrDriver) : QrLoginCommand
    data class Refresh(val attemptId: String) : QrLoginCommand
    data class Cancel(val attemptId: String) : QrLoginCommand
    data class ConfirmCandidate(val attemptId: String, val candidateToken: String) : QrLoginCommand
}

interface QrLoginPort {
    val snapshot: QrLoginSnapshot

    // Non-blocking. Stale commands are ignored. Read snapshot for subsequent changes.
    fun submit(command: QrLoginCommand)
}
