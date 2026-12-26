package my.elyms.music.ui.theme.astral

import kotlin.math.max
import kotlin.math.roundToInt
import my.elyms.music.domain.AstralVariant
import my.elyms.music.domain.BgConfig
import my.elyms.music.domain.BgMode
import my.elyms.music.domain.ThemeConfig
import my.elyms.music.domain.ThemeId

/** 归一化原图矩形（左上原点，坐标范围 [0, 1]）。 */
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)

    /** 开区间严格相交判定（边界相切不算越界相交）。 */
    fun intersects(other: NormalizedRect): Boolean =
        left < other.right && right > other.left && top < other.bottom && bottom > other.top
}

/** 整数像素裁切矩形（用于 Compose `drawImage` 精确源区采样）。 */
data class PixelRect(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
)

enum class RiverAssetKind(val assetPath: String, val widthPx: Int, val heightPx: Int) {
    PORTRAIT("theme/astral/river_portrait.webp", 900, 2000),
    HERO("theme/astral/river_hero.webp", 760, 480),
}

/**
 * 规格 §5.2 / §5.3 单一场景取景参数定义（禁止在 UI 中散落魔法数）。
 */
data class SceneFramingSpec(
    val id: String,
    val asset: RiverAssetKind,
    /** 图片框相对视口宽高的倍数（例如全局底幕 1.0 × 1.60，播放台 1.0 × 1.72）。 */
    val boxWidthFactor: Float,
    val boxHeightFactor: Float,
    /** 等效 CSS `object-position` 归一化锚点（0 = left/top，0.5 = center，1 = right/bottom）。 */
    val alignX: Float,
    val alignY: Float,
    /** 规格声明的最大可见纵向比例上限（用于文档核对与测试守护）。 */
    val maxVisibleBottomFraction: Float,
    val nocturneOpacity: Float,
    val dawnOpacity: Float,
) {
    fun opacityFor(variant: AstralVariant): Float = when (variant) {
        AstralVariant.NOCTURNE -> nocturneOpacity
        AstralVariant.DAWN -> dawnOpacity
    }
}

/**
 * 规格 §5.2 / §5.3 集中裁切参数表。
 * 全部取景常量集中于此，UI 层直接引用，严禁散写魔法数。
 */
object AstralSceneFraming {
    const val RIVER_PORTRAIT_WIDTH = 900
    const val RIVER_PORTRAIT_HEIGHT = 2000
    const val RIVER_HERO_WIDTH = 760
    const val RIVER_HERO_HEIGHT = 480

    /** §5.2 裙侧光河弧复核范围（竖图左上原点：x 61%–75%，y 65%–79%）。 */
    val SkirtArcForbiddenRect = NormalizedRect(
        left = 0.61f,
        top = 0.65f,
        right = 0.75f,
        bottom = 0.79f,
    )

    /** §5.2 含裙侧弧、其下青点及脚边河线的禁入下段起始纵坐标（y >= 65%）。 */
    const val FORBIDDEN_LOWER_BAND_Y = 0.65f

    /** §5.2 含下段全宽禁入区（裙侧弧 + 其下青点 + 脚边河线）。 */
    val SkirtArcAndLowerRiverForbiddenRect = NormalizedRect(
        left = 0f,
        top = FORBIDDEN_LOWER_BAND_Y,
        right = 1f,
        bottom = 1f,
    )

    /** §5.3 全局底幕遮罩停点（按图高 0 / 28.125 / 62.5%，对应屏高 0 / 45 / 100%）。 */
    val GlobalBackdropImageMaskStops: List<Pair<Float, Float>> = listOf(
        0.0f to 0.68f,
        0.28125f to 0.92f,
        0.625f to 0.45f,
    )

    /** §5.3 全局底幕遮罩映射到屏高 [0, 1] 的停点（0 / 45% / 100%）。 */
    val GlobalBackdropScreenMaskStops: List<Pair<Float, Float>> = listOf(
        0.0f to 0.68f,
        0.45f to 0.92f,
        1.0f to 0.45f,
    )

    /** §5.3 逐字歌词台与播放台共用同一节点，仅整体场景不透明度降至 0.56，切台零平移零缩放。 */
    const val LYRICS_STAGE_SCENE_ALPHA = 0.56f

    /** §5.4 播放台三团曲目柔光不透明度（右侧柔光严格为 0.08）。 */
    const val PLAYER_AURA_L1_ALPHA = 0.16f
    const val PLAYER_AURA_L2_ALPHA = 0.14f
    const val PLAYER_AURA_L3_ALPHA = 0.08f

