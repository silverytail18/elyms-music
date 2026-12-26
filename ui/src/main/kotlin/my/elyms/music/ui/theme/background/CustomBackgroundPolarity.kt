package my.elyms.music.ui.theme.background

import androidx.compose.ui.graphics.Color
import my.elyms.music.domain.AstralVariant
import my.elyms.music.domain.ThemeId
import my.elyms.music.ui.theme.AstralNocturnePalette
import my.elyms.music.ui.theme.AstralPalette
import my.elyms.music.ui.theme.ElymsColors

/** 自定义背景接管的三大渲染面（对应 §7.3 第 7 步与 §7.4 极性保护规则）。 */
enum class CustomBgSurface {
    GLOBAL_LIST,
    PLAYER_STAGE,
    RECOMMEND_HERO,
}

/** 极性保护罩模式。 */
enum class CustomBgScrimMode {
    /** 深色渐进护栏罩 + 高对比浅色字形（星澜夜全屏、以及所有主题的播放页与推荐主视觉）。 */
    DARK_SCRIM_LIGHT_INK,

    /** 浅色主题全局列表页磨砂幕（72%–76% 霜白/宣白纸基幕 + 深色墨字，对比度恒 > 12:1）。 */
    LIGHT_FROST_VEIL_DARK_INK,
}

/**
 * 规格 §7.4 极性保护渲染参数（纯函数计算，JVM 单测直接校验各主题/渲染面对比度与极性）。
 */
data class CustomBgPolaritySpec(
    val scrimMode: CustomBgScrimMode,
    val baseScrimColor: Color,
    /** 浅色磨砂幕基础不透明度（Dawn 0.72 / Folio 0.76）；深色罩模式为 null（由护栏 `baseDim` 驱动）。 */
    val fixedBaseVeilAlpha: Float?,
    val veilTopAlpha: Float,
    val veilMidAlpha: Float,
    val veilBottomAlpha: Float,
    /** 播放页与推荐主视觉在浅色主题下必须切换为高对比浅色字形覆盖。 */
    val requiresLightInkOverride: Boolean,
)

object CustomBackgroundPolarity {
    /** 浅色列表页磨砂幕底色与不透明度（严格落于 §7.4 规格 72%–76% 区间）。 */
    val DawnFrostVeilColor = Color(0xFFF4F1FA)
    const val DAWN_FROST_BASE_ALPHA: Float = 0.72f
    const val DAWN_FROST_TOP_ALPHA: Float = 0.42f
    const val DAWN_FROST_MID_ALPHA: Float = 0.28f
    const val DAWN_FROST_BOT_ALPHA: Float = 0.65f

    val FolioPaperVeilColor = Color(0xFFF4F1EA)
    const val FOLIO_PAPER_BASE_ALPHA: Float = 0.76f
    const val FOLIO_PAPER_TOP_ALPHA: Float = 0.42f
    const val FOLIO_PAPER_MID_ALPHA: Float = 0.16f
    const val FOLIO_PAPER_BOT_ALPHA: Float = 0.65f

    /** 深靛渐进护栏罩基色（#0C0B1C，相对亮度 ~0.004）。 */
    val DarkGuardrailScrimColor = Color(0xFF0C0B1C)

    /** 浅色主题列表页外侧深墨主字色（供单测验证 > 12:1 对比度）。 */
    const val DAWN_LIST_INK_ARGB: Long = 0xFF1E1A36L
    const val FOLIO_LIST_INK_ARGB: Long = 0xFF191715L
    const val DAWN_VEIL_ARGB: Long = 0xFFF4F1FAL
    const val FOLIO_VEIL_ARGB: Long = 0xFFF4F1EAL

    /** 浅色主题在播放页启用自定义背景时的高对比浅字覆盖色值（对齐原型 §7.4）。 */
    val StageOverrideInk1 = Color(0xFFF4F2FC)
    val StageOverrideInk2 = Color(0xFFD2CCE8)
    val StageOverrideInk3 = Color(0xFFAAA2CC)
    val StageOverrideSurfaceGlass = Color(0xB816142C)      // rgba(22,20,44,0.72)
    val StageOverrideSurfaceRecessed = Color(0x9E0E0C1E)   // rgba(14,12,30,0.62)
    val StageOverrideHairline = Color(0x26EBE8FF)
    val StageOverrideHairlineStrong = Color(0x3DEBE8FF)    // rgba(235,232,255,0.24)
    val StageOverrideHairlineRim = Color(0x33EBE8FF)       // rgba(235,232,255,0.20)
    val StageOverrideLyricSweepMain = Color(0xFFDCD6FF)
    val StageOverrideLyricAfterglow = Color(0xFF7CEAE0)
    val StageOverrideLyricUnsung = Color(0x61F4F2FC)       // rgba(244,242,252,0.38)
    val StageOverrideFolioAccentEmber = Color(0xFFE89578)
    val StageOverrideFolioAccentSage = Color(0xFF7CEAE0)

