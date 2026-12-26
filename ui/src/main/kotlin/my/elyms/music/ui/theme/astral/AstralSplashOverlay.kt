package my.elyms.music.ui.theme.astral

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import my.elyms.music.ui.player.isReducedMotionEnabled
import my.elyms.music.ui.shell.FolioIcon
import my.elyms.music.ui.shell.Glyph
import my.elyms.music.ui.theme.ElymsMotion
import my.elyms.music.ui.theme.LocalAstralPalette
import my.elyms.music.ui.theme.LocalElymsTypography

/** 规格 §3.2 启动页拨通连接涟漪与五瓣徽记参数表（集中常量）。 */
object AstralSplashSpec {
    const val MAX_HOLD_MS = 2050L
    const val FADE_OUT_MS = 460
    const val RIPPLE_DURATION_MS = 1480
    val RIPPLE_DELAYS_MS = listOf(0L, 280L, 540L)
    const val EMBLEM_PETAL_COUNT = 5
    const val EMBLEM_PETAL_STEP_MS = 120L
    const val EMBLEM_PETAL_DURATION_MS = 880
}

/**
 * 规格 §3.2 / §4.2 / §5.3 启动迎人层（仅溯星澜生效；柔光留声册不渲染）：
 * - 独立径向渐变底（无河图）；
 * - 3 圈同心拨通涟漪（紫/青/粉，延迟 0/280/540ms，单圈 1480ms Emphasized Decel，仅演一次）；
 * - 五瓣徽记逐片亮起（120ms 步进）+ `HairGrad` 核心圆章；
 * - 02 挥手拿手机磨砂画框（尺寸随 §8 三档 118/142/156dp，受三合一从严守卫控制）；
 * - 不阻塞首帧数据加载：数据就绪或约 2.05s 到时即启动淡出（以先到者为准），淡出后彻底移出组合树、零触摸拦截。
 */
