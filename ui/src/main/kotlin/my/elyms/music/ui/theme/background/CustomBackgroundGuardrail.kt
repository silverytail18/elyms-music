package my.elyms.music.ui.theme.background

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import my.elyms.music.domain.LumMetrics

/**
 * 规格 §7.4 可读性护栏引擎（纯函数，无 Android 框架依赖，全量 JVM 单测锁定）。
 *
 * - 三区 WCAG 2.1 亮度采样：sRGB 线性化 `L = 0.2126R + 0.7152G + 0.0722B`，
 *   采样全图 `L_mean`、顶栏区 `L_top (0–18%)` 与底部文字控件区 `L_bot (55–100%)`。
 * - 全图基础压暗下限 `alpha_floor`：以 `L_bot` 为主驱动，经 sRGB 感知明度指数 `L^(1/2.4)`
 *   分段单调映射至 `[0.18, 0.56]`，精确命中规格三锚点：
 *   深色夜景 `L_bot=0.016 → 0.18`、中调黄昏 `L_bot=0.082 → 0.28`、高亮雪原 `L_bot=0.917 → 0.56`。
 * - 不可关闭文字区渐进保护罩 `alpha_zone`：覆盖顶栏（0–22%）、底部播控/歌名区（56–100%）与
 *   推荐主视觉左下标题区，高亮图底部罩达 `0.88` 并附加 WCAG 下限解析保护，确保任意亮度图
 *   （含纯白 `L_bot=1.0`）正文/次要 `>= 4.5:1`、辅助 `>= 3.0:1` 恒达标。
 * - 双层实效合成：`alpha_total = 1 - (1 - alpha_base)(1 - alpha_zone)`。
 * - 用户滑杆硬锁：`manualDim (0..100%)` 严格映射至 `[alpha_floor, 0.88]`，拉至最左停在 `alpha_floor`。
 */
object CustomBackgroundGuardrail {
    const val FLOOR_MIN: Float = 0.18f
    const val FLOOR_MID: Float = 0.28f
    const val FLOOR_MAX: Float = 0.56f
    const val BASE_DIM_MAX: Float = 0.88f

    const val TOP_ZONE_END_FRACTION: Float = 0.18f
    const val BOTTOM_ZONE_START_FRACTION: Float = 0.55f

    /** 深靛保护罩基色 `#0C0B1C`（WCAG 2.1 相对亮度 0.004，与原型 `scrimL = 0.004` 同口径）。 */
    const val DARK_SCRIM_ARGB: Long = 0xFF0C0B1CL
    const val DARK_SCRIM_LUMINANCE: Double = 0.004

    /** 规格三锚点（对应原型「霓虹雨窗 / 暮海星港 / 晨雾雪原」）。 */
    const val ANCHOR_DARK_LUM_BOT: Float = 0.016f
    const val ANCHOR_MID_LUM_BOT: Float = 0.082f
    const val ANCHOR_SNOW_LUM_BOT: Float = 0.917f

    const val ANCHOR_DARK_LUM_TOP: Float = 0.012f
    const val ANCHOR_MID_LUM_TOP: Float = 0.023f
    const val ANCHOR_SNOW_LUM_TOP: Float = 0.811f

    const val ANCHOR_DARK_LUM_MEAN: Float = 0.021f
    const val ANCHOR_MID_LUM_MEAN: Float = 0.095f
    const val ANCHOR_SNOW_LUM_MEAN: Float = 0.873f

    const val ZONE_TOP_DARK: Float = 0.30f
    const val ZONE_TOP_MID: Float = 0.44f
    const val ZONE_TOP_SNOW: Float = 0.78f
    const val ZONE_TOP_MAX: Float = 0.82f

    const val ZONE_MID_DARK: Float = 0.22f
    const val ZONE_MID_MID: Float = 0.34f
    const val ZONE_MID_SNOW: Float = 0.56f
    const val ZONE_MID_MAX: Float = 0.60f

    const val ZONE_BOT_DARK: Float = 0.52f
    const val ZONE_BOT_MID: Float = 0.66f
    const val ZONE_BOT_SNOW: Float = 0.88f
    const val ZONE_BOT_HARD_CAP: Float = 0.92f

    /** sRGB 感知明度插值指数 `1 / 2.4`。 */
    const val PERCEPTUAL_GAMMA: Double = 1.0 / 2.4