    /**
     * 按当前主题、深浅变体与目标渲染面解析极性保护规格。
     */
    fun resolve(
        themeId: ThemeId,
        astralVariant: AstralVariant,
        surface: CustomBgSurface,
    ): CustomBgPolaritySpec {
        val isLightTheme = themeId == ThemeId.FOLIO ||
            (themeId == ThemeId.ASTRAL && astralVariant == AstralVariant.DAWN)

        return when (surface) {
            CustomBgSurface.PLAYER_STAGE,
            CustomBgSurface.RECOMMEND_HERO,
            -> CustomBgPolaritySpec(
                scrimMode = CustomBgScrimMode.DARK_SCRIM_LIGHT_INK,
                baseScrimColor = DarkGuardrailScrimColor,
                fixedBaseVeilAlpha = null,
                veilTopAlpha = 0f,
                veilMidAlpha = 0f,
                veilBottomAlpha = 0f,
                requiresLightInkOverride = isLightTheme,
            )

            CustomBgSurface.GLOBAL_LIST -> if (!isLightTheme) {
                CustomBgPolaritySpec(
                    scrimMode = CustomBgScrimMode.DARK_SCRIM_LIGHT_INK,
                    baseScrimColor = DarkGuardrailScrimColor,
                    fixedBaseVeilAlpha = null,
                    veilTopAlpha = 0f,
                    veilMidAlpha = 0f,
                    veilBottomAlpha = 0f,
                    requiresLightInkOverride = false,
                )
            } else if (themeId == ThemeId.ASTRAL) {
                CustomBgPolaritySpec(
                    scrimMode = CustomBgScrimMode.LIGHT_FROST_VEIL_DARK_INK,
                    baseScrimColor = DawnFrostVeilColor,
                    fixedBaseVeilAlpha = DAWN_FROST_BASE_ALPHA,
                    veilTopAlpha = DAWN_FROST_TOP_ALPHA,
                    veilMidAlpha = DAWN_FROST_MID_ALPHA,
                    veilBottomAlpha = DAWN_FROST_BOT_ALPHA,
                    requiresLightInkOverride = false,
                )
            } else {
                CustomBgPolaritySpec(
                    scrimMode = CustomBgScrimMode.LIGHT_FROST_VEIL_DARK_INK,
                    baseScrimColor = FolioPaperVeilColor,
                    fixedBaseVeilAlpha = FOLIO_PAPER_BASE_ALPHA,
                    veilTopAlpha = FOLIO_PAPER_TOP_ALPHA,
                    veilMidAlpha = FOLIO_PAPER_MID_ALPHA,
                    veilBottomAlpha = FOLIO_PAPER_BOT_ALPHA,
                    requiresLightInkOverride = false,
                )
            }
        }
    }

    /**
     * 验算浅色列表页磨砂幕在最恶劣背景亮度（默认纯黑 `0.0`）下外侧深墨页眉字的 WCAG 对比度。
     */
    fun computeLightListHeaderContrast(
        themeId: ThemeId,
        worstCaseBgLuminance: Double = 0.0,
    ): Double {
        val (inkArgb, veilArgb, baseAlpha, topAlpha) = when (themeId) {
            ThemeId.ASTRAL -> Quad(DAWN_LIST_INK_ARGB, DAWN_VEIL_ARGB, DAWN_FROST_BASE_ALPHA, DAWN_FROST_TOP_ALPHA)
            ThemeId.FOLIO -> Quad(FOLIO_LIST_INK_ARGB, FOLIO_VEIL_ARGB, FOLIO_PAPER_BASE_ALPHA, FOLIO_PAPER_TOP_ALPHA)
        }
        val totalAlpha = CustomBackgroundGuardrail.combineScrimAlpha(baseAlpha, topAlpha).toDouble()
        val veilLum = CustomBackgroundGuardrail.srgbColorLuminance(veilArgb)
        val effLum = CustomBackgroundGuardrail.computeEffectiveLuminance(
            backgroundLuminance = worstCaseBgLuminance,
            totalAlpha = totalAlpha,
            scrimLuminance = veilLum,
        )
        val inkLum = CustomBackgroundGuardrail.srgbColorLuminance(inkArgb)
        return CustomBackgroundGuardrail.contrastRatio(inkLum, effLum)
    }