@Composable
fun AstralSplashOverlay(
    isDataReady: Boolean,
    onFinished: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val palette = LocalAstralPalette.current ?: return
    val type = LocalElymsTypography.current
    val adaptive = rememberAstralAdaptiveSpec()
    val reduced = isReducedMotionEnabled()
    val allowChibiMotion = rememberAllowChibiMotion()

    var dismissed by remember { mutableStateOf(false) }
    var fadingOut by remember { mutableStateOf(false) }
    val overlayAlpha = remember { Animatable(1f) }

    // 3 圈单次拨通涟漪进度 [0, 1]
    val ring1 = remember { Animatable(0f) }
    val ring2 = remember { Animatable(0f) }
    val ring3 = remember { Animatable(0f) }

    // 五瓣徽记逐片亮起进度 [0, 1]
    val petalAnims = remember { List(AstralSplashSpec.EMBLEM_PETAL_COUNT) { Animatable(0f) } }

    // 单次启动涟漪 + 五瓣徽记动画（减少动态时直接跳过）
    LaunchedEffect(reduced) {
        if (reduced) {
            petalAnims.forEach { it.snapTo(1f) }
            return@LaunchedEffect
        }
        val rings = listOf(ring1, ring2, ring3)
        rings.forEachIndexed { idx, anim ->
            launch {
                val wait = AstralSplashSpec.RIPPLE_DELAYS_MS[idx]
                if (wait > 0L) delay(wait)
                anim.animateTo(
                    1f,
                    tween(AstralSplashSpec.RIPPLE_DURATION_MS, easing = ElymsMotion.emphasizedDecel),
                )
            }
        }
        petalAnims.forEachIndexed { idx, anim ->
            launch {
                val wait = idx * AstralSplashSpec.EMBLEM_PETAL_STEP_MS
                if (wait > 0L) delay(wait)
                anim.animateTo(
                    1f,
                    tween(AstralSplashSpec.EMBLEM_PETAL_DURATION_MS, easing = ElymsMotion.emphasizedDecel),
                )
            }
        }
    }

    // 2.05s 兜底超时或数据就绪（以先到者为准）触发淡出
    LaunchedEffect(Unit) {
        delay(AstralSplashSpec.MAX_HOLD_MS)
        fadingOut = true
    }
    LaunchedEffect(isDataReady) {
        if (isDataReady) {
            fadingOut = true
        }
    }
    LaunchedEffect(fadingOut) {
        if (fadingOut && !dismissed) {
            val fadeMs = if (reduced) 0 else AstralSplashSpec.FADE_OUT_MS
            overlayAlpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(fadeMs, easing = if (reduced) LinearEasing else ElymsMotion.standardFluid),
            )
            dismissed = true
            onFinished()
        }
    }

    if (dismissed) return

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = overlayAlpha.value }
            .drawBehind {
                // 独立径向渐变底（§5.3：无河图）
                val center = Offset(size.width * 0.50f, size.height * 0.28f)
                val radius = maxOf(size.width * 0.96f, size.height * 0.64f)
                val inner = if (palette.isDark) Color(0xFF231F52) else Color(0xFFFFFFFF)
                val outer = if (palette.isDark) palette.sky0 else palette.sky1
                drawRect(outer)
                drawRect(
                    Brush.radialGradient(
                        0f to inner,
                        0.68f to outer,
                        1f to outer,
                        center = center,
                        radius = radius,
                    ),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 拨通涟漪 + 五瓣徽记 + HairGrad 核心圆章（§2.3 焦点 4/4）
            Box(
                modifier = Modifier.size(136.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val maxR = size.minDimension / 2f
                    val ringColors = listOf(
                        Color(0x85A69FF4), // 紫
                        Color(0x9E6CE3D8), // 青
                        Color(0x6BEBA8CE), // 粉
                    )
                    val ringValues = listOf(ring1.value, ring2.value, ring3.value)
                    val strokePx = 1.5.dp.toPx()
                    if (!reduced) {
                        ringValues.forEachIndexed { i, t ->
                            if (t > 0f && t < 1f) {
                                val r = maxR * (0.18f + 0.90f * t)
                                val a = if (t < 0.24f) {
                                    (t / 0.24f) * 0.92f
                                } else {
                                    (1f - (t - 0.24f) / 0.76f) * 0.92f
                                }.coerceIn(0f, 1f)
                                drawCircle(
                                    color = ringColors[i].copy(alpha = ringColors[i].alpha * a),
                                    radius = r,
                                    center = center,
                                    style = Stroke(width = strokePx),
                                )
                            }
                        }
                    }

                    // 五瓣徽记（72° 均分，距离中心 38dp，逐片亮起）
                    val petalW = 14.dp.toPx()
                    val petalH = 22.dp.toPx()
                    val orbit = 38.dp.toPx()
                    val pPath = Path().apply {
                        moveTo(0f, -petalH / 2f)
                        cubicTo(petalW * 0.62f, -petalH * 0.16f, petalW * 0.52f, petalH * 0.34f, 0f, petalH / 2f)
                        cubicTo(-petalW * 0.52f, petalH * 0.34f, -petalW * 0.62f, -petalH * 0.16f, 0f, -petalH / 2f)
                        close()
                    }
                    repeat(AstralSplashSpec.EMBLEM_PETAL_COUNT) { idx ->
                        val p = petalAnims[idx].value
                        val alpha = (0.20f + 0.72f * p).coerceIn(0.20f, 0.96f)
                        rotate(degrees = idx * 72f, pivot = center) {
                            translate(
                                left = center.x,
                                top = center.y - orbit,
                            ) {
                                drawPath(
                                    path = pPath,
                                    brush = Brush.verticalGradient(
                                        listOf(
                                            Color(0xFFF5F2FF).copy(alpha = alpha),
                                            Color(0xFFB8A8EB).copy(alpha = alpha * 0.90f),
                                        ),
                                        startY = -petalH / 2f,
                                        endY = petalH / 2f,
                                    ),
                                )
                            }
                        }
                    }
                }

                // HairGrad 核心圆章
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .drawBehind {
                            drawCircle(
                                brush = palette.hairGrad.toBrush(size),
                                radius = size.minDimension / 2f,
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    FolioIcon(
                        glyph = Glyph.Play,
                        extent = 20.dp,
                        color = if (palette.isDark) Color(0xFF1D1A3B) else palette.inkInverse,
                    )
                }
            }

            // 02 挥手迎人磨砂画框（按 §8 三档 118/142/156dp）
            Chibi02SplashWaving(
                width = adaptive.splash02,
                allowMotion = allowChibiMotion,
            )

            // 应用名 + 副题（HairGrad 严格限定于 §2.3 四处焦点，启动页只给核心徽记）
            Text(
                text = "Elyms Music",
                style = type.lyricActive.copy(
                    fontSize = 22.sp,
                    lineHeight = 30.sp,
                    letterSpacing = 0.02.em,
                ),
                color = palette.ink1,
            )
            Text(
                text = "空想故知 · 溯星澜",
                style = TextStyle(
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    letterSpacing = 0.20.em,
                    color = palette.ink3,
                ),
            )
        }
    }
}
