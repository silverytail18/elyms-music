package my.elyms.music.domain

enum class QrLoginState {
    Idle, Starting, ChallengeReady, Scanned, Confirmed, Exchanging, CandidateVerify,
    CandidateConfirm, Committed, Expired, Cancelled, Interrupted, ChallengeStopped, Unavailable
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
    val launchUrl: String? = null
)

sealed interface QrLoginCommand {
    data object Start : QrLoginCommand
    data class Refresh(val attemptId: String) : QrLoginCommand
    data class Cancel(val attemptId: String) : QrLoginCommand
    data class ConfirmCandidate(val attemptId: String, val candidateToken: String) : QrLoginCommand
}

interface QrLoginPort {
    val snapshot: QrLoginSnapshot

    // Non-blocking. Stale commands are ignored. Read snapshot for subsequent changes.
    fun submit(command: QrLoginCommand)
}
