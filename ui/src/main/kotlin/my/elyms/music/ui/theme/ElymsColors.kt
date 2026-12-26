package my.elyms.music.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class ElymsColors(
    val canvas: Color = Color(0xFFF4F1EA),
    val surfaceElevated: Color = Color(0xFFFCFBF8),
    val surfaceGlass: Color = Color(0xDBFCFBF8),
    val surfaceSheet: Color = Color(0xF0FCFBF8),
    val surfaceRecessed: Color = Color(0xFFEAE5DB),
    val surfacePressed: Color = Color(0x0C191612),
    val hairline: Color = Color(0x14191612),
    val hairlineBar: Color = Color(0x11191612),
    val hairlineStrong: Color = Color(0x24191612),
    val hairlineRim: Color = Color(0x0D191612),
    val scrim: Color = Color(0x42191612),
    val pushScrim: Color = Color(0xFF191612).copy(alpha = 0.12f),
    val inkPrimary: Color = Color(0xFF191715),
    val inkSecondary: Color = Color(0xFF625C55),
    val inkTertiary: Color = Color(0xFF928B83),
    val inkInverse: Color = Color(0xFFFAF8F4),
    val accentInk: Color = Color(0xFF1C1A18),
    val accentEmber: Color = Color(0xFFB25238),
    val accentEmberSoft: Color = accentEmber.copy(alpha = 0.105f),
    val accentSage: Color = Color(0xFF2E5B57),
    val accentSageSoft: Color = accentSage.copy(alpha = 0.105f),
    val accentDanger: Color = Color(0xFFA63A32),
    val shimmer: Color = Color(0xFFF7F4EE),
) {
    val dangerOutline = accentDanger.copy(alpha = 0.28f)
    val dangerPressed = accentDanger.copy(alpha = 0.13f)
}

enum class FilmAura(
    val auraLight: Color,
    val auraWarm: Color,
    val auraDeep: Color,
    val auraDark: Color,
    val auraAccent: Color,
) {
    TokyoMidnight(
        Color(0xFFF4E6D2), Color(0xFFE59654), Color(0xFF1F6E6A), Color(0xFF0A1114), Color(0xFF246864),
    ),
    ParisianDawn(
        Color(0xFFFBF2EC), Color(0xFFD6A4A8), Color(0xFF5E758E), Color(0xFF171C24), Color(0xFF6B5B7B),
    ),
    RomanAfternoon(
        Color(0xFFFAF1E1), Color(0xFFD97B54), Color(0xFF5E6B47), Color(0xFF1C1612), Color(0xFFA85636),
    ),
    NordicWinter(
        Color(0xFFEFF4F6), Color(0xFF9CB8C6), Color(0xFF335B5E), Color(0xFF0D171C), Color(0xFF335B5E),
    ),
    CaliforniaHaze(
        Color(0xFFFCE3C4), Color(0xFFE08266), Color(0xFF6A587B), Color(0xFF1B1722), Color(0xFF7B577E),
    ),
    SeoulAfterglow(
        Color(0xFFF2EDF6), Color(0xFFD47B9E), Color(0xFF3A589C), Color(0xFF0C1020), Color(0xFF47609B),
    );

    companion object {
        // 顺序即规格编号。floorMod 同时覆盖负哈希及 Int.MIN_VALUE。
        fun forSong(songId: String) = entries[Math.floorMod(songId.hashCode(), entries.size)]
    }
}

/** 坐标和尺寸均为相对画布宽高的比例。 */
data class AuraLayer(val x: Float, val y: Float, val width: Float, val height: Float, val alpha: Float)

object FolioAura {
    val light = AuraLayer(0.50f, 0.04f, 1.08f, 0.46f, 0.72f)
    val warm = AuraLayer(0.20f, 0.24f, 0.72f, 0.42f, 0.19f)
    val deep = AuraLayer(0.84f, 0.34f, 0.68f, 0.40f, 0.13f)
    const val FadeEnd = 0.54f
    val skylightHeight = 200.dp
    const val SkylightAlpha = 0.50f
    const val MiniBarAlpha = 0.26f
    const val CrossfadeMs = 600
}
