package my.elyms.music.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import my.elyms.music.domain.AstralVariant
import my.elyms.music.domain.ThemeConfig
import my.elyms.music.domain.ThemeId

/**
 * 规格 §2.3 专职渐变定义：全主题仅允许两条命名渐变（`HairGrad` 与 `Ribbon`）。
 * v3 已停用 `RiverGrad`，严禁新增或复活任何无名/光河渐变。
 */
@Immutable
data class AstralGradientSpec(
    val name: String,
    val angleDegrees: Float,
    val stops: List<Pair<Float, Color>>,
) {
    val colors: List<Color> get() = stops.map { it.second }

    /** 按 CSS `linear-gradient(angleDeg, ...)` 几何语义构造渐变画刷（0°向上，90°向右，115°右下斜角）。 */
    fun toBrush(size: Size): Brush {
        if (size.width <= 0f || size.height <= 0f) {
            return Brush.horizontalGradient(colorStops = stops.toTypedArray())
        }
        val rad = ((angleDegrees - 90f) * PI / 180.0)
        val dx = cos(rad).toFloat()
        val dy = sin(rad).toFloat()
        val halfLen = (kotlin.math.abs(dx) * size.width + kotlin.math.abs(dy) * size.height) * 0.5f
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        return Brush.linearGradient(
            colorStops = stops.toTypedArray(),
            start = Offset(cx - dx * halfLen, cy - dy * halfLen),
            end = Offset(cx + dx * halfLen, cy + dy * halfLen),
        )
    }

    /** 水平快捷画刷（适用于 `Ribbon` 90° 横向进度条/歌词微流）。 */
    fun toHorizontalBrush(startX: Float = 0f, endX: Float = Float.POSITIVE_INFINITY): Brush =
        Brush.horizontalGradient(
            colorStops = stops.toTypedArray(),
            startX = startX,
            endX = endX,
        )
}

/** 银霜晨 / 星澜夜三层远山剪影色（§2.2 SceneRidges）。 */
@Immutable
data class AstralSceneRidges(
    val far: Color,
    val mid: Color,
    val near: Color,
)

/**
 * 「空想故知 · 溯星澜」完整令牌表（规格 §2.1 星澜夜 / §2.2 银霜晨 / §2.3 专职渐变）。
 */
