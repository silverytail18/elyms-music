package my.elyms.music.ui.theme.astral

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import androidx.compose.runtime.rememberCoroutineScope
import my.elyms.music.ui.theme.LocalAstralPalette
import my.elyms.music.ui.theme.LocalElymsColors

/**
 * 会话级本地花瓣收藏状态（不触碰 E2–E7 已冻结 Port 契约，仅驱动溯星澜单瓣收藏点亮、6 瓣飘瓣与 01 小跳响应）。
 */
internal class AstralSessionFavorites {
    private val map = mutableStateMapOf<Long, Boolean>()

    fun isFavorited(trackId: Long, defaultValue: Boolean = false): Boolean =
        map[trackId] ?: defaultValue

    /** 切换收藏态，返回切换后的最新值（`true` 表示本次为点亮收藏）。 */
    fun toggle(trackId: Long, defaultValue: Boolean = false): Boolean {
        val next = !isFavorited(trackId, defaultValue)
        map[trackId] = next
        return next
    }
}

internal val LocalAstralSessionFavorites = compositionLocalOf { AstralSessionFavorites() }

/**
 * 规格 §3.1 章节标题 `7dp` 微瓣前缀（仅溯星澜启用）。
 */
@Composable
internal fun AstralMicroPetalPrefix(
    size: Dp = 7.dp,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAstralPalette.current ?: return
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        rotate(degrees = 45f, pivot = Offset(w / 2f, h / 2f)) {
            val path = Path().apply {
                moveTo(w * 0.15f, h * 0.15f)
                cubicTo(w * 0.85f, h * 0.05f, w * 0.95f, h * 0.15f, w * 0.85f, h * 0.85f)
                cubicTo(w * 0.15f, h * 0.95f, w * 0.05f, h * 0.85f, w * 0.15f, h * 0.15f)
                close()
            }
            drawPath(
                path = path,
                brush = Brush.linearGradient(listOf(palette.petalGradTop, palette.petal)),
            )
        }
    }
}

/**
 * 规格 §3.1 歌词活动行左侧 `8dp` 粉紫瓣标（仅溯星澜启用）。
 */
@Composable
internal fun AstralLyricsPetalMarker(
    modifier: Modifier = Modifier,
) {
    val palette = LocalAstralPalette.current ?: return
    Canvas(modifier.size(8.dp)) {
        val w = size.width
        val h = size.height
        val center = Offset(w / 2f, h / 2f)
        drawCircle(
            brush = Brush.radialGradient(
                0f to palette.petal.copy(alpha = 0.55f),
                1f to Color.Transparent,
                center = center,
                radius = w * 1.1f,
            ),
            radius = w * 1.1f,
            center = center,
        )
        rotate(degrees = 45f, pivot = center) {
            val path = Path().apply {
                moveTo(w * 0.12f, h * 0.12f)
                cubicTo(w * 0.86f, h * 0.04f, w * 0.96f, h * 0.14f, w * 0.88f, h * 0.88f)
                cubicTo(w * 0.14f, h * 0.96f, w * 0.04f, h * 0.86f, w * 0.12f, h * 0.12f)
                close()
            }
            drawPath(
                path = path,
                brush = Brush.linearGradient(listOf(Color(0xFFF5CBE4), Color(0xFFC797DB))),
            )
        }
    }
}

/**
 * 规格 §3.1 `7dp` 列表收尾四角星 / `8dp` 队列序号微标（仅溯星澜启用）。
 */
@Composable
internal fun AstralFourPointStarIcon(
    size: Dp,
    color: Color = LocalAstralPalette.current?.accentMain ?: LocalElymsColors.current.inkTertiary,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.size(size)) {
        val r = this.size.minDimension / 2f
        drawFourPointStar(
            center = Offset(this.size.width / 2f, this.size.height / 2f),
            outerRadius = r,
            innerRadius = r * 0.24f,
            color = color,
        )
    }
}

/**
 * 规格 §3.1 45° 菱形青宝石三面律动（仅溯星澜替换原三柱律动；暂停态立即收敛）。
 */