    /**
     * 雪原锚点（`L_bot=0.917, alpha_floor=0.56, alpha_zone_bot=0.88`）对应的最大允许有效底亮度：
     * `L_eff = (1 - 0.9472) * 0.917 + 0.9472 * 0.004 = 0.0522064`。
     * 以此为解析上界，确保全域 `[0, 1]` 内正文/次要 `>= 4.5:1`、辅助 `>= 3.01:1`。
     */
    const val TARGET_MAX_EFFECTIVE_LUMINANCE: Double = 0.0522064

    /** 夜幕文字阶梯色值（§2.1 Ink1 / Ink2 / Ink3）。 */
    const val INK1_ARGB: Long = 0xFFF3F2FCL
    const val INK2_ARGB: Long = 0xFFBDB7DCL
    const val INK3_ARGB: Long = 0xFF8D86B4L

    /** 原型 `computeGuardrail` 使用的三阶文字亮度口径（供文档同口径复现对照）。 */
    const val PROTO_INK1_LUMINANCE: Double = 0.903
    const val PROTO_INK2_LUMINANCE: Double = 0.495
    const val PROTO_INK3_LUMINANCE: Double = 0.258

    /** 规格要求的对比度硬底线。 */
    const val MIN_CONTRAST_BODY: Double = 4.5
    const val MIN_CONTRAST_SECONDARY: Double = 4.5
    const val MIN_CONTRAST_AUXILIARY: Double = 3.0

    /** 默认中性亮度指标（仅在历史/缺失元数据兜底时采用保守中亮值）。 */
    val ConservativeFallbackMetrics = LumMetrics(
        lumMean = 0.35f,
        lumTop = 0.35f,
        lumBot = 0.40f,
        floorDim = computeFloorDim(0.40f),
    )

    /** WCAG 2.1 sRGB 单通道线性化（输入 `[0.0, 1.0]`）。 */
    fun linearizeSrgbChannel(channel: Double): Double {
        val c = channel.coerceIn(0.0, 1.0)
        return if (c <= 0.04045) {
            c / 12.92
        } else {
            ((c + 0.055) / 1.055).pow(2.4)
        }
    }

    /** WCAG 2.1 像素相对亮度 `L = 0.2126R + 0.7152G + 0.0722B`。 */
    fun srgbPixelLuminance(argb: Int): Double {
        val r = ((argb ushr 16) and 0xFF) / 255.0
        val g = ((argb ushr 8) and 0xFF) / 255.0
        val b = (argb and 0xFF) / 255.0
        return 0.2126 * linearizeSrgbChannel(r) +
            0.7152 * linearizeSrgbChannel(g) +
            0.0722 * linearizeSrgbChannel(b)
    }

    fun srgbColorLuminance(argb: Long): Double = srgbPixelLuminance(argb.toInt())

    /**
     * 规格 §7.4 三区亮度预分析：
     * - 全图均值 `L_mean`（`0%..100%`）
     * - 顶栏区 `L_top`（`0%..18%` 行）
     * - 底部文字控件区 `L_bot`（`55%..100%` 行）
     * - 同步计算 `floorDim = computeFloorDim(L_bot)` 随 `LumMetrics` 落盘，冷启动零重复扫描。
     */
    fun analyzeThreeZoneLuminance(pixels: IntArray, width: Int, height: Int): LumMetrics {
        require(width > 0 && height > 0) { "Image dimensions must be positive: ${width}x$height" }
        require(pixels.size >= width * height) {
            "Pixel buffer too small: ${pixels.size} < ${width * height}"
        }
        val topEndRow = ((height * TOP_ZONE_END_FRACTION).toInt()).coerceIn(1, height)
        val botStartRow = ((height * BOTTOM_ZONE_START_FRACTION).toInt()).coerceIn(0, height - 1)

        var sumAll = 0.0
        var countAll = 0L
        var sumTop = 0.0
        var countTop = 0L
        var sumBot = 0.0
        var countBot = 0L

        for (y in 0 until height) {
            val rowOffset = y * width
            val inTop = y < topEndRow
            val inBot = y >= botStartRow
            for (x in 0 until width) {
                val lum = srgbPixelLuminance(pixels[rowOffset + x])
                sumAll += lum
                countAll++
                if (inTop) {
                    sumTop += lum
                    countTop++
                }
                if (inBot) {
                    sumBot += lum
                    countBot++
                }
            }
        }

        val lumMean = (sumAll / max(1L, countAll)).toFloat().coerceIn(0f, 1f)
        val lumTop = (sumTop / max(1L, countTop)).toFloat().coerceIn(0f, 1f)
        val lumBot = (sumBot / max(1L, countBot)).toFloat().coerceIn(0f, 1f)
        val floorDim = computeFloorDim(lumBot)
        return LumMetrics(
            lumMean = lumMean,
            lumTop = lumTop,
            lumBot = lumBot,
            floorDim = floorDim,
        )
    }

