package my.elyms.music.ui.theme.astral

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import my.elyms.music.ui.player.isReducedMotionEnabled
import my.elyms.music.ui.theme.AstralPalette
import my.elyms.music.ui.theme.ElymsMotion
import my.elyms.music.ui.theme.LocalAstralPalette
import my.elyms.music.ui.theme.LocalThemeConfig

/** 单瓣有机花瓣轨迹参数（进入「我喜欢」与收藏动作共用统一模型，规格 §3.2 v3 参数）。 */
data class WindPetalConfig(
    val xFraction: Float,
    val startTopDp: Float,
    val widthDp: Float,
    val heightDp: Float,
    val dyDp: Float,
    val liftYDp: Float,
    val windXDp: Float,
    val swayAmpDp: Float,
    val swayCycles: Float,
    val phaseRad: Float,
    val durationMs: Int,
    val delayMs: Int,
    val startRotDeg: Float,
    val rotDeltaDeg: Float,
    val flutterYDeg: Float,
    val flutterXDeg: Float,
    val scaleStart: Float,
    val scaleEnd: Float,
    val peakAlpha: Float,
    val fadeInEnd: Float,
    val fadeOutStart: Float,
    val shapeVariant: Int,
)

/** 某归一化时刻 `t ∈ [0, 1]` 采样出的花瓣几何与透明度帧。 */
data class PetalSampleFrame(
    val xDp: Float,
    val yDp: Float,
    val rotZDeg: Float,
    val rotYDeg: Float,
    val rotXDeg: Float,
    val scale: Float,
    val alpha: Float,
)

/**
 * 规格 §3.2 v3 花瓣特效与星尘微粒集中参数表（纯 Kotlin 常量，供单测锁定）。
 */
object AstralPetalSpec {
    const val WIND_PATH_SEGMENTS = 16
    const val PETAL_ASPECT_RATIO = 1.58f

    const val LIKED_PETAL_COUNT = 7
    val LIKED_STAGGER_MS = listOf(0, 140, 290, 440, 580, 740, 900)
    const val LIKED_FADE_IN_END = 0.18f
    const val LIKED_FADE_OUT_START = 0.64f

    const val FAV_PETAL_COUNT = 6
    const val FAV_STAGGER_STEP_MS = 32
    const val FAV_FADE_IN_END = 0.14f
    const val FAV_FADE_OUT_START = 0.58f
    const val FAV_PEAK_ALPHA = 0.82f

    /**
     * 进入「我喜欢」7 瓣配置（§3.2 v3）：
     * - 4 瓣在上方陪伴头卡内完成淡出（dy 82–96dp）
     * - 3 瓣沿右缘风道（x 78%–93%，dy 144–178dp）避开首行曲名区
     * - 宽 7.8–10.8dp × 高 12.4–17.0dp，单瓣 1680–2340ms，错峰 0/140/290/440/580/740/900ms
     */
    val LikedPetals: List<WindPetalConfig> = listOf(
        WindPetalConfig(0.14f, -6f, 8.6f, 13.8f, 88f, 0f, 22f, 15f, 1.25f, 0.25f, 1740, 0, -18f, 74f, 34f, 20f, 0.90f, 0.96f, 0.72f, LIKED_FADE_IN_END, LIKED_FADE_OUT_START, 0),
        WindPetalConfig(0.80f, -8f, 10.4f, 16.4f, 164f, 0f, 16f, 20f, 1.45f, 1.30f, 2240, 140, 22f, -92f, 34f, 20f, 0.90f, 0.96f, 0.74f, LIKED_FADE_IN_END, LIKED_FADE_OUT_START, 1),
        WindPetalConfig(0.36f, -4f, 8.0f, 12.8f, 82f, 0f, 26f, 14f, 1.20f, 2.35f, 1680, 290, -8f, 68f, 34f, 20f, 0.90f, 0.96f, 0.66f, LIKED_FADE_IN_END, LIKED_FADE_OUT_START, 1),
        WindPetalConfig(0.89f, 4f, 9.6f, 15.2f, 178f, 0f, -18f, 18f, 1.50f, 3.40f, 2340, 440, 14f, 98f, 34f, 20f, 0.90f, 0.96f, 0.70f, LIKED_FADE_IN_END, LIKED_FADE_OUT_START, 0),
        WindPetalConfig(0.60f, -6f, 9.2f, 14.6f, 96f, 0f, 20f, 17f, 1.35f, 4.45f, 1920, 580, -26f, -78f, 34f, 20f, 0.90f, 0.96f, 0.70f, LIKED_FADE_IN_END, LIKED_FADE_OUT_START, 0),
        WindPetalConfig(0.85f, 10f, 7.8f, 12.4f, 144f, 0f, -14f, 16f, 1.30f, 5.50f, 2040, 740, 30f, -84f, 34f, 20f, 0.90f, 0.96f, 0.62f, LIKED_FADE_IN_END, LIKED_FADE_OUT_START, 1),
        WindPetalConfig(0.24f, -2f, 10.8f, 17.0f, 94f, 0f, 28f, 19f, 1.40f, 6.55f, 2120, 900, -12f, 86f, 34f, 20f, 0.90f, 0.96f, 0.68f, LIKED_FADE_IN_END, LIKED_FADE_OUT_START, 0),
    )

