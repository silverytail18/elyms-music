package my.elyms.music.ui.player

import android.graphics.Paint
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import my.elyms.music.ui.shell.FolioIcon
import my.elyms.music.ui.shell.Glyph
import my.elyms.music.ui.shell.folioEnabled
import my.elyms.music.ui.theme.ElymsMotion
import my.elyms.music.ui.theme.ElymsSpacing
import my.elyms.music.ui.theme.LocalElymsColors
import my.elyms.music.ui.theme.ShadowLayer

private val OrbTopColor = Color(0xFF2D2A27)
private val OrbBottomColor = Color(0xFF161412)
private val OrbInnerHighlight = Color.White.copy(alpha = 0.24f)

/**
 * 规格 §4.1 曜墨圆盘播放键共用组件，统一播放页（64dp）、歌词页（48dp）与迷你条（36dp）三处材质：
 * - 纵向渐变 `#2D2A27 → #161412` + 顶部 `0.5dp` 24% 白色内折光边 + 双层柔影；
 * - 播放三角沿用 [Glyph.Play] 的 `+1dp` 光学右移；
 * - 按下 `0.94×` + 明度 `1.08×`（140ms），无涟漪扩散；忙碌态保留进度环。
 */
@Composable
internal fun InkPlayOrb(
    size: Dp,
    isPlaying: Boolean,
    isBusy: Boolean,
    enabled: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    touchSize: Dp = size,
    reducedMotion: Boolean = false,
) {
    val colors = LocalElymsColors.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressDuration = if (reducedMotion) 0 else ElymsMotion.T1
    val pressAmount by animateFloatAsState(
        targetValue = if (pressed && enabled) 1f else 0f,
        animationSpec = tween(pressDuration, easing = ElymsMotion.standardFluid),
        label = "曜墨圆盘按下",
    )

    val shadows = remember(size) { orbShadowsFor(size) }
    val playExtent = when {
        size >= 60.dp -> 24.dp
        size >= 44.dp -> 18.dp
        else -> 15.dp
    }
    val pauseExtent = when {
        size >= 60.dp -> 22.dp
        size >= 44.dp -> 16.dp
        else -> 14.dp
    }
    val spinnerSize = when {
        size >= 60.dp -> 22.dp
        size >= 44.dp -> 18.dp
        else -> 16.dp
    }

    Box(
        modifier = modifier
            .size(touchSize)
            .folioEnabled(enabled)
            .semantics { contentDescription = label }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .graphicsLayer {
                    val scale = 1f - 0.06f * pressAmount
                    scaleX = scale
                    scaleY = scale
                }
                .drawWithCache {
                    val radius = this.size.minDimension / 2f
                    val center = Offset(this.size.width / 2f, this.size.height / 2f)
                    val gradient = Brush.linearGradient(
                        colors = listOf(OrbTopColor, OrbBottomColor),
                        start = Offset(this.size.width * 0.2f, 0f),
                        end = Offset(this.size.width * 0.8f, this.size.height),
                    )
                    val edgeWidth = ElymsSpacing.hairline.toPx()
                    val paints = shadows.map { shadow ->
                        Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = OrbBottomColor.toArgb()
                            setShadowLayer(
                                shadow.blur.toPx(),
                                shadow.x.toPx(),
                                shadow.y.toPx(),
                                shadow.color.copy(alpha = shadow.alpha).toArgb(),
                            )
                        }
                    }
                    onDrawBehind {
                        paints.forEachIndexed { index, paint ->
                            val spread = shadows[index].spread.toPx()
                            val r = (radius + spread).coerceAtLeast(1f)
                            drawContext.canvas.nativeCanvas.drawCircle(center.x, center.y, r, paint)
                        }
                        drawCircle(brush = gradient, radius = radius, center = center)
                        // 按下态明度 1.08× 轻提亮（无涟漪扩散）。
                        if (pressAmount > 0f) {
                            drawCircle(
                                color = Color.White.copy(alpha = 0.08f * pressAmount),
                                radius = radius,
                                center = center,
                            )
                        }
                        // 顶部 0.5dp 24% 白色内折光边。
                        val inset = edgeWidth / 2f
                        drawArc(
                            color = OrbInnerHighlight,
                            startAngle = 210f,
                            sweepAngle = 120f,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = Size(this.size.width - edgeWidth, this.size.height - edgeWidth),
                            style = Stroke(width = edgeWidth),
                        )
                    }
                }
                .clip(CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(spinnerSize),
                    color = colors.inkInverse,
                    strokeWidth = 2.dp,
                )
            } else {
                FolioIcon(
                    glyph = if (isPlaying) Glyph.Pause else Glyph.Play,
                    extent = if (isPlaying) pauseExtent else playExtent,
                    color = colors.inkInverse,
                )
            }
        }
    }
}

private fun orbShadowsFor(size: Dp): List<ShadowLayer> = when {
    size >= 60.dp -> listOf(
        ShadowLayer(y = 14.dp, blur = 28.dp, alpha = 0.26f, spread = (-4).dp),
        ShadowLayer(y = 4.dp, blur = 10.dp, alpha = 0.13f),
    )
    size >= 44.dp -> listOf(
        ShadowLayer(y = 10.dp, blur = 22.dp, alpha = 0.24f, spread = (-4).dp),
        ShadowLayer(y = 3.dp, blur = 8.dp, alpha = 0.12f),
    )
    else -> listOf(
        ShadowLayer(y = 6.dp, blur = 14.dp, alpha = 0.20f, spread = (-2).dp),
        ShadowLayer(y = 2.dp, blur = 6.dp, alpha = 0.11f),
    )
}