    /** §5.3 主题管理卡横图最下缘硬上限（px，相对 760×480 横图）。 */
    const val THEME_CARD_MAX_BOTTOM_PX = 351f

    /** §5.3 全局底幕：竖图 100% × 160%，right top，可见纵区间 ≤ 62.5%。 */
    val GlobalBackdrop = SceneFramingSpec(
        id = "global_backdrop",
        asset = RiverAssetKind.PORTRAIT,
        boxWidthFactor = 1.0f,
        boxHeightFactor = 1.60f,
        alignX = 1.0f,
        alignY = 0.0f,
        maxVisibleBottomFraction = 0.625f,
        nocturneOpacity = 0.44f,
        dawnOpacity = 0.22f,
    )

    /** §5.3 播放台封面视景：竖图 100% × 172%，right top，可见纵区间 ≤ 58.14%。 */
    val PlayerStage = SceneFramingSpec(
        id = "player_stage",
        asset = RiverAssetKind.PORTRAIT,
        boxWidthFactor = 1.0f,
        boxHeightFactor = 1.72f,
        alignX = 1.0f,
        alignY = 0.0f,
        maxVisibleBottomFraction = 0.5814f,
        nocturneOpacity = 0.96f,
        dawnOpacity = 0.36f,
    )

    /** §5.3 推荐主视觉：横图 100% × 100%，right center。 */
    val RecommendHero = SceneFramingSpec(
        id = "recommend_hero",
        asset = RiverAssetKind.HERO,
        boxWidthFactor = 1.0f,
        boxHeightFactor = 1.0f,
        alignX = 1.0f,
        alignY = 0.5f,
        maxVisibleBottomFraction = 1.0f,
        nocturneOpacity = 1.0f,
        dawnOpacity = 1.0f,
    )

    /** §5.3 主题管理主题卡：横图填满 (W-40) × 108dp，right 42%，最下缘 ≤ y=351px。 */
    val ThemeManagerCard = SceneFramingSpec(
        id = "theme_manager_card",
        asset = RiverAssetKind.HERO,
        boxWidthFactor = 1.0f,
        boxHeightFactor = 1.0f,
        alignX = 1.0f,
        alignY = 0.42f,
        maxVisibleBottomFraction = THEME_CARD_MAX_BOTTOM_PX / RIVER_HERO_HEIGHT,
        nocturneOpacity = 0.92f,
        dawnOpacity = 0.92f,
    )

    /** §5.3 主题管理当前背景缩略：竖图 48×64dp，center top，仅取顶部 60%。 */
    val ThemeManagerBgThumb = SceneFramingSpec(
        id = "theme_manager_bg_thumb",
        asset = RiverAssetKind.PORTRAIT,
        boxWidthFactor = 1.0f,
        boxHeightFactor = 1.0f,
        alignX = 0.5f,
        alignY = 0.0f,
        maxVisibleBottomFraction = 0.60f,
        nocturneOpacity = 1.0f,
        dawnOpacity = 1.0f,
    )

    /** §5.3 背景设置默认预览：竖图 46×62dp，center top，仅取顶部约 60.65%。 */
    val BgSettingsDefaultPreview = SceneFramingSpec(
        id = "bg_settings_default_preview",
        asset = RiverAssetKind.PORTRAIT,
        boxWidthFactor = 1.0f,
        boxHeightFactor = 1.0f,
        alignX = 0.5f,
        alignY = 0.0f,
        maxVisibleBottomFraction = 0.61f,
        nocturneOpacity = 1.0f,
        dawnOpacity = 1.0f,
    )

    /**
     * 规格 §5.2 纯函数：计算在给定裁框 `(viewportWidth, viewportHeight)` 下，
     * 图片按 `object-fit: cover` 铺满 `(W * boxWidthFactor) × (H * boxHeightFactor)` 图片框、
     * 锚点 `(alignX, alignY)` 定位并被裁框裁剪后，视口内实际可见的原图归一化矩形。
     *
     * 对竖图全屏类场景（`boxW = W, boxH = kH, alignX = 1, alignY = 0`）：
     * - `D = max(kH, W * 2000/900)`
     * - 纵区间 `0 .. H / D`
     * - 横区间 `1 - W / (0.45 * D) .. 1`
     * 与 §5.2 公式逐符号等价。
     */
    fun computeVisibleImageRect(
        viewportWidth: Float,
        viewportHeight: Float,
        spec: SceneFramingSpec,
    ): NormalizedRect {
        require(viewportWidth > 0f && viewportHeight > 0f) {
            "Viewport dimensions must be positive: ($viewportWidth, $viewportHeight)"
        }
        val imgW = spec.asset.widthPx.toFloat()
        val imgH = spec.asset.heightPx.toFloat()
        val boxW = viewportWidth * spec.boxWidthFactor
        val boxH = viewportHeight * spec.boxHeightFactor

        val coverScale = max(boxW / imgW, boxH / imgH)
        val drawnW = imgW * coverScale
        val drawnH = imgH * coverScale

        val offsetX = (boxW - drawnW) * spec.alignX
        val offsetY = (boxH - drawnH) * spec.alignY

        val left = (-offsetX / drawnW).coerceIn(0f, 1f)
        val top = (-offsetY / drawnH).coerceIn(0f, 1f)
        val right = ((viewportWidth - offsetX) / drawnW).coerceIn(0f, 1f)
        val bottom = ((viewportHeight - offsetY) / drawnH).coerceIn(0f, 1f)
        return NormalizedRect(left = left, top = top, right = right, bottom = bottom)
    }

