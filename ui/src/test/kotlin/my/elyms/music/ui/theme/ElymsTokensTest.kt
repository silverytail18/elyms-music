package my.elyms.music.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test

class ElymsTokensTest {
    @Test
    fun folioColorsAndMaterialBridgeUseThePaperAndInkPalette() {
        val colors = ElymsColors()
        assertEquals(Color(0xFFF4F1EA), colors.canvas)
        assertEquals(Color(0xFF191715), colors.inkPrimary)
        assertEquals(Color(0xFF625C55), colors.inkSecondary)
        assertEquals(Color(0xFF928B83), colors.inkTertiary)
        assertEquals(Color(0xFFFAF8F4), colors.inkInverse)
        assertEquals(Color(0xFFFCFBF8), colors.surfaceElevated)
        assertEquals(Color(0xDBFCFBF8), colors.surfaceGlass)
        assertEquals(Color(0xF0FCFBF8), colors.surfaceSheet)
        assertEquals(Color(0xFFEAE5DB), colors.surfaceRecessed)
        assertEquals(Color(0x0C191612), colors.surfacePressed)
        assertEquals(Color(0x14191612), colors.hairline)
        assertEquals(Color(0x11191612), colors.hairlineBar)
        assertEquals(Color(0x24191612), colors.hairlineStrong)
        assertEquals(Color(0x0D191612), colors.hairlineRim)
        assertEquals(Color(0x42191612), colors.scrim)
        assertEquals(colors.canvas, folioScheme.background)
        assertEquals(colors.inkPrimary, folioScheme.onSurface)
        assertEquals(Color(0xFF1C1A18), folioScheme.primary)
        assertEquals(Color(0xFFB25238), folioScheme.secondary)
        assertEquals(Color(0xFF2E5B57), folioScheme.tertiary)
        assertEquals(Color(0xFFA63A32), folioScheme.error)
    }

    @Test
    fun auraOrderIsStableEvenForNegativeAndMinimumHashes() {
        val expected = listOf(
            FilmAura.TokyoMidnight, FilmAura.ParisianDawn, FilmAura.RomanAfternoon,
            FilmAura.NordicWinter, FilmAura.CaliforniaHaze, FilmAura.SeoulAfterglow,
        )
        assertEquals(expected, (0..5).map { FilmAura.forSong(it.toString()) })
        assertEquals(expected, (6..11).map { FilmAura.forSong((48 + it).toChar().toString()) })
        assertEquals(Int.MIN_VALUE, "polygenelubricants".hashCode())
        assertEquals(FilmAura.CaliforniaHaze, FilmAura.forSong("polygenelubricants"))
        assertEquals(FilmAura.TokyoMidnight, FilmAura.forSong("song-42"))
        assertEquals(Color(0xFF47609B), FilmAura.forSong("5").auraAccent)
        assertEquals(Color(0xFF1F6E6A), FilmAura.forSong("0").auraDeep)
    }

    @Test
    fun motionMatchesEachControlPointSetAndDuration() {
        val curves = listOf(
            ElymsMotion.emphasizedDecel to CubicBezierEasing(0.22f, 1f, 0.36f, 1f),
            ElymsMotion.standardFluid to CubicBezierEasing(0.32f, 0.72f, 0f, 1f),
            ElymsMotion.exitCrisp to CubicBezierEasing(0.4f, 0f, 1f, 1f),
        )
        for ((actual, expected) in curves) {
            for (step in 0..100) {
                val t = step / 100f
                assertEquals(expected.transform(t), actual.transform(t), 0f)
            }
        }
        assertEquals(listOf(140, 240, 340, 440), listOf(ElymsMotion.T1, ElymsMotion.T2, ElymsMotion.T3, ElymsMotion.T4))
    }

    @Test
    fun typographyAndLayoutKeepRefinedMetrics() {
        val type = ElymsTypography()
        assertEquals(FontFamily.Serif, type.displayPage.fontFamily)
        assertEquals(0.02.em, type.displayPage.letterSpacing)
        assertEquals(0.015.em, type.displayHero.letterSpacing)
        assertEquals(0.01.em, type.subTopTitle.letterSpacing)
        assertEquals(FontFamily.SansSerif, type.rowTitle.fontFamily)
        assertEquals(14.5.sp, type.rowTitle.fontSize)
        assertEquals(21.sp, type.bodySmall.lineHeight)
        assertEquals("tnum, lnum", type.microTime.fontFeatureSettings)
        assertEquals("tnum, lnum", type.metaCaption.fontFeatureSettings)
        assertEquals(0.5.dp, ElymsSpacing.hairline)
        assertEquals(72.dp, ElymsSpacing.dividerStart)
        assertEquals(20.dp, ElymsInsets.safeBottom)
        assertEquals(112.dp, ElymsInsets.dockHeight)
        assertEquals(164.dp, ElymsInsets.maskHeight)
        assertEquals(48.dp, ElymsInsets.secondaryBottom)
        assertEquals(34.dp, ElymsInsets.lyricsBottom)
        assertEquals(40.dp, ElymsInsets.queueBottom)
        val elevation = ElymsElevation(ElymsColors())
        assertEquals(3, elevation.level1.shadows.size)
        assertEquals(22.dp, elevation.level2.blur)
        assertEquals((-6).dp, elevation.level3(Color.Black).shadows.first().spread)
        assertEquals(2, elevation.level4.shadows.size)
    }
}