    /**
     * 全图基础压暗下限 `alpha_floor`（范围 `[0.18, 0.56]`），以底部文字控件区亮度 `lumBot` 为主驱动，
     * 在感知明度空间 `L^(1/2.4)` 分段单调插值，精确命中三锚点：
     * - `lumBot <= 0.016` → `0.18`（深色夜景）
     * - `lumBot == 0.082` → `0.28`（中调黄昏）
     * - `lumBot >= 0.917` → `0.56`（高亮雪原）
     */
    fun computeFloorDim(lumBot: Float): Float {
        val l = lumBot.coerceIn(0f, 1f).toDouble()
        val result = when {
            l <= ANCHOR_DARK_LUM_BOT -> FLOOR_MIN.toDouble()
            l <= ANCHOR_MID_LUM_BOT -> perceptualInterpolate(
                value = l,
                x0 = ANCHOR_DARK_LUM_BOT.toDouble(),
                x1 = ANCHOR_MID_LUM_BOT.toDouble(),
                y0 = FLOOR_MIN.toDouble(),
                y1 = FLOOR_MID.toDouble(),
            )
            l <= ANCHOR_SNOW_LUM_BOT -> perceptualInterpolate(
                value = l,
                x0 = ANCHOR_MID_LUM_BOT.toDouble(),
                x1 = ANCHOR_SNOW_LUM_BOT.toDouble(),
                y0 = FLOOR_MID.toDouble(),
                y1 = FLOOR_MAX.toDouble(),
            )
            else -> FLOOR_MAX.toDouble()
        }
        return result.toFloat().coerceIn(FLOOR_MIN, FLOOR_MAX)
    }

    /** 文字与控件区不可关闭的三段渐进保护罩参数。 */
    data class ZoneProtection(
        val zoneTop: Float,
        val zoneMid: Float,
        val zoneBot: Float,
    )