@Immutable
data class AstralPalette(
    val variant: AstralVariant,
    val isDark: Boolean,
    val sky0: Color,
    val sky1: Color,
    val sky2: Color,
    val canvas: Color,
    val surface: Color,
    val surfaceSolid: Color,
    val surfaceHi: Color,
    val surfaceGlass: Color,
    val surfaceSheet: Color,
    val surfaceRecessed: Color,
    val surfacePressed: Color,
    val hairline: Color,
    val hairlineBar: Color,
    val hairlineStrong: Color,
    val hairlineRim: Color,
    val scrim: Color,
    val pushScrim: Color,
    val ink1: Color,
    val ink2: Color,
    val ink3: Color,
    val inkInverse: Color,
    val accentMain: Color,
    val accentMainSoft: Color,
    val accentDeep: Color,
    val accentInk: Color,
    val gem: Color,
    val gemBright: Color,
    val gemSoft: Color,
    val petal: Color,
    val petalDeep: Color,
    val petalSoft: Color,
    val accentSage: Color,
    val accentSageSoft: Color,
    val accentDanger: Color,
    val accentDangerSoft: Color,
    val sceneStar: Color,
    val sceneMoon: Color,
    val sceneMoonHalo: Color,
    val sceneRidges: AstralSceneRidges,
    val sceneMist: Color,
    val chibiBg: Color,
    val chibiRim: Color,
    val chibiShadow: Color,
    val topEdgeHighlight: Color,
    val shadowBase: Color,
    val lyricSweepMain: Color,
    val lyricSweepAfterglow: Color,
    val lyricUnsung: Color,
    val petalGradTop: Color,
    val petalGradMid: Color,
    val petalGradBot: Color,
    val hairGrad: AstralGradientSpec,
    val ribbon: AstralGradientSpec,
) {
    /** 映射至宿主 `ElymsColors` 语义令牌，供所有既有页零耦合消费。 */
    fun toElymsColors(): ElymsColors = ElymsColors(
        canvas = canvas,
        surfaceElevated = surface,
        surfaceGlass = surfaceGlass,
        surfaceSheet = surfaceSheet,
        surfaceRecessed = surfaceRecessed,
        surfacePressed = surfacePressed,
        hairline = hairline,
        hairlineBar = hairlineBar,
        hairlineStrong = hairlineStrong,
        hairlineRim = hairlineRim,
        scrim = scrim,
        pushScrim = pushScrim,
        inkPrimary = ink1,
        inkSecondary = ink2,
        inkTertiary = ink3,
        inkInverse = inkInverse,
        accentInk = accentInk,
        accentEmber = accentMain,
        accentEmberSoft = accentMainSoft,
        accentSage = accentSage,
        accentSageSoft = accentSageSoft,
        accentDanger = accentDanger,
        shimmer = surfaceHi,
    )

    fun toMaterialColorScheme(): ColorScheme = if (isDark) {
        darkColorScheme(
            primary = accentMain, onPrimary = inkInverse,
            primaryContainer = surfaceRecessed, onPrimaryContainer = ink1,
            inversePrimary = accentDeep,
            secondary = gem, onSecondary = inkInverse,
            secondaryContainer = gemSoft, onSecondaryContainer = gemBright,
            tertiary = petal, onTertiary = inkInverse,
            tertiaryContainer = petalSoft, onTertiaryContainer = petal,
            background = canvas, onBackground = ink1,
            surface = canvas, onSurface = ink1,
            surfaceVariant = surfaceRecessed, onSurfaceVariant = ink2,
            surfaceTint = accentMain,
            inverseSurface = ink1, inverseOnSurface = inkInverse,
            error = accentDanger, onError = inkInverse,
            errorContainer = accentDangerSoft, onErrorContainer = accentDanger,
            outline = ink3, outlineVariant = hairline,
            scrim = scrim,
            surfaceBright = surfaceHi, surfaceDim = sky0,
            surfaceContainerLowest = sky0, surfaceContainerLow = surfaceSolid,
            surfaceContainer = surfaceSolid, surfaceContainerHigh = surfaceHi,
            surfaceContainerHighest = surfaceRecessed,
        )
    } else {
        lightColorScheme(
            primary = accentInk, onPrimary = inkInverse,
            primaryContainer = surfaceRecessed, onPrimaryContainer = ink1,
            inversePrimary = inkInverse,
            secondary = accentMain, onSecondary = inkInverse,
            secondaryContainer = accentMainSoft, onSecondaryContainer = accentMain,
            tertiary = accentSage, onTertiary = inkInverse,
            tertiaryContainer = accentSageSoft, onTertiaryContainer = accentSage,
            background = canvas, onBackground = ink1,
            surface = canvas, onSurface = ink1,
            surfaceVariant = surfaceRecessed, onSurfaceVariant = ink2,
            surfaceTint = accentMain,
            inverseSurface = accentInk, inverseOnSurface = inkInverse,
            error = accentDanger, onError = inkInverse,
            errorContainer = accentDangerSoft, onErrorContainer = accentDanger,
            outline = ink3, outlineVariant = hairline,
            scrim = scrim,
            surfaceBright = surfaceSolid, surfaceDim = surfaceRecessed,
            surfaceContainerLowest = canvas, surfaceContainerLow = surfaceSolid,
            surfaceContainer = surfaceSolid, surfaceContainerHigh = surfaceHi,
            surfaceContainerHighest = surfaceRecessed,
        )
    }
}

