package my.elyms.music.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

object ElymsRadius {
    val micro = 4.dp
    val thumb = 10.dp
    val miniCover = 11.dp
    val card = 16.dp
    val miniBar = 19.dp
    val hero = 22.dp
    val sheet = 26.dp
    val pill = 999.dp
}

object ElymsSpacing {
    val baseline = 4.dp
    val page = 20.dp
    val playerPage = 28.dp
    val lyricsPage = 24.dp
    val headerTop = 16.dp
    val headerBottom = 20.dp
    val afterHero = 28.dp
    val railBottom = 12.dp
    val sectionTop = 20.dp
    val afterRail = railBottom + sectionTop
    val sectionContent = 12.dp
    val controlGap = 12.dp
    val controlToResults = 20.dp
    val historyToSelector = 20.dp
    val selectorToList = 12.dp
    val groupGap = 24.dp
    val groupLabelGap = 8.dp
    val cardVertical = 16.dp
    val cardHorizontal = 18.dp
    val dividerGap = 16.dp
    val componentVertical = 10.dp
    val descriptionGap = 6.dp
    val paragraphGap = 8.dp

    val rowCover = 44.dp
    val rowVertical = 12.dp
    val rowHorizontal = 16.dp
    val rowImageGap = 12.dp
    val rowTextGap = 3.dp
    val queueCover = 40.dp
    val queueVertical = 10.dp
    val queueHorizontal = 12.dp
    val miniCover = 42.dp
    val playerCover = 264.dp
    val coverToTitle = 16.dp
    val titleToProgress = 24.dp
    val progressToControls = 16.dp
    val controlsToMode = 12.dp
    val modeToEntry = 18.dp
    val durationMin = 38.dp
    val historyTimeMin = 72.dp
    val playerTimeMin = 36.dp
    val lyricsTimeMin = 40.dp
    val hairline = 0.5.dp
    val dividerStart = rowHorizontal + rowCover + rowImageGap
    val dividerEnd = rowHorizontal
    val barInset = page
}

object ElymsInsets {
    val safeBottom = 20.dp
    val gestureHeight = 4.dp
    val gestureGap = 8.dp
    val miniBar = 60.dp
    val dockGap = 8.dp
    val navigation = 44.dp
    val dockHeight = miniBar + dockGap + navigation
    val dockTop = dockHeight + safeBottom
    val maskHeight = dockTop + 32.dp
    val maskStops = listOf(0f to 0f, 0.22f to 0.18f, 0.50f to 0.62f, 0.78f to 0.92f, 1f to 1f)
    val primaryBottom = maskHeight
    val secondaryBottom = safeBottom + 28.dp
    val secondaryFog = 44.dp
    val playerBottom = safeBottom + 16.dp
    val lyricsBottom = safeBottom + 14.dp
    val queueBottom = safeBottom + 20.dp
    val queueFog = 32.dp
}

object ElymsIcons {
    const val Viewport = 24f
    val stroke = 1.65.dp
    val cap = StrokeCap.Round
    val join = StrokeJoin.Round
    val inline = 16.dp
    val control = 18.dp
    val transport = 20.dp
    val playOffset = 1.dp
    const val TransportFillAlpha = 0.16f
}

data class ShadowLayer(
    val y: Dp,
    val blur: Dp,
    val alpha: Float,
    val spread: Dp = 0.dp,
    val color: Color = Color(0xFF191612),
    val x: Dp = 0.dp,
)

data class ElevationLevel(
    val surface: Color,
    val shadows: List<ShadowLayer> = emptyList(),
    val blur: Dp = 0.dp,
    val highlight: Color = Color.Transparent,
    val rim: Color = Color.Transparent,
    val edgeWidth: Dp = ElymsSpacing.hairline,
)

class ElymsElevation(colors: ElymsColors) {
    private val topEdge = Color.White.copy(alpha = 0.90f)
    val level0 = ElevationLevel(colors.canvas)
    val level1 = ElevationLevel(
        colors.surfaceElevated,
        listOf(ShadowLayer(1.dp, 2.dp, 0.04f), ShadowLayer(4.dp, 10.dp, 0.03f), ShadowLayer(12.dp, 26.dp, 0.045f)),
        highlight = topEdge,
    )
    val level2 = ElevationLevel(
        colors.surfaceGlass,
        listOf(ShadowLayer(1.dp, 3.dp, 0.05f), ShadowLayer(8.dp, 20.dp, 0.075f), ShadowLayer(18.dp, 38.dp, 0.085f)),
        blur = 22.dp, highlight = topEdge, rim = colors.hairlineRim,
    )