    /**
     * 计算顶栏（0–22%）、中段与底部播控/歌名区（56–100%）渐进深色罩强度。
     * 在精确命中三锚点（雪原 `0.78 / 0.56 / 0.88`）的基础上，对 `zoneBot` 施加解析 WCAG 下限保护，
     * 确保全域 `lumBot ∈ [0, 1]`（含中亮段与纯白）在最低滑杆时 `L_eff <= 0.0522` 恒成立。
     */
    fun computeZoneProtection(
        lumTop: Float,
        lumMean: Float,
        lumBot: Float,
        floorDim: Float = computeFloorDim(lumBot),
    ): ZoneProtection {
        val clampedFloor = floorDim.coerceIn(FLOOR_MIN, FLOOR_MAX).toDouble()

        val lTop = lumTop.coerceIn(0f, 1f).toDouble()
        val zTop = when {
            lTop <= ANCHOR_DARK_LUM_TOP -> ZONE_TOP_DARK.toDouble()
            lTop <= ANCHOR_MID_LUM_TOP -> perceptualInterpolate(
                lTop, ANCHOR_DARK_LUM_TOP.toDouble(), ANCHOR_MID_LUM_TOP.toDouble(),
                ZONE_TOP_DARK.toDouble(), ZONE_TOP_MID.toDouble(),
            )
            lTop <= ANCHOR_SNOW_LUM_TOP -> perceptualInterpolate(
                lTop, ANCHOR_MID_LUM_TOP.toDouble(), ANCHOR_SNOW_LUM_TOP.toDouble(),
                ZONE_TOP_MID.toDouble(), ZONE_TOP_SNOW.toDouble(),
            )
            else -> perceptualInterpolate(
                lTop, ANCHOR_SNOW_LUM_TOP.toDouble(), 1.0,
                ZONE_TOP_SNOW.toDouble(), ZONE_TOP_MAX.toDouble(),
            )
        }.toFloat().coerceIn(ZONE_TOP_DARK, ZONE_TOP_MAX)

        val lMean = lumMean.coerceIn(0f, 1f).toDouble()
        val zMid = when {
            lMean <= ANCHOR_DARK_LUM_MEAN -> ZONE_MID_DARK.toDouble()
            lMean <= ANCHOR_MID_LUM_MEAN -> perceptualInterpolate(
                lMean, ANCHOR_DARK_LUM_MEAN.toDouble(), ANCHOR_MID_LUM_MEAN.toDouble(),
                ZONE_MID_DARK.toDouble(), ZONE_MID_MID.toDouble(),
            )
            lMean <= ANCHOR_SNOW_LUM_MEAN -> perceptualInterpolate(
                lMean, ANCHOR_MID_LUM_MEAN.toDouble(), ANCHOR_SNOW_LUM_MEAN.toDouble(),
                ZONE_MID_MID.toDouble(), ZONE_MID_SNOW.toDouble(),
            )
            else -> perceptualInterpolate(
                lMean, ANCHOR_SNOW_LUM_MEAN.toDouble(), 1.0,
                ZONE_MID_SNOW.toDouble(), ZONE_MID_MAX.toDouble(),
            )
        }.toFloat().coerceIn(ZONE_MID_DARK, ZONE_MID_MAX)

        val lBot = lumBot.coerceIn(0f, 1f).toDouble()
        val baseZoneBot = when {
            lBot <= ANCHOR_DARK_LUM_BOT -> ZONE_BOT_DARK.toDouble()
            lBot <= ANCHOR_MID_LUM_BOT -> perceptualInterpolate(
                lBot, ANCHOR_DARK_LUM_BOT.toDouble(), ANCHOR_MID_LUM_BOT.toDouble(),
                ZONE_BOT_DARK.toDouble(), ZONE_BOT_MID.toDouble(),
            )
            lBot <= ANCHOR_SNOW_LUM_BOT -> perceptualInterpolate(
                lBot, ANCHOR_MID_LUM_BOT.toDouble(), ANCHOR_SNOW_LUM_BOT.toDouble(),
                ZONE_BOT_MID.toDouble(), ZONE_BOT_SNOW.toDouble(),
            )
            else -> ZONE_BOT_SNOW.toDouble()
        }

        // 解析保底：求解 (1 - totalAlpha) * lBot + totalAlpha * DARK_SCRIM_LUMINANCE <= TARGET_MAX_EFFECTIVE_LUMINANCE
        val guardedZoneBot = if (lBot > TARGET_MAX_EFFECTIVE_LUMINANCE) {
            val requiredTotal = (lBot - TARGET_MAX_EFFECTIVE_LUMINANCE) / (lBot - DARK_SCRIM_LUMINANCE)
            val requiredZone = 1.0 - (1.0 - requiredTotal) / (1.0 - clampedFloor)
            max(baseZoneBot, requiredZone)
        } else {
            baseZoneBot
        }.coerceIn(ZONE_BOT_DARK.toDouble(), ZONE_BOT_HARD_CAP.toDouble()).toFloat()

        return ZoneProtection(
            zoneTop = zTop,
            zoneMid = zMid,
            zoneBot = guardedZoneBot,
        )
    }

    /**
     * 滑杆硬锁映射：将用户人工加深量 `manualDimPercent ∈ [0, 100]` 严格映射至 `[alpha_floor, 0.88]`。
     * 拉至最左（`0f`）或负输入即停在 `alpha_floor`，绝不允许低于护栏下限；超上限亦硬锁 `0.88`。
     */
    fun computeEffectiveBaseDim(floorDim: Float, manualDimPercent: Float): Float {
        val safeFloor = floorDim.coerceIn(FLOOR_MIN, FLOOR_MAX)
        val ratio = (manualDimPercent / 100f).coerceIn(0f, 1f)
        return (safeFloor + ratio * (BASE_DIM_MAX - safeFloor)).coerceIn(safeFloor, BASE_DIM_MAX)
    }

    /** 双层遮罩实效合成：`alpha_total = 1 - (1 - alpha_base)(1 - alpha_zone)`。 */
    fun combineScrimAlpha(baseAlpha: Float, zoneAlpha: Float): Float {
        val a = baseAlpha.coerceIn(0f, 1f)
        val b = zoneAlpha.coerceIn(0f, 1f)
        return (1f - (1f - a) * (1f - b)).coerceIn(0f, 1f)
    }

    /** 有效混合底亮度：`L_eff = (1 - alpha_total) * L_bg + alpha_total * L_scrim`。 */
    fun computeEffectiveLuminance(
        backgroundLuminance: Double,
        totalAlpha: Double,
        scrimLuminance: Double = DARK_SCRIM_LUMINANCE,
    ): Double {
        val bg = backgroundLuminance.coerceIn(0.0, 1.0)
        val a = totalAlpha.coerceIn(0.0, 1.0)
        val sc = scrimLuminance.coerceIn(0.0, 1.0)
        return (1.0 - a) * bg + a * sc
    }

