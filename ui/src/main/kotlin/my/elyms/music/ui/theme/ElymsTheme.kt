package my.elyms.music.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import my.elyms.music.domain.ThemeConfig

object ElymsMotion {
    val emphasizedDecel = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    val standardFluid = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)
    val exitCrisp = CubicBezierEasing(0.4f, 0f, 1f, 1f)
    const val T1 = 140
    const val T2 = 240
    const val T3 = 340
    const val T4 = 440
}

private val folio = ElymsColors()
private val type = ElymsTypography()
val LocalElymsColors = staticCompositionLocalOf { folio }
val LocalElymsTypography = staticCompositionLocalOf { type }
val LocalElymsMotion = staticCompositionLocalOf { ElymsMotion }
val LocalThemeConfig = compositionLocalOf { ThemeConfig() }
/** 溯星澜激活时提供完整变体令牌表；柔光留声册激活时恒为 `null`（§9 切换纪律）。 */
val LocalAstralPalette = staticCompositionLocalOf<AstralPalette?> { null }

internal val folioScheme = with(folio) {
    lightColorScheme(
        primary = accentInk, onPrimary = inkInverse,
        primaryContainer = surfaceRecessed, onPrimaryContainer = inkPrimary,
        inversePrimary = inkInverse,
        secondary = accentEmber, onSecondary = inkInverse,
        secondaryContainer = accentEmberSoft, onSecondaryContainer = accentEmber,
        tertiary = accentSage, onTertiary = inkInverse,
        tertiaryContainer = accentSageSoft, onTertiaryContainer = accentSage,
        background = canvas, onBackground = inkPrimary,
        surface = canvas, onSurface = inkPrimary,
        surfaceVariant = surfaceRecessed, onSurfaceVariant = inkSecondary,
        surfaceTint = accentInk,
        inverseSurface = accentInk, inverseOnSurface = inkInverse,
        error = accentDanger, onError = inkInverse,
        errorContainer = dangerPressed, onErrorContainer = accentDanger,
        outline = inkTertiary, outlineVariant = hairline,
        scrim = scrim,
        surfaceBright = surfaceElevated, surfaceDim = surfaceRecessed,
        surfaceContainerLowest = canvas, surfaceContainerLow = surfaceElevated,
        surfaceContainer = surfaceElevated, surfaceContainerHigh = surfaceElevated,
        surfaceContainerHighest = surfaceRecessed,
    )
}

private val materialType = with(type) {
    Typography(
        displayLarge = displayPage, displayMedium = displayHero, displaySmall = playerTitle,
        headlineLarge = displayPage, headlineMedium = displayHero, headlineSmall = playerTitle,
        titleLarge = subTopTitle, titleMedium = sectionTitle, titleSmall = rowTitle,
        bodyLarge = rowTitle, bodyMedium = bodySmall, bodySmall = bodySmall,
        labelLarge = rowTitle, labelMedium = metaCaption, labelSmall = microTime,
    )
}

private val materialShapes = with(ElymsRadius) {
    Shapes(
        extraSmall = RoundedCornerShape(micro),
        small = RoundedCornerShape(thumb),
        medium = RoundedCornerShape(card),
        large = RoundedCornerShape(hero),
        extraLarge = RoundedCornerShape(sheet),
    )
}

// §9 切换纪律：通过 CompositionLocalProvider 整表替换令牌并挂载/卸载主题槽，不做跨主题渐变过渡。
@Composable
fun ElymsTheme(config: ThemeConfig = ThemeConfig(), content: @Composable () -> Unit) {
    val astral = resolveAstralPalette(config)
    val colors = astral?.toElymsColors() ?: folio
    val scheme = astral?.toMaterialColorScheme() ?: folioScheme
    CompositionLocalProvider(
        LocalThemeConfig provides config,
        LocalElymsColors provides colors,
        LocalAstralPalette provides astral,
        LocalElymsTypography provides type,
        LocalElymsMotion provides ElymsMotion,
    ) {
        MaterialTheme(colorScheme = scheme, typography = materialType, shapes = materialShapes, content = content)
    }
}