@Composable
internal fun AstralGemRhythm(
    playing: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAstralPalette.current ?: return
    val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]
    val phase = if (playing && scale?.scaleFactor != 0f) {
        rememberInfiniteTransition(label = "青宝石律动").animateFloat(
            initialValue = 0f,
            targetValue = 940f,
            animationSpec = infiniteRepeatable(tween(940, easing = LinearEasing)),
            label = "三面相位",
        )
    } else {
        null
    }

    Canvas(modifier.size(width = 21.dp, height = 11.dp)) {
        val gemSize = 4.5.dp.toPx()
        val gap = 3.5.dp.toPx()
        val cy = size.height / 2f
        repeat(3) { index ->
            val delay = when (index) {
                0 -> 0f
                1 -> 220f
                else -> 460f
            }
            val wave = phase?.let { (1f - cos((it.value - delay) * 2f * Math.PI.toFloat() / 940f)) / 2f }
            val factor = if (wave != null) 0.54f + (1.12f - 0.54f) * wave else 0.50f
            val cx = gemSize * 0.6f + index * (gemSize + gap)
            val center = Offset(cx, cy)

            if (playing) {
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to palette.gemBright.copy(alpha = 0.52f * factor),
                        1f to Color.Transparent,
                        center = center,
                        radius = gemSize * 1.15f,
                    ),
                    radius = gemSize * 1.15f,
                    center = center,
                )
            }
            rotate(degrees = 45f, pivot = center) {
                scale(scaleX = factor, scaleY = factor, pivot = center) {
                    val alpha = if (playing) 1f else 0.60f
                    drawRoundRect(
                        brush = Brush.linearGradient(
                            0.0f to Color(0xFFA9FAF1).copy(alpha = alpha),
                            0.58f to palette.gem.copy(alpha = alpha),
                            1.0f to Color(0xFF218C86).copy(alpha = alpha),
                            start = Offset(cx - gemSize / 2f, cy - gemSize / 2f),
                            end = Offset(cx + gemSize / 2f, cy + gemSize / 2f),
                        ),
                        topLeft = Offset(cx - gemSize / 2f, cy - gemSize / 2f),
                        size = Size(gemSize, gemSize),
                        cornerRadius = CornerRadius(1.2.dp.toPx(), 1.2.dp.toPx()),
                    )
                }
            }
        }
    }
}

/**
 * 规格 §3.1 单瓣花瓣收藏键（**禁用爱心图标**，仅溯星澜启用）。
 * 点亮时回调 `onToggle(true)` 触发 6 瓣飘瓣与 01 陪伴角单次小跳；取消收藏不飘瓣。
 */
@Composable
internal fun AstralPetalFavoriteButton(
    favorited: Boolean,
    onToggle: (nowFavorited: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    touchSize: Dp = 32.dp,
    iconSize: Dp = 18.dp,
) {
    val palette = LocalAstralPalette.current ?: return
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(touchSize)
            .clip(CircleShape)
            .semantics { contentDescription = if (favorited) "取消花瓣收藏" else "花瓣收藏" }
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = { onToggle(!favorited) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(iconSize)) {
            val sx = size.width / 18f
            val sy = size.height / 28f
            val path = Path().apply {
                moveTo(9.2f * sx, 1.5f * sy)
                cubicTo(14.8f * sx, 6.0f * sy, 16.4f * sx, 13.6f * sy, 13.2f * sx, 20.8f * sy)
                cubicTo(11.4f * sx, 24.4f * sy, 9.6f * sx, 26.0f * sy, 8.2f * sx, 26.8f * sy)
                cubicTo(6.4f * sx, 24.2f * sy, 5.2f * sx, 19.8f * sy, 6.2f * sx, 15.2f * sy)
                cubicTo(6.8f * sx, 12.2f * sy, 4.4f * sx, 9.2f * sy, 5.4f * sx, 5.8f * sy)
                cubicTo(6.1f * sx, 3.6f * sy, 7.6f * sx, 2.2f * sy, 9.2f * sx, 1.5f * sy)
                close()
            }
            if (favorited) {
                drawPath(
                    path = path,
                    brush = Brush.linearGradient(
                        0.0f to palette.petalGradTop,
                        0.52f to palette.petalGradMid,
                        1.0f to palette.petalGradBot,
                    ),
                )
            } else {
                drawPath(
                    path = path,
                    color = palette.ink3,
                    style = Stroke(width = 1.65.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }
    }
}

/**
 * 规格 §2.3 `HairGrad` 焦点 #3：播放页封面 `1dp` 顺形发丝流光边（取代冲突圆环，暂停收敛至 0.36）。
 */
@Composable
internal fun AstralCoverSheenRim(
    cornerRadius: Dp,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAstralPalette.current ?: return
    val opacity = if (isPlaying) 0.85f else 0.36f
    Canvas(modifier) {
        val stroke = 1.dp.toPx()
        val inset = stroke / 2f
        val r = (cornerRadius.toPx() - inset).coerceAtLeast(0f)
        drawRoundRect(
            brush = palette.hairGrad.toBrush(size),
            topLeft = Offset(inset, inset),
            size = Size(size.width - stroke, size.height - stroke),
            cornerRadius = CornerRadius(r, r),
            alpha = opacity,
            style = Stroke(width = stroke),
        )
    }
}