    /** WCAG 2.1 对比度公式 `(L_lighter + 0.05) / (L_darker + 0.05)`。 */
    fun contrastRatio(l1: Double, l2: Double): Double {
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    /** 完整护栏评估快照（供渲染层与背景设置页实时对比度回显共用）。 */
    data class GuardrailEvaluation(
        val metrics: LumMetrics,
        val floorDim: Float,
        val baseDim: Float,
        val zoneTop: Float,
        val zoneMid: Float,
        val zoneBot: Float,
        val totalBottomAlpha: Float,
        val effectiveBottomLuminance: Double,
        val contrastInk1: Double,
        val contrastInk2: Double,
        val contrastInk3: Double,
        val isBrightImage: Boolean,
    ) {
        val extraManualPercent: Int
            get() = ((baseDim - floorDim) * 100f).coerceAtLeast(0f).toInt()

        val meetsAllFloors: Boolean
            get() = contrastInk1 >= MIN_CONTRAST_BODY &&
                contrastInk2 >= MIN_CONTRAST_SECONDARY &&
                contrastInk3 >= MIN_CONTRAST_AUXILIARY
    }

    /**
     * 按 [lumMetrics] 与用户人工加深量 [manualDimPercent]（`0..100`）评估当前完整护栏参数与实测对比度。
     * 默认使用精确 sRGB WCAG 2.1 令牌亮度（`#F3F2FC / #BDB7DC / #8D86B4`）；
     * 可通过 [usePrototypeInkConstants] 切换原型对照亮度（`0.903 / 0.495 / 0.258`）做双口径验真。
     */
    fun evaluate(
        lumMetrics: LumMetrics?,
        manualDimPercent: Float,
        usePrototypeInkConstants: Boolean = false,
    ): GuardrailEvaluation {
        val metrics = lumMetrics ?: ConservativeFallbackMetrics
        // 即使历史配置里 floorDim 偏低或异常，仍以当前 lumBot 实时下限做二次保底，严防越界
        val computedFloor = computeFloorDim(metrics.lumBot)
        val effectiveFloor = max(computedFloor, metrics.floorDim.coerceIn(FLOOR_MIN, FLOOR_MAX))
        val baseDim = computeEffectiveBaseDim(effectiveFloor, manualDimPercent)
        val zones = computeZoneProtection(
            lumTop = metrics.lumTop,
            lumMean = metrics.lumMean,
            lumBot = metrics.lumBot,
            floorDim = effectiveFloor,
        )
        val totalBotAlpha = combineScrimAlpha(baseDim, zones.zoneBot)
        val lEff = computeEffectiveLuminance(
            backgroundLuminance = metrics.lumBot.toDouble(),
            totalAlpha = totalBotAlpha.toDouble(),
            scrimLuminance = DARK_SCRIM_LUMINANCE,
        )
        val ink1Lum = if (usePrototypeInkConstants) PROTO_INK1_LUMINANCE else srgbColorLuminance(INK1_ARGB)
        val ink2Lum = if (usePrototypeInkConstants) PROTO_INK2_LUMINANCE else srgbColorLuminance(INK2_ARGB)
        val ink3Lum = if (usePrototypeInkConstants) PROTO_INK3_LUMINANCE else srgbColorLuminance(INK3_ARGB)

        return GuardrailEvaluation(
            metrics = metrics,
            floorDim = effectiveFloor,
            baseDim = baseDim,
            zoneTop = zones.zoneTop,
            zoneMid = zones.zoneMid,
            zoneBot = zones.zoneBot,
            totalBottomAlpha = totalBotAlpha,
            effectiveBottomLuminance = lEff,
            contrastInk1 = contrastRatio(ink1Lum, lEff),
            contrastInk2 = contrastRatio(ink2Lum, lEff),
            contrastInk3 = contrastRatio(ink3Lum, lEff),
            isBrightImage = metrics.lumMean >= 0.45f || effectiveFloor >= 0.42f,
        )
    }

    private fun perceptualInterpolate(
        value: Double,
        x0: Double,
        x1: Double,
        y0: Double,
        y1: Double,
    ): Double {
        if (x1 <= x0) return y1
        val p0 = x0.pow(PERCEPTUAL_GAMMA)
        val p1 = x1.pow(PERCEPTUAL_GAMMA)
        val pv = value.coerceIn(x0, x1).pow(PERCEPTUAL_GAMMA)
        val t = ((pv - p0) / (p1 - p0)).coerceIn(0.0, 1.0)
        return y0 + (y1 - y0) * t
    }
}