/** 规格 §2.1 主变体：星澜夜（Nocturne）。 */
val AstralNocturnePalette = AstralPalette(
    variant = AstralVariant.NOCTURNE,
    isDark = true,
    sky0 = Color(0xFF0D0C1D),
    sky1 = Color(0xFF15142C),
    sky2 = Color(0xFF100F24),
    canvas = Color(0xFF121127),
    surface = Color(0xBD1D1B38),           // rgba(29,27,56,0.74)
    surfaceSolid = Color(0xFF1E1C3B),
    surfaceHi = Color(0xCC27244A),         // rgba(39,36,74,0.80)
    surfaceGlass = Color(0xCC181630),      // rgba(24,22,48,0.80)
    surfaceSheet = Color(0xED14122A),      // rgba(20,18,42,0.93)
    surfaceRecessed = Color(0x9E0D0C1D),   // rgba(13,12,29,0.62)
    surfacePressed = Color(0x11EBE8FF),    // rgba(235,232,255,0.065)
    hairline = Color(0x18DAD6FC),          // rgba(218,214,252,0.095)
    hairlineBar = Color(0x14DAD6FC),       // rgba(218,214,252,0.08)
    hairlineStrong = Color(0x2EDAD6FC),    // rgba(218,214,252,0.18)
    hairlineRim = Color(0x21DAD6FC),       // rgba(218,214,252,0.13)
    scrim = Color(0x88060514),
    pushScrim = Color(0xFF060514).copy(alpha = 0.24f),
    ink1 = Color(0xFFF3F2FC),
    ink2 = Color(0xFFBDB7DC),
    ink3 = Color(0xFF8D86B4),
    inkInverse = Color(0xFF14122B),
    accentMain = Color(0xFFA69FF4),
    accentMainSoft = Color(0x26A69FF4),    // rgba(166,159,244,0.15)
    accentDeep = Color(0xFF625BC4),
    accentInk = Color(0xFFA69FF4),         // 亮底控件容器配深靛 inkInverse (#14122B)，对比度 7.61:1 AAA
    gem = Color(0xFF39C4BA),
    gemBright = Color(0xFF6CE3D8),
    gemSoft = Color(0x2E39C4BA),           // rgba(57,196,186,0.18)
    petal = Color(0xFFEBA8CE),
    petalDeep = Color(0xFFD680B5),
    petalSoft = Color(0x29EBA8CE),         // rgba(235,168,206,0.16)
    accentSage = Color(0xFF6CE3D8),        // 夜幕 SQ / 已登录采用 GemBright，对比度 11.66:1 AAA
    accentSageSoft = Color(0x2439C4BA),    // rgba(57,196,186,0.14)
    accentDanger = Color(0xFFF09B96),
    accentDangerSoft = Color(0x24F09B96),  // rgba(240,155,150,0.14)
    sceneStar = Color(0xFFEFEBFF),
    sceneMoon = Color(0xFFF3EFFF),
    sceneMoonHalo = Color(0x1FD4CCFF),     // rgba(212,204,255,0.12)
    sceneRidges = AstralSceneRidges(
        far = Color(0xFF12102B),
        mid = Color(0xFF0D0B20),
        near = Color(0xFF090818),
    ),
    sceneMist = Color(0x29625BC4),         // rgba(98,91,196,0.16)
    chibiBg = Color(0x8F221F42),           // rgba(34,31,66,0.56)
    chibiRim = Color(0x47E2DEFF),          // rgba(226,222,255,0.28)
    chibiShadow = Color(0x8504030E),       // rgba(4,3,14,0.52)
    topEdgeHighlight = Color(0x26ECE8FF),  // rgba(236,232,255,0.15)
    shadowBase = Color(0xFF04030E),
    lyricSweepMain = Color(0xFFCBC4FF),
    lyricSweepAfterglow = Color(0xFF6CE3D8),
    lyricUnsung = Color(0x57F3F2FC),       // rgba(243,242,252,0.34)
    petalGradTop = Color(0xFFFCE2F1),
    petalGradMid = Color(0xFFEBA8CE),
    petalGradBot = Color(0xFFB980D8),
    hairGrad = AstralGradientSpec(
        name = "HairGrad",
        angleDegrees = 115f,
        stops = listOf(
            0.00f to Color(0xFFF8F6FF),
            0.36f to Color(0xFFDFD6FB),
            0.70f to Color(0xFFBDAEEB),
            1.00f to Color(0xFF7C73D9),
        ),
    ),
    ribbon = AstralGradientSpec(
        name = "Ribbon",
        angleDegrees = 90f,
        stops = listOf(
            0.00f to Color(0xFF6CE3D8),
            0.54f to Color(0xFF4E96DF),
            1.00f to Color(0xFF8B84E8),
        ),
    ),
)

