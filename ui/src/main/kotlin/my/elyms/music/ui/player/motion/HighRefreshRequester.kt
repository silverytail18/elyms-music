package my.elyms.music.ui.player.motion

/**
 * Pure Kotlin representation of an Android display mode reported by the system.
 */
data class DisplayModeCandidate(
    val modeId: Int,
    val physicalWidth: Int,
    val physicalHeight: Int,
    val refreshRateHz: Float,
)

/**
 * Refresh-rate intent produced by [HighRefreshRequester] (P11).
 *
 * High refresh is only requested while the player/lyrics screen is visible and is restored to
 * [SystemDefault] immediately on exit.
 */
sealed interface RefreshRateRequest {
    /** Restore platform default (`preferredDisplayModeId = 0`, `preferredRefreshRate = 0f`). */
    data object SystemDefault : RefreshRateRequest

    /** Request the highest system-allowed mode/rate for the current screen. */
    data class PreferHighRefresh(
        val preferredModeId: Int? = null,
        val preferredRefreshRateHz: Float = DEFAULT_HIGH_REFRESH_HZ,
    ) : RefreshRateRequest
}

/**
 * Platform sink applying a [RefreshRateRequest] to an Android Window (or fake in JVM tests).
 */
fun interface HighRefreshSink {
    fun apply(request: RefreshRateRequest)
}

const val DEFAULT_HIGH_REFRESH_HZ: Float = 120f
const val DEFAULT_MIN_HIGH_REFRESH_HZ: Float = 90f

/**
 * Selects the highest-refresh display mode within system-supported modes that matches the current
 * physical resolution and meets [minHighRefreshHz].
 *
 * Returns null if the device does not advertise any matching high-refresh mode.
 */
fun selectBestHighRefreshMode(
    currentWidth: Int,
    currentHeight: Int,
    supportedModes: List<DisplayModeCandidate>,
    minHighRefreshHz: Float = DEFAULT_MIN_HIGH_REFRESH_HZ,
): DisplayModeCandidate? = supportedModes
    .asSequence()
    .filter { mode ->
        mode.physicalWidth == currentWidth &&
            mode.physicalHeight == currentHeight &&
            mode.refreshRateHz.isFinite() &&
            mode.refreshRateHz >= minHighRefreshHz
    }
    .maxByOrNull { it.refreshRateHz }

/**
 * Failure phase reported to [HighRefreshRequester]'s optional `onFailure` hook when a
 * recoverable platform exception is isolated at the high-refresh boundary.
 */
enum class HighRefreshFailurePhase {
    QUERY_MODE,
    APPLY_HIGH_REFRESH,
    RESTORE_DEFAULT,
}

/**
 * Pure Kotlin P11 high-refresh policy controller.
 *
 * Guarantees:
 * - Requests high refresh when the player/lyrics screen becomes visible ([onScreenVisible]).
 * - Restores [RefreshRateRequest.SystemDefault] when the screen hides or disposes ([onScreenHidden]).
 * - Repeated [onScreenVisible] or [onScreenHidden] calls are strictly idempotent once the
 *   corresponding write succeeds (no duplicate window attribute writes).
 * - Recoverable platform exceptions (mode query, apply write, restore write) are strictly isolated
 *   within this boundary and never thrown into the player screen lifecycle:
 *   - Query or apply failure leaves [isHighRefreshActive] as `false` so subsequent visibility
 *     events can retry cleanly.
 *   - Restore failure keeps [isHighRefreshActive] as `true` so subsequent hide/stop/dispose
 *     callbacks preserve the retry opportunity to restore [RefreshRateRequest.SystemDefault].
 */
class HighRefreshRequester(
    private val sink: HighRefreshSink,
    private val targetRequestProvider: () -> RefreshRateRequest = {
        RefreshRateRequest.PreferHighRefresh()
    },
    private val onFailure: (HighRefreshFailurePhase, Throwable) -> Unit = { _, _ -> },
) {
    var isHighRefreshActive: Boolean = false
        private set

    /**
     * Requests high refresh when not already active.
     * Returns `true` if high refresh is active after this call, `false` if skipped or failed.
     */
    fun onScreenVisible(): Boolean {
        if (isHighRefreshActive) return true
        val target = try {
            targetRequestProvider()
        } catch (e: Exception) {
            notifyFailureSafely(HighRefreshFailurePhase.QUERY_MODE, e)
            return false
        }
        if (target is RefreshRateRequest.SystemDefault) {
            return false
        }
        return try {
            sink.apply(target)
            isHighRefreshActive = true
            true
        } catch (e: Exception) {
            notifyFailureSafely(HighRefreshFailurePhase.APPLY_HIGH_REFRESH, e)
            false
        }
    }

    /**
     * Restores [RefreshRateRequest.SystemDefault] when high refresh is currently active.
     * Returns `true` if inactive after this call, `false` if restore failed (keeping
     * [isHighRefreshActive] as `true` so later callbacks can retry).
     */
    fun onScreenHidden(): Boolean {
        if (!isHighRefreshActive) return true
        return try {
            sink.apply(RefreshRateRequest.SystemDefault)
            isHighRefreshActive = false
            true
        } catch (e: Exception) {
            notifyFailureSafely(HighRefreshFailurePhase.RESTORE_DEFAULT, e)
            false
        }
    }

    private fun notifyFailureSafely(
        phase: HighRefreshFailurePhase,
        error: Throwable,
    ) {
        try {
            onFailure(phase, error)
        } catch (_: Exception) {
            // Never allow diagnostic callbacks to break high-refresh failure isolation.
        }
    }
}