    /**
     * 收藏点亮 6 瓣配置（§3.2 v3）：
     * 宽 7.4–10.2dp × 高 11.7–16.1dp（1:1.58），先微扬 12–22dp 再正弦下落 54–102dp，
     * 单瓣 1050–1370ms，32ms 错峰，三段透明包络 0→14% / 14→58%（峰值 0.82）/ 58→100%。
     */
    val FavoritePetals: List<WindPetalConfig> = listOf(
        WindPetalConfig(0.5f, 0f, 8.2f, 8.2f * PETAL_ASPECT_RATIO, 64f, 15f, 26f, 13f, 1.10f, 0.0f, 1120, 0, -12f, 76f, 38f, 22f, 0.68f, 0.88f, FAV_PEAK_ALPHA, FAV_FADE_IN_END, FAV_FADE_OUT_START, 0),
        WindPetalConfig(0.5f, 0f, 9.4f, 9.4f * PETAL_ASPECT_RATIO, 82f, 18f, -30f, 16f, 1.25f, 1.2f, 1260, 32, 16f, -88f, 38f, 22f, 0.68f, 0.88f, FAV_PEAK_ALPHA, FAV_FADE_IN_END, FAV_FADE_OUT_START, 1),
        WindPetalConfig(0.5f, 0f, 7.6f, 7.6f * PETAL_ASPECT_RATIO, 58f, 13f, 38f, 11f, 1.05f, 2.4f, 1080, 64, -8f, 68f, 38f, 22f, 0.68f, 0.88f, FAV_PEAK_ALPHA, FAV_FADE_IN_END, FAV_FADE_OUT_START, 0),
        WindPetalConfig(0.5f, 0f, 10.0f, 10.0f * PETAL_ASPECT_RATIO, 96f, 21f, -22f, 18f, 1.38f, 3.6f, 1340, 96, 18f, -96f, 38f, 22f, 0.68f, 0.88f, FAV_PEAK_ALPHA, FAV_FADE_IN_END, FAV_FADE_OUT_START, 1),
        WindPetalConfig(0.5f, 0f, 8.8f, 8.8f * PETAL_ASPECT_RATIO, 74f, 16f, 18f, 14f, 1.18f, 4.8f, 1190, 128, -16f, 82f, 38f, 22f, 0.68f, 0.88f, FAV_PEAK_ALPHA, FAV_FADE_IN_END, FAV_FADE_OUT_START, 0),
        WindPetalConfig(0.5f, 0f, 7.4f, 7.4f * PETAL_ASPECT_RATIO, 90f, 14f, -36f, 15f, 1.32f, 6.0f, 1310, 160, 10f, -72f, 38f, 22f, 0.68f, 0.88f, FAV_PEAK_ALPHA, FAV_FADE_IN_END, FAV_FADE_OUT_START, 1),
    )

    /** 16 段采样风路插值纯函数（两端保证 alpha == 0，零残影、无落地堆积）。 */
    fun sampleFrame(rawT: Float, cfg: WindPetalConfig): PetalSampleFrame {
        val t = rawT.coerceIn(0f, 1f)
        // 按 16 段分段线性采样与原型关键帧口径完全一致
        val scaled = t * WIND_PATH_SEGMENTS
        val idx0 = scaled.toInt().coerceIn(0, WIND_PATH_SEGMENTS)
        val idx1 = (idx0 + 1).coerceIn(0, WIND_PATH_SEGMENTS)
        val frac = scaled - idx0
        val f0 = evaluateAt(idx0.toFloat() / WIND_PATH_SEGMENTS, cfg)
        if (idx0 == idx1 || frac <= 0f) return f0
        val f1 = evaluateAt(idx1.toFloat() / WIND_PATH_SEGMENTS, cfg)
        return PetalSampleFrame(
            xDp = f0.xDp + (f1.xDp - f0.xDp) * frac,
            yDp = f0.yDp + (f1.yDp - f0.yDp) * frac,
            rotZDeg = f0.rotZDeg + (f1.rotZDeg - f0.rotZDeg) * frac,
            rotYDeg = f0.rotYDeg + (f1.rotYDeg - f0.rotYDeg) * frac,
            rotXDeg = f0.rotXDeg + (f1.rotXDeg - f0.rotXDeg) * frac,
            scale = f0.scale + (f1.scale - f0.scale) * frac,
            alpha = f0.alpha + (f1.alpha - f0.alpha) * frac,
        )
    }

