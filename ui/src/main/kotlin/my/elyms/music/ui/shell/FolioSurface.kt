package my.elyms.music.ui.shell

import android.graphics.Paint
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import my.elyms.music.ui.theme.*

/** 只录制底页。两个岛在各自的背景层重放同一帧，文字、控件和边线始终清晰。 */
internal class Backdrop(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)
}

internal val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

@Composable
internal fun rememberBackdrop(): Backdrop? {
    if (Build.VERSION.SDK_INT < 31) return null
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

internal fun Modifier.recordPage(backdrop: Backdrop?): Modifier {
    if (backdrop == null) return this
    return onGloballyPositioned { backdrop.origin = it.positionInRoot() }.drawWithContent {
        backdrop.layer.record { this@drawWithContent.drawContent() }
        drawLayer(backdrop.layer)
    }
}

@Composable
private fun FrostedBackground(backdrop: Backdrop, blur: Dp, modifier: Modifier) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(modifier.onGloballyPositioned { origin = it.positionInRoot() }
        .graphicsLayer { renderEffect = BlurEffect(blur.toPx(), blur.toPx(), TileMode.Clamp) }
        .drawWithContent {
            val delta = backdrop.origin - origin
            translate(delta.x, delta.y) { drawLayer(backdrop.layer) }
        })
}

@Composable
internal fun FolioSurface(
    modifier: Modifier = Modifier,
    radius: Dp = ElymsRadius.card,
    floating: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalElymsColors.current
    val astral = LocalAstralPalette.current
    val level = remember(colors, astral, floating) {
        if (floating) ElymsElevation.level2For(colors, astral)
        else ElymsElevation.level1For(colors, astral)
    }
    val useBlur = floating || astral != null
    val backdrop = if (useBlur) LocalBackdrop.current else null
    val surface = when {
        floating && backdrop == null -> (astral?.surfaceSolid ?: colors.surfaceElevated).copy(alpha = 0.96f)
        astral != null && backdrop == null -> astral.surfaceSolid.copy(alpha = if (astral.isDark) 0.90f else 0.94f)
        else -> level.surface
    }
    Box(modifier.paperEdges(level, radius).clip(RoundedCornerShape(radius))) {
        if (backdrop != null && level.blur > 0.dp) FrostedBackground(backdrop, level.blur, Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(surface))
        content()
    }
}

/**
 * 队列毛砂底部抽屉表面（§3.7 / §6.4）：
 * - 顶部 26dp 双圆角；
 * - API 31+ 对 `LocalBackdrop` 执行 26dp 模糊并叠 `SurfaceSheet` + `0.5dp HairlineRim` + 顶缘高光 + Level 4 上向双影；
 * - API 29–30 自动降级为高不透明实体表面 + 完整上向双影 + 顶缘高光 + `0.5dp HairlineRim`。
 */
@Composable
internal fun FolioSheetSurface(
    modifier: Modifier = Modifier,
    topRadius: Dp = ElymsRadius.sheet,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalElymsColors.current
    val astral = LocalAstralPalette.current
    val level = remember(colors, astral) {
        ElymsElevation.level4For(colors, astral)
    }
    val backdrop = LocalBackdrop.current
    val surface = if (backdrop == null) {
        (astral?.surfaceSolid ?: colors.surfaceElevated).copy(alpha = 0.96f)
    } else {
        level.surface
    }
    val shape = RoundedCornerShape(topStart = topRadius, topEnd = topRadius)
    Box(
        modifier
            .sheetEdges(level, topRadius)
            .clip(shape),
    ) {
        if (backdrop != null) FrostedBackground(backdrop, level.blur, Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(surface))
        content()
    }
}

private fun Modifier.sheetEdges(
    level: ElevationLevel,
    topRadius: Dp,
) = drawWithCache {
    val r = minOf(topRadius.toPx(), size.minDimension / 2f)
    val bleed = level.shadows.maxOfOrNull { (it.blur * 2 + abs(it.y.value).dp).toPx() } ?: 0f
    val bounds = Rect(0f, 0f, size.width, size.height)
    val roundRect = RoundRect(
        rect = bounds,
        topLeft = CornerRadius(r, r),
        topRight = CornerRadius(r, r),
        bottomRight = CornerRadius.Zero,
        bottomLeft = CornerRadius.Zero,
    )
    val outline = Path().apply { addRoundRect(roundRect) }
    val paints = level.shadows.map { shadow ->
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            setShadowLayer(
                shadow.blur.toPx(),
                shadow.x.toPx(),
                shadow.y.toPx(),
                shadow.color.copy(alpha = shadow.alpha).toArgb(),
            )
        }
    }
    val edge = level.edgeWidth.toPx()
    onDrawWithContent {
        clipRect(-bleed, -bleed, size.width + bleed, size.height) {
            clipPath(outline, ClipOp.Difference) {
                paints.forEachIndexed { index, paint ->
                    val spread = level.shadows[index].spread.toPx()
                    drawContext.canvas.nativeCanvas.drawRoundRect(
                        bounds.left - spread,
                        bounds.top - spread,
                        bounds.right + spread,
                        bounds.bottom + r,
                        r,
                        r,
                        paint,
                    )
                }
            }
        }
        drawContent()
        if (level.rim != Color.Transparent) drawPath(outline, level.rim, style = Stroke(edge))
        drawLine(level.highlight, Offset(r, edge / 2f), Offset(size.width - r, edge / 2f), edge)
    }
}

// 列表行只绘制各自高度内的组卡侧影，首尾另保留圆角和上下影，避免相邻行叠影。
internal fun Modifier.paperEdges(
    level: ElevationLevel,
    radius: Dp,
    first: Boolean = true,
    last: Boolean = true,
) = drawWithCache {
    val r = minOf(radius.toPx(), size.minDimension / 2)
    val bleed = level.shadows.maxOf { (it.blur * 2 + it.y).toPx() }
    val bounds = Rect(0f, if (first) 0f else -bleed - r, size.width,
        if (last) size.height else size.height + bleed + r)
    val outline = Path().apply { addRoundRect(RoundRect(bounds, CornerRadius(r))) }
    val paints = level.shadows.map { shadow ->
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            setShadowLayer(shadow.blur.toPx(), shadow.x.toPx(), shadow.y.toPx(),
                shadow.color.copy(alpha = shadow.alpha).toArgb())
        }
    }
    val edge = level.edgeWidth.toPx()
    onDrawWithContent {
        // 排除纸面本身，避免玻璃叠黑。API 29 起硬件 Canvas 支持几何图形的阴影层。
        clipRect(-bleed, if (first) -bleed else 0f, size.width + bleed,
            if (last) size.height + bleed else size.height) {
            clipPath(outline, ClipOp.Difference) {
                paints.forEachIndexed { index, paint ->
                    val spread = level.shadows[index].spread.toPx()
                    drawContext.canvas.nativeCanvas.drawRoundRect(bounds.left - spread, bounds.top - spread,
                        bounds.right + spread, bounds.bottom + spread, r, r, paint)
                }
            }
        }
        drawContent()
        if (level.rim != Color.Transparent) drawPath(outline, level.rim, style = Stroke(edge))
        if (first) drawLine(level.highlight, Offset(r, edge / 2), Offset(size.width - r, edge / 2), edge)
    }
}
