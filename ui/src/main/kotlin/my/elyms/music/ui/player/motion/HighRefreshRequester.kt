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
 * Pure Kotlin P11 high-refresh policy controller.
 *
 * Guarantees:
 * - Requests high refresh when the player/lyrics screen becomes visible ([onScreenVisible]).
 * - Restores [RefreshRateRequest.SystemDefault] when the screen hides or disposes ([onScreenHidden]).
 * - Repeated [onScreenVisible] or [onScreenHidden] calls are strictly idempotent (no duplicate
 *   window attribute writes).
 */
class HighRefreshRequester(
    private val sink: HighRefreshSink,
    private val targetRequestProvider: () -> RefreshRateRequest = {
        RefreshRateRequest.PreferHighRefresh()
    },
) {
    var isHighRefreshActive: Boolean = false
        private set

    fun onScreenVisible() {
        if (isHighRefreshActive) return
        val target = targetRequestProvider()
        if (target is RefreshRateRequest.SystemDefault) {
            return
        }
        isHighRefreshActive = true
        sink.apply(target)
    }

    fun onScreenHidden() {
        if (!isHighRefreshActive) return
        isHighRefreshActive = false
        sink.apply(RefreshRateRequest.SystemDefault)
    }
}
