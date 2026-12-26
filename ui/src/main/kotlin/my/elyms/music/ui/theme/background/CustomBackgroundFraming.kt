package my.elyms.music.ui.theme.background

import kotlin.math.max
import my.elyms.music.domain.BgConfig

/**
 * 规格 §7.3 / §7.2 集中的自定义背景取景、裁剪、缩放与安全区参数表（禁止在 UI 中散落魔法数）。
 *
 * 与原型 `.cbg-img` 一致：底层图像框相对视口四周各预留 `12%` 过扫出血（总尺寸 `124% × 124%`），
 * 使得即使在最低缩放 `1.00×` 下平移 `±10%` 也绝不露出空边；随缩放提高至 `2.20×`，可平移范围线性放宽至 `±31.6%`。
 */
object CustomBackgroundFraming {
    const val MIN_SCALE: Float = 1.00f
    const val MAX_SCALE: Float = 2.20f
    const val DEFAULT_SCALE: Float = 1.00f
    const val DEFAULT_POS_X: Float = 0f
    const val DEFAULT_POS_Y: Float = 0f

    const val MIN_MANUAL_DIM: Float = 0f
    const val MAX_MANUAL_DIM: Float = 100f

    const val MIN_BLUR_DP: Float = 0f
    const val MAX_BLUR_DP: Float = 24f

    /** 9:19 裁剪视口宽高比（对应 §7.3 第 4 步）。 */
    const val CROP_VIEWPORT_ASPECT_RATIO: Float = 9f / 19f

    /** 四周出血比例（12%，即内部图框为 1.24× 视口宽高，杜绝平移露黑边）。 */
    const val OVERSCAN_BLEED_FRACTION: Float = 0.12f
    const val OVERSCAN_BOX_FACTOR: Float = 1f + OVERSCAN_BLEED_FRACTION * 2f // 1.24f

    /** 平移上限基准与随缩放增长斜率（百分比单位，与 `BgConfig.posX/posY` 持久化字段同口径）。 */
    const val BASE_PAN_LIMIT_PERCENT: Float = 10f
    const val PAN_SCALE_SLOPE_PERCENT: Float = 18f

    /** 裁剪框拖拽灵敏度系数（拖满整框位移对应的百分比变化）。 */
    const val DRAG_SENSITIVITY_PERCENT: Float = 32f

    /** 双帧缩略预览相对全屏的模糊缩放系数（保证小预览窗观感与真屏成比例）。 */
    const val MINI_PREVIEW_BLUR_SCALE: Float = 0.55f

    /** 歌词同台态相对播放封面态的背景图像微降不透明度（切台零平移零缩放）。 */
    const val LYRICS_STAGE_BG_IMAGE_ALPHA: Float = 0.72f

    /** 9:19 裁剪安全区虚线框归一化坐标（左上原点，范围 `[0, 1]`）。 */
    data class NormalizedGuideBox(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val cornerFraction: Float,
    )

    /** 播放页封面安全区虚线框。 */
    val CoverSafeGuide = NormalizedGuideBox(
        left = 0.14f,
        top = 0.15f,
        right = 0.86f,
        bottom = 0.49f,
        cornerFraction = 0.08f,
    )

    /** 底部曲名/进度与播控安全区虚线框。 */
    val BottomControlsSafeGuide = NormalizedGuideBox(
        left = 0.09f,
        top = 0.62f,
        right = 0.91f,
        bottom = 0.90f,
        cornerFraction = 0.06f,
    )

    /** 当前缩放倍率下允许的最大水平/垂直平移量（百分比）。 */
    fun maxPanPercent(scale: Float): Float {
        val clamped = clampScale(scale)
        return BASE_PAN_LIMIT_PERCENT + (clamped - MIN_SCALE) * PAN_SCALE_SLOPE_PERCENT
    }

    fun clampScale(scale: Float): Float =
        if (scale.isFinite()) scale.coerceIn(MIN_SCALE, MAX_SCALE) else DEFAULT_SCALE

    fun clampBlurDp(blurDp: Float): Float =
        if (blurDp.isFinite()) blurDp.coerceIn(MIN_BLUR_DP, MAX_BLUR_DP) else MIN_BLUR_DP

    fun clampManualDim(manualDim: Float): Float =
        if (manualDim.isFinite()) manualDim.coerceIn(MIN_MANUAL_DIM, MAX_MANUAL_DIM) else MIN_MANUAL_DIM

    fun clampPan(scale: Float, posX: Float, posY: Float): Pair<Float, Float> {
        val limit = maxPanPercent(scale)
        val safeX = if (posX.isFinite()) posX.coerceIn(-limit, limit) else DEFAULT_POS_X
        val safeY = if (posY.isFinite()) posY.coerceIn(-limit, limit) else DEFAULT_POS_Y
        return safeX to safeY
    }

    /** 将用户在裁剪框内的拖拽像素增量换算并钳制到合法 `posX/posY` 百分比坐标。 */
    fun applyDragDelta(
        currentPosX: Float,
        currentPosY: Float,
        scale: Float,
        deltaPxX: Float,
        deltaPxY: Float,
        boxWidthPx: Float,
        boxHeightPx: Float,
    ): Pair<Float, Float> {
        val safeW = max(1f, boxWidthPx)
        val safeH = max(1f, boxHeightPx)
        val dxPct = (deltaPxX / safeW) * DRAG_SENSITIVITY_PERCENT
        val dyPct = (deltaPxY / safeH) * DRAG_SENSITIVITY_PERCENT
        return clampPan(scale, currentPosX + dxPct, currentPosY + dyPct)
    }

    /** 归一化后的最终绘制变换参数（供全局底幕 / 播放台 / 推荐主视觉 / 裁剪与双帧预览共用）。 */
    data class ResolvedCropTransform(
        val scale: Float,
        val effectiveScale: Float,
        val posXPercent: Float,
        val posYPercent: Float,
        val blurDp: Float,
    ) {
        /** 给定视口宽高，计算像素级平移量（相对视口中心）。 */
        fun translationPx(viewportWidth: Float, viewportHeight: Float): Pair<Float, Float> =
            (viewportWidth * (posXPercent / 100f)) to (viewportHeight * (posYPercent / 100f))
    }

    fun resolveTransform(config: BgConfig): ResolvedCropTransform =
        resolveTransform(
            scale = config.scale,
            posX = config.posX,
            posY = config.posY,
            blurDp = config.blurDp,
        )

    fun resolveTransform(
        scale: Float,
        posX: Float,
        posY: Float,
        blurDp: Float,
    ): ResolvedCropTransform {
        val clampedScale = clampScale(scale)
        val (clampedX, clampedY) = clampPan(clampedScale, posX, posY)
        return ResolvedCropTransform(
            scale = clampedScale,
            effectiveScale = clampedScale * OVERSCAN_BOX_FACTOR,
            posXPercent = clampedX,
            posYPercent = clampedY,
            blurDp = clampBlurDp(blurDp),
        )
    }
}
