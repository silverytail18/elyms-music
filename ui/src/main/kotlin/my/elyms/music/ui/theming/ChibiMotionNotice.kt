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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import my.elyms.music.domain.ThemeId

/** 系统侧 Q 版动态限制实时快照（只读，绝不回写用户偏好）。 */
@Immutable
data class ChibiSystemRestrictions(
    val isPowerSaveMode: Boolean = false,
    val isReducedMotion: Boolean = false,
)

/**
 * 规格 §4.3 就近从严三合一守卫（纯函数）：
 * `allowChibiMotion = (theme == ASTRAL) && config.chibiMotion && !isPowerSaveMode && !isReducedMotion`
 */
fun computeAllowChibiMotion(
    themeId: ThemeId,
    chibiMotionConfig: Boolean,
    isPowerSaveMode: Boolean,
    isReducedMotion: Boolean,
): Boolean = themeId == ThemeId.ASTRAL && chibiMotionConfig && !isPowerSaveMode && !isReducedMotion

/** 与真实守卫状态完全一致的配置页从严提示文案（纯函数，供 UI 与测试共用）。 */
fun formatChibiMotionNotice(restrictions: ChibiSystemRestrictions): String = when {
    restrictions.isPowerSaveMode && restrictions.isReducedMotion ->
        "系统省电与减少动态均已开启，Q 版动态暂停"
    restrictions.isPowerSaveMode ->
        "系统省电已开启，Q 版动态暂停"
    restrictions.isReducedMotion ->
        "系统已减少动态，Q 版动态暂停"
    else ->
        "系统开启省电或减少动态时，Q 版动态将暂停"
}

/** 实时监听系统省电模式与动画缩放（ANIMATOR_DURATION_SCALE），为配置页提示条与 Q 版动效守卫提供唯一真相源。 */
@Composable
internal fun rememberChibiSystemRestrictions(): ChibiSystemRestrictions {
    val context = LocalContext.current
    var state by remember(context) { mutableStateOf(ChibiSystemRestrictions()) }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val power = context.getSystemService(PowerManager::class.java)
        fun refresh() {
            val reduced = runCatching {
                Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
            }.getOrDefault(false)
            val powerSave = power?.isPowerSaveMode == true
            state = ChibiSystemRestrictions(
                isPowerSaveMode = powerSave,
                isReducedMotion = reduced,
            )
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = refresh()
        }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        refresh()
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
            runCatching { resolver.unregisterContentObserver(observer) }
        }
    }
    return state
}

/** 仅反映系统限制，绝不把临时限制回写到用户偏好。 */
@Composable
internal fun chibiMotionNotice(): String =
    formatChibiMotionNotice(rememberChibiSystemRestrictions())
