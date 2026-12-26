package my.elyms.music.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

private fun title(size: Int, height: Int, spacing: Double = 0.01) = TextStyle(
    fontFamily = FontFamily.Serif,
    fontWeight = FontWeight.SemiBold,
    fontSize = size.sp,
    lineHeight = height.sp,
    letterSpacing = spacing.em,
)

private fun sans(size: Double, height: Int, weight: FontWeight, spacing: Double = 0.0) = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = height.sp,
    letterSpacing = spacing.em,
    fontFeatureSettings = "tnum, lnum",
)

@Immutable
class ElymsTypography {
    val displayPage = title(28, 36, 0.02)
    val displayHero = title(24, 32, 0.015)
    val playerTitle = title(24, 32)
    val lyricActive = title(22, 34)
    // 保持同一基字号，交给歌词层在 GPU 上缩放，避免重排。
    val lyricInactive = lyricActive.copy(fontWeight = FontWeight.Medium)
    val lyricInactiveScale = 0.82f
    val lyricNearAlpha = 0.40f
    val lyricFarAlpha = 0.24f
    val subTopTitle = title(18, 24)
    val sectionTitle = title(17, 24)
    val rowTitle = sans(14.5, 21, FontWeight.Medium)
    val currentRowTitle = rowTitle.copy(fontWeight = FontWeight.SemiBold)
    val bodySmall = sans(12.5, 21, FontWeight.Normal)
    val metaCaption = sans(12.0, 18, FontWeight.Normal, 0.01)
    val playerCaption = metaCaption.copy(fontSize = 13.5.sp, lineHeight = 20.sp)
    val microTime = sans(11.0, 16, FontWeight.Medium, 0.02)
    val eyebrow = sans(11.0, 16, FontWeight.SemiBold, 0.10)
    val englishEyebrow = eyebrow.copy(letterSpacing = 0.14.em)
    val qualityBadge = eyebrow.copy(fontSize = 9.5.sp)
}