    private fun evaluateAt(t: Float, cfg: WindPetalConfig): PetalSampleFrame {
        val lift = if (cfg.liftYDp > 0f && t < 0.28f) {
            -cfg.liftYDp * sin(((t / 0.28f).coerceAtMost(1f) * PI).toFloat())
        } else {
            0f
        }
        val fallEase = 0.22f * t + 0.78f * (t * t * (3f - 2f * t))
        val y = lift + cfg.dyDp * fallEase

        val sway = cfg.swayAmpDp * sin((t * 2.0 * PI * cfg.swayCycles + cfg.phaseRad).toFloat()) -
            cfg.swayAmpDp * sin(cfg.phaseRad)
        val x = cfg.windXDp * t + sway

        val rotZ = cfg.startRotDeg + cfg.rotDeltaDeg * t +
            12f * sin((t * 2.0 * PI * cfg.swayCycles + cfg.phaseRad).toFloat())
        val rotY = cfg.flutterYDeg * sin((t * 2.0 * PI * 1.6 + cfg.phaseRad).toFloat())
        val rotX = cfg.flutterXDeg * cos((t * 2.0 * PI * 1.6 + cfg.phaseRad * 0.7f).toFloat())
        val sc = cfg.scaleStart + (cfg.scaleEnd - cfg.scaleStart) * t

        val alpha = when {
            t <= 0f || t >= 1f -> 0f
            t < cfg.fadeInEnd -> cfg.peakAlpha * sin(((t / cfg.fadeInEnd) * PI * 0.5).toFloat())
            t > cfg.fadeOutStart -> cfg.peakAlpha * cos((((t - cfg.fadeOutStart) / (1f - cfg.fadeOutStart)) * PI * 0.5).toFloat())
            else -> cfg.peakAlpha
        }.coerceAtLeast(0f)

        return PetalSampleFrame(x, y, rotZ, rotY, rotX, sc, alpha)
    }
}

/** 规格 §3.2 第 5 项：播放页 14 颗近景稀疏星尘固定参数表。 */
data class StardustMoteSpec(
    val xFraction: Float,
    val sizePx: Float,
    val periodMs: Int,
    val phaseOffset: Float,
)

object AstralStardustSpec {
    const val MOTE_COUNT = 14
    const val RISE_DISTANCE_PX = 640f
    const val MAX_PEAK_ALPHA = 0.56f

    val Motes: List<StardustMoteSpec> = listOf(
        StardustMoteSpec(0.08f, 2.2f, 11200, 0.06f),
        StardustMoteSpec(0.15f, 3.1f, 14800, 0.21f),
        StardustMoteSpec(0.22f, 1.9f, 9800, 0.43f),
        StardustMoteSpec(0.29f, 2.7f, 13400, 0.67f),
        StardustMoteSpec(0.36f, 3.4f, 15600, 0.14f),
        StardustMoteSpec(0.43f, 2.0f, 10400, 0.82f),
        StardustMoteSpec(0.50f, 2.9f, 12800, 0.35f),
        StardustMoteSpec(0.57f, 2.4f, 11900, 0.58f),
        StardustMoteSpec(0.64f, 3.6f, 16000, 0.02f),
        StardustMoteSpec(0.71f, 1.8f, 9500, 0.74f),
        StardustMoteSpec(0.78f, 2.6f, 13900, 0.29f),
        StardustMoteSpec(0.84f, 3.2f, 15100, 0.49f),
        StardustMoteSpec(0.89f, 2.1f, 10800, 0.91f),
        StardustMoteSpec(0.94f, 2.8f, 12300, 0.18f),
    )
}

/**
 * 规格 §3.2 有机细长薄瓣矢量绘制（两端收尖、一侧微凹，18×28 视口比例 ≈ 1:1.56 + 细微瓣脉高光）。
 * 严禁使用圆点或方形纸片替代。
 */