    /**
     * 播放页与逐字歌词台在自定义背景启用时的语义色板极性适配：
     * - 星澜夜已是高对比深底浅字，原样透传；
     * - 银霜晨 / 柔光留声册在自定义背景深色护栏罩上切换为高对比浅字与深玻璃控件，
     *   确保三者在播放页的「压暗滑杆」与可读性语义完全一致。
     */
    fun resolvePlayerStageTokens(
        baseColors: ElymsColors,
        baseAstral: AstralPalette?,
    ): Pair<ElymsColors, AstralPalette?> {
        if (baseAstral != null && baseAstral.isDark) {
            return baseColors to baseAstral
        }
        if (baseAstral != null) {
            // 银霜晨：仅在播放/歌词舞台局部切高对比深罩浅字，不改变全局列表变体
            val stageAstral = baseAstral.copy(
                isDark = true,
                surface = StageOverrideSurfaceGlass,
                surfaceSolid = Color(0xFF1A1834),
                surfaceHi = Color(0xCC262348),
                surfaceGlass = StageOverrideSurfaceGlass,
                surfaceRecessed = StageOverrideSurfaceRecessed,
                hairline = StageOverrideHairline,
                hairlineBar = StageOverrideHairline,
                hairlineStrong = StageOverrideHairlineStrong,
                hairlineRim = StageOverrideHairlineRim,
                ink1 = StageOverrideInk1,
                ink2 = StageOverrideInk2,
                ink3 = StageOverrideInk3,
                inkInverse = AstralNocturnePalette.inkInverse,
                accentMain = AstralNocturnePalette.accentMain,
                accentMainSoft = AstralNocturnePalette.accentMainSoft,
                accentInk = AstralNocturnePalette.accentInk,
                gem = AstralNocturnePalette.gem,
                gemBright = AstralNocturnePalette.gemBright,
                gemSoft = AstralNocturnePalette.gemSoft,
                petal = AstralNocturnePalette.petal,
                petalDeep = AstralNocturnePalette.petalDeep,
                petalSoft = AstralNocturnePalette.petalSoft,
                accentSage = AstralNocturnePalette.accentSage,
                accentSageSoft = AstralNocturnePalette.accentSageSoft,
                topEdgeHighlight = AstralNocturnePalette.topEdgeHighlight,
                lyricSweepMain = StageOverrideLyricSweepMain,
                lyricSweepAfterglow = StageOverrideLyricAfterglow,
                lyricUnsung = StageOverrideLyricUnsung,
                hairGrad = AstralNocturnePalette.hairGrad,
                ribbon = AstralNocturnePalette.ribbon,
            )
            return stageAstral.toElymsColors() to stageAstral
        }
        // 柔光留声册：保留 Folio 几何与胶片暖调强调，仅把文字与玻璃面提升为深罩高对比浅阶
        val stageFolio = baseColors.copy(
            surfaceElevated = StageOverrideSurfaceGlass,
            surfaceGlass = StageOverrideSurfaceGlass,
            surfaceRecessed = StageOverrideSurfaceRecessed,
            hairline = StageOverrideHairline,
            hairlineBar = StageOverrideHairline,
            hairlineStrong = StageOverrideHairlineStrong,
            hairlineRim = StageOverrideHairlineRim,
            inkPrimary = StageOverrideInk1,
            inkSecondary = StageOverrideInk2,
            inkTertiary = StageOverrideInk3,
            accentEmber = StageOverrideFolioAccentEmber,
            accentEmberSoft = StageOverrideFolioAccentEmber.copy(alpha = 0.16f),
            accentSage = StageOverrideFolioAccentSage,
            accentSageSoft = StageOverrideFolioAccentSage.copy(alpha = 0.16f),
        )
        return stageFolio to null
    }

    private data class Quad(val a: Long, val b: Long, val c: Float, val d: Float)
}