    fun level3(auraDeep: Color, paused: Boolean = false) = ElevationLevel(
        Color.Transparent,
        if (paused) {
            listOf(ShadowLayer(12.dp, 26.dp, 0.14f, (-4).dp, auraDeep))
        } else {
            listOf(
                ShadowLayer(22.dp, 46.dp, 0.22f, (-6).dp, auraDeep),
                ShadowLayer(8.dp, 18.dp, 0.10f, (-4).dp),
                ShadowLayer(2.dp, 6.dp, 0.06f),
            )
        },
    )

    val level4 = ElevationLevel(
        colors.surfaceSheet,
        listOf(ShadowLayer((-2).dp, 8.dp, 0.04f), ShadowLayer((-12).dp, 36.dp, 0.11f)),
        blur = 26.dp, highlight = topEdge,
    )

    companion object {
        /**
         * 溯星澜卡片表面采用 `14dp` 模糊与 `0.5dp` 顶光，双岛 `22dp` 模糊 + `HairlineRim`，抽屉 `26dp` 模糊。
         * Folio（`astral == null`）逐值返回原 [ElymsElevation] 级别。
         */
        fun level1For(colors: ElymsColors, astral: AstralPalette?): ElevationLevel {
            if (astral == null) return ElymsElevation(colors).level1
            val s = astral.shadowBase
            val shadows = if (astral.isDark) {
                listOf(
                    ShadowLayer(1.dp, 2.dp, 0.34f, color = s),
                    ShadowLayer(6.dp, 16.dp, 0.24f, color = s),
                    ShadowLayer(14.dp, 28.dp, 0.20f, color = s),
                )
            } else {
                listOf(
                    ShadowLayer(1.dp, 2.dp, 0.04f, color = s),
                    ShadowLayer(6.dp, 16.dp, 0.05f, color = s),
                    ShadowLayer(12.dp, 26.dp, 0.05f, color = s),
                )
            }
            return ElevationLevel(
                surface = colors.surfaceElevated,
                shadows = shadows,
                blur = 14.dp,
                highlight = astral.topEdgeHighlight,
                rim = colors.hairlineRim,
            )
        }

        fun level2For(colors: ElymsColors, astral: AstralPalette?): ElevationLevel {
            if (astral == null) return ElymsElevation(colors).level2
            val s = astral.shadowBase
            val shadows = if (astral.isDark) {
                listOf(
                    ShadowLayer(2.dp, 6.dp, 0.42f, color = s),
                    ShadowLayer(10.dp, 24.dp, 0.38f, color = s),
                    ShadowLayer(20.dp, 42.dp, 0.36f, color = s),
                )
            } else {
                listOf(
                    ShadowLayer(2.dp, 5.dp, 0.06f, color = s),
                    ShadowLayer(10.dp, 24.dp, 0.09f, color = s),
                    ShadowLayer(18.dp, 36.dp, 0.08f, color = s),
                )
            }
            return ElevationLevel(
                surface = colors.surfaceGlass,
                shadows = shadows,
                blur = 22.dp,
                highlight = astral.topEdgeHighlight,
                rim = colors.hairlineRim,
            )
        }

        fun level4For(colors: ElymsColors, astral: AstralPalette?): ElevationLevel {
            if (astral == null) return ElymsElevation(colors).level4.copy(rim = colors.hairlineRim)
            val s = astral.shadowBase
            val shadows = if (astral.isDark) {
                listOf(
                    ShadowLayer((-2).dp, 10.dp, 0.32f, color = s),
                    ShadowLayer((-14).dp, 40.dp, 0.52f, color = s),
                )
            } else {
                listOf(
                    ShadowLayer((-2).dp, 8.dp, 0.05f, color = s),
                    ShadowLayer((-12).dp, 34.dp, 0.12f, color = s),
                )
            }
            return ElevationLevel(
                surface = colors.surfaceSheet,
                shadows = shadows,
                blur = 26.dp,
                highlight = astral.topEdgeHighlight,
                rim = colors.hairlineRim,
            )
        }
    }
}