internal fun DrawScope.drawOrganicPetal(
    center: Offset,
    widthPx: Float,
    heightPx: Float,
    rotZDeg: Float,
    rotYDeg: Float,
    rotXDeg: Float,
    scaleFactor: Float,
    alpha: Float,
    palette: AstralPalette,
    variant: Int,
) {
    if (alpha <= 0.002f || widthPx <= 0f || heightPx <= 0f) return
    val flipX = cos((rotYDeg * PI / 180.0)).toFloat().coerceIn(-1f, 1f)
    val flipY = cos((rotXDeg * PI / 180.0)).toFloat().coerceIn(-1f, 1f)
    val sx = (widthPx / 18f) * scaleFactor * flipX
    val sy = (heightPx / 28f) * scaleFactor * flipY

    val bodyPath = if (variant % 2 == 0) {
        Path().apply {
            moveTo(9.2f, 0.8f)
            cubicTo(14.6f, 5.4f, 16.6f, 13.2f, 13.4f, 20.6f)
            cubicTo(11.6f, 24.4f, 9.6f, 26.2f, 8.2f, 27.2f)
            cubicTo(6.4f, 24.4f, 5.2f, 20.0f, 6.2f, 15.2f)
            cubicTo(6.8f, 12.2f, 4.4f, 9.2f, 5.4f, 5.8f)
            cubicTo(6.1f, 3.4f, 7.6f, 1.8f, 9.2f, 0.8f)
            close()
        }
    } else {
        Path().apply {
            moveTo(10.4f, 0.8f)
            cubicTo(15.2f, 6.0f, 16.0f, 14.4f, 12.0f, 21.6f)
            cubicTo(10.2f, 24.8f, 8.5f, 26.4f, 7.0f, 27.2f)
            cubicTo(5.8f, 23.6f, 6.2f, 18.8f, 7.8f, 14.4f)
            cubicTo(8.8f, 11.4f, 6.8f, 7.8f, 7.8f, 4.4f)
            cubicTo(8.4f, 2.5f, 9.3f, 1.5f, 10.4f, 0.8f)
            close()
        }
    }
    val veinPath = if (variant % 2 == 0) {
        Path().apply {
            moveTo(9.1f, 4.2f)
            cubicTo(11.4f, 9.5f, 11.2f, 16.8f, 8.5f, 23.8f)
        }
    } else {
        Path().apply {
            moveTo(10.0f, 4.0f)
            cubicTo(11.8f, 10.2f, 10.8f, 17.4f, 7.6f, 23.6f)
        }
    }

    rotate(degrees = rotZDeg, pivot = center) {
        translate(left = center.x, top = center.y) {
            scale(scaleX = sx, scaleY = sy, pivot = Offset.Zero) {
                translate(left = -9f, top = -14f) {
                    drawPath(
                        path = bodyPath,
                        brush = Brush.linearGradient(
                            0.00f to palette.petalGradTop.copy(alpha = 0.96f * alpha),
                            0.52f to palette.petalGradMid.copy(alpha = 0.88f * alpha),
                            1.00f to palette.petalGradBot.copy(alpha = 0.72f * alpha),
                            start = Offset(3.6f, 0f),
                            end = Offset(14.4f, 28f),
                        ),
                    )
                    drawPath(
                        path = veinPath,
                        color = Color(0xFFFFF4FA).copy(alpha = 0.34f * alpha),
                        style = Stroke(width = 0.65f, cap = StrokeCap.Round),
                    )
                }
            }
        }
    }
}

/**
 * 规格 §3.2 进入「我喜欢」单次 7 瓣风吹落瓣覆层：
 * - 挂面板内低层，纯 Canvas 绘制，零 `pointerInput` 触摸拦截；
 * - 播完后立刻自我移出组合树（零残影、无落地堆积）；
 * - 切离面板、关闭 `fx.petal` 或系统减少动态时立即销毁。
 */
