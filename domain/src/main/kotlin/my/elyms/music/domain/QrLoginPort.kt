package my.elyms.music.domain

enum class QrLoginState {
    Idle, Starting, ChallengeReady, Scanned, Confirmed, Exchanging, CandidateVerify,
    Committed, Expired, Cancelled, Interrupted, ChallengeStopped
}

// Render the supplied PNG (plain Base64) directly. Never log or persist it.
// expiresAtMs uses elapsed realtime since boot, including sleep.
class QrLoginSnapshot(
    val state: QrLoginState,
    val attemptId: String? = null,
    val expiresAtMs: Long? = null,
    val payload: String? = null
)

sealed interface QrLoginCommand {
    data object Start : QrLoginCommand
    data class Refresh(val attemptId: String) : QrLoginCommand
    data class Cancel(val attemptId: String) : QrLoginCommand
}

interface QrLoginPort {
    val snapshot: QrLoginSnapshot

    // Non-blocking. Stale commands are ignored. Read snapshot for subsequent changes.
    fun submit(command: QrLoginCommand)
}