/** 规格 §2.2 浅色变体：银霜晨（Dawn）。 */
val AstralDawnPalette = AstralPalette(
    variant = AstralVariant.DAWN,
    isDark = false,
    sky0 = Color(0xFFF4F1FA),
    sky1 = Color(0xFFECE8F6),
    sky2 = Color(0xFFF5F2FB),
    canvas = Color(0xFFF0ECF8),
    surface = Color(0xD1FEFDFF),           // rgba(254,253,255,0.82)
    surfaceSolid = Color(0xFFFDFCFF),
    surfaceHi = Color(0xEBFFFFFF),         // rgba(255,255,255,0.92)
    surfaceGlass = Color(0xDBFCFBFF),      // rgba(252,251,255,0.86)
    surfaceSheet = Color(0xF0FCFBFF),      // rgba(252,251,255,0.94)
    surfaceRecessed = Color(0xB8E2DCF2),   // rgba(226,220,242,0.72)
    surfacePressed = Color(0x0D221C42),    // rgba(34,28,66,0.05)
    hairline = Color(0x16241E44),          // rgba(36,30,68,0.085)
    hairlineBar = Color(0x12241E44),       // rgba(36,30,68,0.07)
    hairlineStrong = Color(0x29241E44),    // rgba(36,30,68,0.16)
    hairlineRim = Color(0x17443A80),       // rgba(68,58,128,0.09)
    scrim = Color(0x47221C42),
    pushScrim = Color(0xFF221C42).copy(alpha = 0.12f),
    ink1 = Color(0xFF1E1A36),
    ink2 = Color(0xFF575172),
    ink3 = Color(0xFF8881A4),
    inkInverse = Color(0xFFFAF9FF),
    accentMain = Color(0xFF5350A4),
    accentMainSoft = Color(0x1C5350A4),    // rgba(83,80,164,0.11)
    accentDeep = Color(0xFF434092),
    accentInk = Color(0xFF2C2658),
    gem = Color(0xFF1E7E94),
    gemBright = Color(0xFF2EA2B8),
    gemSoft = Color(0x211E7E94),           // rgba(30,126,148,0.13)
    petal = Color(0xFFE499C3),
    petalDeep = Color(0xFFA84980),
    petalSoft = Color(0x1CA84980),         // rgba(168,73,128,0.11)
    accentSage = Color(0xFF247888),
    accentSageSoft = Color(0x1C247888),    // rgba(36,120,136,0.11)
    accentDanger = Color(0xFFB23E38),
    accentDangerSoft = Color(0x1AB23E38),  // rgba(178,62,56,0.10)
    sceneStar = Color(0xFF7C73C8),
    sceneMoon = Color(0xFFFFFFFF),
    sceneMoonHalo = Color(0x297C73C8),     // rgba(124,115,200,0.16)
    sceneRidges = AstralSceneRidges(
        far = Color(0xFFDCD5EE),
        mid = Color(0xFFCFC7E6),
        near = Color(0xFFC5BCE0),
    ),
    sceneMist = Color(0x2E70A8E0),         // rgba(112,168,224,0.18)
    chibiBg = Color(0xC7FFFFFF),           // rgba(255,255,255,0.78)
    chibiRim = Color(0x335350A4),          // rgba(83,80,164,0.20)
    chibiShadow = Color(0x242A2252),       // rgba(42,34,82,0.14)
    topEdgeHighlight = Color(0xEBFFFFFF),  // rgba(255,255,255,0.92)
    shadowBase = Color(0xFF221C42),
    lyricSweepMain = Color(0xFF5350A4),
    lyricSweepAfterglow = Color(0xFF2EAAC2),
    lyricUnsung = Color(0x471E1A36),       // rgba(30,26,54,0.28)
    petalGradTop = Color(0xFFF5C2E0),
    petalGradMid = Color(0xFFDD88BE),
    petalGradBot = Color(0xFFA264BC),
    hairGrad = AstralGradientSpec(
        name = "HairGrad",
        angleDegrees = 115f,
        stops = listOf(
            0.00f to Color(0xFF2D265A),
            0.48f to Color(0xFF5350A4),
            1.00f to Color(0xFF368EB2),
        ),
    ),
    ribbon = AstralGradientSpec(
        name = "Ribbon",
        angleDegrees = 90f,
        stops = listOf(
            0.00f to Color(0xFF43B9CC),
            0.55f to Color(0xFF4E8AD6),
            1.00f to Color(0xFF5350A4),
        ),
    ),
)

fun astralPalette(variant: AstralVariant): AstralPalette = when (variant) {
    AstralVariant.NOCTURNE -> AstralNocturnePalette
    AstralVariant.DAWN -> AstralDawnPalette
}

/** 仅当当前主题为 `ThemeId.ASTRAL` 时返回溯星澜令牌表；Folio 时返回 `null`（§9 切换纪律）。 */
fun resolveAstralPalette(config: ThemeConfig): AstralPalette? = when (config.currentThemeId) {
    ThemeId.ASTRAL -> astralPalette(config.astral.variant)
    ThemeId.FOLIO -> null
}

/** 按 `ThemeConfig` 整表解析当前 `ElymsColors`（Folio 逐值保持原样，Astral 随变体整表替换）。 */
fun resolveElymsColors(config: ThemeConfig): ElymsColors =
    resolveAstralPalette(config)?.toElymsColors() ?: ElymsColors()

/** 按 `ThemeConfig` 整表解析 Material3 `ColorScheme`。 */
fun resolveMaterialColorScheme(config: ThemeConfig): ColorScheme =
    resolveAstralPalette(config)?.toMaterialColorScheme() ?: folioScheme