@Composable
internal fun LikedPetalFallOverlay(
    triggerToken: Int,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAstralPalette.current ?: return
    val config = LocalThemeConfig.current
    val reduced = isReducedMotionEnabled()
    val allowed = resolveAstralFxPresentation(config, reduced).allowPetalEffects

    var active by remember { mutableStateOf(false) }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    val maxEndMs = remember {
        AstralPetalSpec.LikedPetals.maxOf { it.delayMs + it.durationMs }.toLong()
    }

    LaunchedEffect(triggerToken, allowed) {
        if (!allowed || triggerToken <= 0) {
            active = false
            elapsedMs = 0L
            return@LaunchedEffect
        }
        active = true
        elapsedMs = 0L
        var startNanos = -1L
        while (true) {
            var done = false
            withFrameNanos { frameNanos ->
                if (startNanos < 0L) startNanos = frameNanos
                val ms = (frameNanos - startNanos) / 1_000_000L
                elapsedMs = ms
                if (ms >= maxEndMs) done = true
            }
            if (done) break
        }
        active = false
    }

    if (!active || !allowed) return

    Canvas(modifier = modifier.fillMaxSize().clipToBounds()) {
        val currentMs = elapsedMs
        for (spec in AstralPetalSpec.LikedPetals) {
            val localMs = currentMs - spec.delayMs
            if (localMs < 0L || localMs > spec.durationMs) continue
            val t = localMs.toFloat() / spec.durationMs.toFloat()
            val frame = AstralPetalSpec.sampleFrame(t, spec)
            if (frame.alpha <= 0.002f) continue

            val wPx = spec.widthDp.dp.toPx()
            val hPx = spec.heightDp.dp.toPx()
            val baseX = (size.width * spec.xFraction).coerceIn(4.dp.toPx(), (size.width - 18.dp.toPx()).coerceAtLeast(4.dp.toPx()))
            val baseY = spec.startTopDp.dp.toPx()
            val cx = baseX + frame.xDp.dp.toPx() + wPx * 0.5f
            val cy = baseY + frame.yDp.dp.toPx() + hPx * 0.5f
            drawOrganicPetal(
                center = Offset(cx, cy),
                widthPx = wPx,
                heightPx = hPx,
                rotZDeg = frame.rotZDeg,
                rotYDeg = frame.rotYDeg,
                rotXDeg = frame.rotXDeg,
                scaleFactor = frame.scale,
                alpha = frame.alpha,
                palette = palette,
                variant = spec.shapeVariant,
            )
        }
    }
}

/**
 * 规格 §3.2 收藏点亮单次 6 瓣飘瓣覆层（仅收藏点亮触发，取消收藏不触发；零指针拦截，播完自毁）。
 */
@Composable
internal fun FavoritePetalBurstOverlay(
    triggerToken: Int,
    originFraction: Offset = Offset(0.5f, 0.5f),
    modifier: Modifier = Modifier,
) {
    val palette = LocalAstralPalette.current ?: return
    val config = LocalThemeConfig.current
    val reduced = isReducedMotionEnabled()
    val allowed = resolveAstralFxPresentation(config, reduced).allowPetalEffects

    var active by remember { mutableStateOf(false) }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    val maxEndMs = remember {
        AstralPetalSpec.FavoritePetals.maxOf { it.delayMs + it.durationMs }.toLong()
    }

    LaunchedEffect(triggerToken, allowed) {
        if (!allowed || triggerToken <= 0) {
            active = false
            elapsedMs = 0L
            return@LaunchedEffect
        }
        active = true
        elapsedMs = 0L
        var startNanos = -1L
        while (true) {
            var done = false
            withFrameNanos { frameNanos ->
                if (startNanos < 0L) startNanos = frameNanos
                val ms = (frameNanos - startNanos) / 1_000_000L
                elapsedMs = ms
                if (ms >= maxEndMs) done = true
            }
            if (done) break
        }
        active = false
    }

    if (!active || !allowed) return

    Canvas(modifier = modifier.fillMaxSize()) {
        val currentMs = elapsedMs
        val originX = size.width * originFraction.x
        val originY = size.height * originFraction.y
        for (spec in AstralPetalSpec.FavoritePetals) {
            val localMs = currentMs - spec.delayMs
            if (localMs < 0L || localMs > spec.durationMs) continue
            val t = localMs.toFloat() / spec.durationMs.toFloat()
            val frame = AstralPetalSpec.sampleFrame(t, spec)
            if (frame.alpha <= 0.002f) continue

            drawOrganicPetal(
                center = Offset(originX + frame.xDp.dp.toPx(), originY + frame.yDp.dp.toPx()),
                widthPx = spec.widthDp.dp.toPx(),
                heightPx = spec.heightDp.dp.toPx(),
                rotZDeg = frame.rotZDeg,
                rotYDeg = frame.rotYDeg,
                rotXDeg = frame.rotXDeg,
                scaleFactor = frame.scale,
                alpha = frame.alpha,
                palette = palette,
                variant = spec.shapeVariant,
            )
        }
    }
}

