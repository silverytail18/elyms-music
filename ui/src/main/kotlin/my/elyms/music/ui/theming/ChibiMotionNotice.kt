package my.elyms.music.ui.theming

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/** 仅反映系统限制，绝不把临时限制回写到用户偏好。 */
@Composable
internal fun chibiMotionNotice(): String {
    val context = LocalContext.current
    var message by remember(context) { mutableStateOf("") }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val power = context.getSystemService(PowerManager::class.java)
        fun refresh() {
            val reduced = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
            message = when {
                power?.isPowerSaveMode == true -> "系统省电已开启，Q 版动态暂停"
                reduced -> "系统已减少动态，Q 版动态暂停"
                else -> "系统开启省电或减少动态时，Q 版动态将暂停"
            }
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = refresh()
        }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        refresh()
        onDispose {
            context.unregisterReceiver(receiver)
            resolver.unregisterContentObserver(observer)
        }
    }
    return message
}
