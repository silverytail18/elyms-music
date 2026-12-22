package my.elyms.music.ui.player.motion

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.Display
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Thin Android [HighRefreshSink] applying [RefreshRateRequest] to [Window.attributes]
 * (`preferredDisplayModeId` / `preferredRefreshRate`) within system-allowed display modes.
 */
class AndroidWindowHighRefreshSink(
    private val window: Window,
) : HighRefreshSink {
    override fun apply(request: RefreshRateRequest) {
        val attrs = window.attributes ?: return
        when (request) {
            RefreshRateRequest.SystemDefault -> {
                attrs.preferredDisplayModeId = 0
                attrs.preferredRefreshRate = 0f
            }

            is RefreshRateRequest.PreferHighRefresh -> {
                attrs.preferredDisplayModeId = request.preferredModeId ?: 0
                attrs.preferredRefreshRate = request.preferredRefreshRateHz
            }
        }
        window.attributes = attrs
    }
}

/**
 * Queries the window's active display for supported modes and resolves the highest matching
 * refresh mode via [selectBestHighRefreshMode]. Returns [RefreshRateRequest.SystemDefault]
 * if the display does not advertise a high-refresh mode.
 */
fun resolveWindowHighRefreshRequest(
    window: Window,
    minHighRefreshHz: Float = DEFAULT_MIN_HIGH_REFRESH_HZ,
): RefreshRateRequest {
    val display = resolveWindowDisplay(window) ?: return RefreshRateRequest.SystemDefault
    val activeMode = display.mode ?: return RefreshRateRequest.SystemDefault
    val candidates = display.supportedModes.orEmpty().map { mode ->
        DisplayModeCandidate(
            modeId = mode.modeId,
            physicalWidth = mode.physicalWidth,
            physicalHeight = mode.physicalHeight,
            refreshRateHz = mode.refreshRate,
        )
    }
    val best = selectBestHighRefreshMode(
        currentWidth = activeMode.physicalWidth,
        currentHeight = activeMode.physicalHeight,
        supportedModes = candidates,
        minHighRefreshHz = minHighRefreshHz,
    ) ?: return RefreshRateRequest.SystemDefault

    return RefreshRateRequest.PreferHighRefresh(
        preferredModeId = best.modeId,
        preferredRefreshRateHz = best.refreshRateHz,
    )
}

/**
 * Compose side-effect implementing P11 high-refresh policy on the player/lyrics screen.
 *
 * Visibility contract:
 * - Uses both [Lifecycle] (`ON_RESUME` / `ON_PAUSE`) and Compose [DisposableEffect] so high
 *   refresh is active strictly while the screen is both composed and resumed, and is immediately
 *   restored to system default when leaving the screen or backgrounding the activity.
 * - Gracefully no-ops in Compose previews or non-Activity contexts where no [Window] exists.
 */
@Composable
fun PlayerHighRefreshEffect(
    enabled: Boolean = true,
) {
    if (!enabled) return

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val window = remember(context) { findHostActivity(context)?.window } ?: return
    val requester = remember(window) {
        HighRefreshRequester(
            sink = AndroidWindowHighRefreshSink(window),
            targetRequestProvider = { resolveWindowHighRefreshRequest(window) },
        )
    }

    DisposableEffect(lifecycleOwner, requester) {
        val lifecycle = lifecycleOwner.lifecycle
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            requester.onScreenVisible()
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> requester.onScreenVisible()
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP,
                Lifecycle.Event.ON_DESTROY,
                -> requester.onScreenHidden()

                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            requester.onScreenHidden()
        }
    }
}

private fun resolveWindowDisplay(window: Window): Display? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        window.context.display
    } else {
        @Suppress("DEPRECATION")
        window.windowManager.defaultDisplay
    }

private fun findHostActivity(context: Context): Activity? {
    var current: Context? = context
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}