/**
 * 规格 §3.2 第 5 项：播放页 14 颗近景稀疏星尘微粒（1.8–3.6px 青白径向柔点，缓升 640px，
 * 周期 9.5–16s 错相循环，峰值不透明 ≤ 0.56）。
 * 暂停立即定格（保留当前相位不跳回起点）；关闭 `fx.dust` 或 Folio 时完全隐藏。
 */
@Composable
internal fun AstralStardustLayer(
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAstralPalette.current ?: return
    val config = LocalThemeConfig.current
    val reduced = isReducedMotionEnabled()
    val showDust = resolveAstralFxPresentation(config, reduced).showStardust
    if (!showDust) return

    // 手动累加时钟：播放时推进，暂停立即定格当前相位。
    var accumulatedMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(isPlaying, reduced) {
        if (!isPlaying || reduced) return@LaunchedEffect
        var prevNanos = -1L
        while (true) {
            withFrameNanos { frameNanos ->
                if (prevNanos >= 0L) {
                    val deltaMs = ((frameNanos - prevNanos) / 1_000_000L).coerceIn(0L, 100L)
                    accumulatedMs += deltaMs
                }
                prevNanos = frameNanos
            }
        }
    }

    val moteColor = if (palette.isDark) Color(0xEBA4ECF8) else Color(0xCC4882BC)

    Canvas(modifier = modifier.fillMaxSize().clipToBounds()) {
        val elapsed = accumulatedMs
        val risePx = AstralStardustSpec.RISE_DISTANCE_PX.dp.toPx().coerceAtMost(size.height + 24.dp.toPx())
        for (mote in AstralStardustSpec.Motes) {
            val p = ((elapsed.toFloat() / mote.periodMs.toFloat()) + mote.phaseOffset) % 1f
            val alpha = when {
                p < 0.12f -> (p / 0.12f) * AstralStardustSpec.MAX_PEAK_ALPHA
                p < 0.82f -> AstralStardustSpec.MAX_PEAK_ALPHA - ((p - 0.12f) / 0.70f) * (AstralStardustSpec.MAX_PEAK_ALPHA - 0.28f)
                else -> (1f - (p - 0.82f) / 0.18f) * 0.28f
            }.coerceIn(0f, AstralStardustSpec.MAX_PEAK_ALPHA)
            if (alpha <= 0.005f) continue

            val radius = (mote.sizePx * 0.5f).dp.toPx().coerceAtLeast(1.2f)
            val cx = size.width * mote.xFraction + 12.dp.toPx() * p
            val cy = size.height + 8.dp.toPx() - risePx * p
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to moteColor.copy(alpha = alpha),
                    0.70f to moteColor.copy(alpha = 0f),
                    center = Offset(cx, cy),
                    radius = radius * 2.2f,
                ),
                radius = radius * 2.2f,
                center = Offset(cx, cy),
            )
        }
    }
}

/**
 * 规格 §3.2 第 3 项 ②：点迷你条展开播放页，在点击点起单圈 `116dp` 扩至 `1.62×`（`600ms Decel`）
 * 衔接 440ms FLIP；单次事件、不循环；系统减少动态时跳过。
 */
@Composable
internal fun MiniBarExpandRippleOverlay(
    triggerToken: Int,
    tapOrigin: Offset,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAstralPalette.current ?: return
    val reduced = isReducedMotionEnabled()
    val progress = remember { Animatable(1f) }
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(triggerToken, reduced) {
        if (triggerToken <= 0 || reduced) {
            visible = false
            return@LaunchedEffect
        }
        visible = true
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 600, easing = ElymsMotion.emphasizedDecel),
        )
        visible = false
    }

    if (!visible || reduced) return

    Canvas(modifier = modifier.fillMaxSize()) {
        val t = progress.value
        val baseRadius = 58.dp.toPx() // 直径 116dp
        val currentRadius = baseRadius * (0.14f + (1.62f - 0.14f) * t)
        val alpha = (0.95f * (1f - t)).coerceIn(0f, 1f)
        val center = if (tapOrigin == Offset.Unspecified) {
            Offset(size.width * 0.5f, size.height * 0.5f)
        } else {
            tapOrigin
        }
        drawCircle(
            color = palette.gemBright.copy(alpha = 0.72f * alpha),
            radius = currentRadius,
            center = center,
            style = Stroke(width = 1.5.dp.toPx()),
        )
    }
}