    /** 将归一化可见原图矩形换算为整数像素源矩形，供 Compose `drawImage` 零缩放误差绘制。 */
    fun computeSrcPixelRect(
        viewportWidth: Float,
        viewportHeight: Float,
        spec: SceneFramingSpec,
        actualImageWidth: Int = spec.asset.widthPx,
        actualImageHeight: Int = spec.asset.heightPx,
    ): PixelRect {
        val visible = computeVisibleImageRect(viewportWidth, viewportHeight, spec)
        val left = (visible.left * actualImageWidth).roundToInt().coerceIn(0, actualImageWidth - 1)
        val top = (visible.top * actualImageHeight).roundToInt().coerceIn(0, actualImageHeight - 1)
        val right = (visible.right * actualImageWidth).roundToInt().coerceIn(left + 1, actualImageWidth)
        val bottom = (visible.bottom * actualImageHeight).roundToInt().coerceIn(top + 1, actualImageHeight)
        return PixelRect(left = left, top = top, width = right - left, height = bottom - top)
    }

    /** 断言给定可见矩形与裙侧弧及下段（青点与脚边河线）完全不相交。 */
    fun isSkirtArcExcluded(visible: NormalizedRect): Boolean =
        !visible.intersects(SkirtArcForbiddenRect) &&
            !visible.intersects(SkirtArcAndLowerRiverForbiddenRect)
}

/**
 * 规格 §7.2 三阶背景解析优先级（单主题覆盖 > 全局底图 > 主题内置默认）。
 * 本单不修改 U1 `BackgroundStore` schema，只按现值只读消费。
 */
fun resolveEffectiveBgConfig(config: ThemeConfig, themeId: ThemeId = config.currentThemeId): BgConfig {
    val override = config.backgroundStore.overrides[themeId.id]
    return override ?: config.backgroundStore.global
}

/**
 * 规格 §5.4 / §7.5 内置场景开关解析：
 * 仅当当前主题为溯星澜、`fx.scene == true`，且未启用自定义背景（或自定义背景文件不可用回退至默认）时
 * 渲染全局/主视觉/播放内置场景。
 */
fun shouldRenderBuiltInAstralScene(
    config: ThemeConfig,
    customBackgroundAvailable: Boolean = true,
): Boolean {
    if (config.currentThemeId != ThemeId.ASTRAL) return false
    if (!config.astral.fx.scene) return false
    val isCustom = resolveEffectiveBgConfig(config, ThemeId.ASTRAL).mode == BgMode.CUSTOM
    return !isCustom || !customBackgroundAvailable
}

/** 溯星澜四项 `fx` 开关的纯函数呈现映射结果（供 UI 与单测共用）。 */
data class AstralFxPresentation(
    val showBuiltInScene: Boolean,
    val useRibbonGradient: Boolean,
    val showLyricsMicroFlow: Boolean,
    val showStardust: Boolean,
    val allowPetalEffects: Boolean,
)

fun resolveAstralFxPresentation(
    config: ThemeConfig,
    isReducedMotion: Boolean = false,
): AstralFxPresentation {
    if (config.currentThemeId != ThemeId.ASTRAL) {
        return AstralFxPresentation(
            showBuiltInScene = false,
            useRibbonGradient = false,
            showLyricsMicroFlow = false,
            showStardust = false,
            allowPetalEffects = false,
        )
    }
    val fx = config.astral.fx
    return AstralFxPresentation(
        showBuiltInScene = shouldRenderBuiltInAstralScene(config),
        useRibbonGradient = fx.ribbon,
        showLyricsMicroFlow = fx.ribbon,
        showStardust = fx.dust,
        allowPetalEffects = fx.petal && !isReducedMotion,
    )
}
