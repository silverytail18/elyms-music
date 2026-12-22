package my.elyms.music.ui.lyrics

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.pow

/**
 * Semantic color tokens dedicated to the lyrics presentation layer, aligned with SYNTHESIS §5 & §6.
 *
 * Hard readability invariants:
 * - [onSurfaceMuted] is ALWAYS a solid opaque color (`alpha == 1f`) meeting >= 4.5:1 WCAG contrast
 *   against [lyricBackground], never simulated via low alpha.
 * - [accentLyric] is the dedicated blue-violet semantic highlight color for word-by-word and
 *   active-line lyrics sweep (meeting >= 4.5:1 against [lyricBackground]).
 * - Second-batch theme providers can inject custom palettes via [LocalLyricsColorTokens] without
 *   refactoring lyrics composables.
 */
@Immutable
data class LyricsColorTokens(
    val lyricBackground: Color,
    val lyricScrim: Color,
    val onSurface: Color,
    val onSurfaceMuted: Color,
    val accentLyric: Color,
    val onAccentLyric: Color,
) {
    init {
        require(onSurfaceMuted.alpha >= 1f) {
            "onSurfaceMuted must be solid opaque (alpha == 1f), never low-alpha tint"
        }
    }
}

/**
 * Default light/dark semantic lyrics tokens calibrated to SYNTHESIS §5 & §6 contrast anchors.
 */
object DefaultLyricsColorTokens {
    const val LIGHT_LYRIC_BACKGROUND_ARGB: Long = 0xFFF2F5FCL
    const val LIGHT_LYRIC_SCRIM_ARGB: Long = 0xCCF2F5FCL
    const val LIGHT_ON_SURFACE_ARGB: Long = 0xFF172341L
    const val LIGHT_ON_SURFACE_MUTED_ARGB: Long = 0xFF4A556EL
    const val LIGHT_ACCENT_LYRIC_ARGB: Long = 0xFF5350A4L
    const val LIGHT_ON_ACCENT_LYRIC_ARGB: Long = 0xFFFFFFFFL

    const val DARK_LYRIC_BACKGROUND_ARGB: Long = 0xFF10182BL
    const val DARK_LYRIC_SCRIM_ARGB: Long = 0xCC10182BL
    const val DARK_ON_SURFACE_ARGB: Long = 0xFFEEF3FFL
    const val DARK_ON_SURFACE_MUTED_ARGB: Long = 0xFFB1BDD7L
    const val DARK_ACCENT_LYRIC_ARGB: Long = 0xFFC4BCFFL
    const val DARK_ON_ACCENT_LYRIC_ARGB: Long = 0xFF10182BL

    val Light = LyricsColorTokens(
        lyricBackground = Color(LIGHT_LYRIC_BACKGROUND_ARGB),
        lyricScrim = Color(LIGHT_LYRIC_SCRIM_ARGB),
        onSurface = Color(LIGHT_ON_SURFACE_ARGB),
        onSurfaceMuted = Color(LIGHT_ON_SURFACE_MUTED_ARGB),
        accentLyric = Color(LIGHT_ACCENT_LYRIC_ARGB),
        onAccentLyric = Color(LIGHT_ON_ACCENT_LYRIC_ARGB),
    )

    val Dark = LyricsColorTokens(
        lyricBackground = Color(DARK_LYRIC_BACKGROUND_ARGB),
        lyricScrim = Color(DARK_LYRIC_SCRIM_ARGB),
        onSurface = Color(DARK_ON_SURFACE_ARGB),
        onSurfaceMuted = Color(DARK_ON_SURFACE_MUTED_ARGB),
        accentLyric = Color(DARK_ACCENT_LYRIC_ARGB),
        onAccentLyric = Color(DARK_ON_ACCENT_LYRIC_ARGB),
    )

    fun forDarkTheme(isDark: Boolean): LyricsColorTokens = if (isDark) Dark else Light
}

/**
 * Optional override hook for future theme packs (SYNTHESIS §6). When `null`, [resolveLyricsColorTokens]
 * derives light or dark defaults from the active [MaterialTheme.colorScheme] background luminance.
 */
val LocalLyricsColorTokens = staticCompositionLocalOf<LyricsColorTokens?> { null }

@Composable
fun resolveLyricsColorTokens(): LyricsColorTokens {
    LocalLyricsColorTokens.current?.let { return it }
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return DefaultLyricsColorTokens.forDarkTheme(isDark)
}

/**
 * Computes WCAG 2.1 sRGB relative luminance for an opaque ARGB color integer.
 * Exposed for pure JVM contrast verification tests.
 */
fun srgbRelativeLuminance(argb: Long): Double {
    val r = ((argb shr 16) and 0xFFL).toDouble() / 255.0
    val g = ((argb shr 8) and 0xFFL).toDouble() / 255.0
    val b = (argb and 0xFFL).toDouble() / 255.0
    return 0.2126 * linearizeChannel(r) +
        0.7152 * linearizeChannel(g) +
        0.0722 * linearizeChannel(b)
}

/**
 * Computes WCAG 2.1 contrast ratio in `[1.0, 21.0]` between two opaque ARGB colors.
 */
fun wcagContrastRatio(foregroundArgb: Long, backgroundArgb: Long): Double {
    val l1 = srgbRelativeLuminance(foregroundArgb)
    val l2 = srgbRelativeLuminance(backgroundArgb)
    val lighter = maxOf(l1, l2)
    val darker = minOf(l1, l2)
    return (lighter + 0.05) / (darker + 0.05)
}

private fun linearizeChannel(channel: Double): Double =
    if (channel <= 0.04045) {
        channel / 12.92
    } else {
        ((channel + 0.055) / 1.055).pow(2.4)
    }
