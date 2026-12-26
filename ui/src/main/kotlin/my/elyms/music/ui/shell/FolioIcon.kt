package my.elyms.music.ui.shell

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import my.elyms.music.ui.theme.ElymsIcons
import my.elyms.music.ui.theme.LocalElymsColors

internal enum class Glyph { Compass, Search, Book, History, Refresh, Settings, Back, More, Play, Pause, Next, Queue, Close, Drag }

@Composable
internal fun FolioIcon(
    glyph: Glyph,
    extent: Dp = ElymsIcons.inline,
    color: Color = LocalElymsColors.current.inkPrimary,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.size(extent)) {
        val factor = size.minDimension / ElymsIcons.Viewport
        if (factor <= 0f) return@Canvas
        val stroke = Stroke(ElymsIcons.stroke.toPx() / factor, cap = ElymsIcons.cap, join = ElymsIcons.join)
        val mid = Offset(12f, 12f)
        scale(factor, pivot = Offset.Zero) {
            fun line(x: Float, y: Float, x2: Float, y2: Float) =
                drawLine(color, Offset(x, y), Offset(x2, y2), stroke.width, stroke.cap)
            fun outline(path: Path) = drawPath(path, color, style = stroke)
            when (glyph) {
                Glyph.Compass -> {
                    drawCircle(color, 8.5f, mid, style = stroke)
                    outline(Path().apply {
                        moveTo(15.6f, 8.4f)
                        lineTo(13.6f, 13.6f)
                        lineTo(8.4f, 15.6f)
                        lineTo(10.4f, 10.4f)
                        close()
                    })
                }
                Glyph.Search -> {
                    drawCircle(color, 7f, Offset(11f, 11f), style = stroke)
                    line(16f, 16f, 20f, 20f)
                }
                Glyph.Book -> outline(Path().apply {
                    moveTo(19.5f, 17f)
                    lineTo(7f, 17f)
                    cubicTo(3.7f, 17f, 3.7f, 21.5f, 7f, 21.5f)
                    lineTo(19.5f, 21.5f)
                    lineTo(19.5f, 2.5f)
                    lineTo(7f, 2.5f)
                    cubicTo(5.6f, 2.5f, 4.5f, 3.6f, 4.5f, 5f)
                    lineTo(4.5f, 19f)
                })
                Glyph.History -> {
                    drawCircle(color, 8.5f, mid, style = stroke)
                    line(12f, 7.5f, 12f, 12f)
                    line(12f, 12f, 15.2f, 14f)
                }
                Glyph.Refresh -> {
                    drawArc(color, 0f, 315f, false, Offset(3.5f, 3.5f), Size(17f, 17f), style = stroke)
                    line(20.5f, 3.5f, 20.5f, 9f)
                    line(20.5f, 9f, 15f, 9f)
                }
                Glyph.Settings -> {
                    drawCircle(color, 3f, mid, style = stroke)
                    drawCircle(color, 7.2f, mid, style = stroke)
                    repeat(6) { rotate(it * 60f, mid) { line(12f, 2.8f, 12f, 4.8f) } }
                }
                Glyph.Back, Glyph.More -> rotate(if (glyph == Glyph.Back) 180f else 0f, mid) {
                    line(9f, 6f, 15f, 12f)
                    line(15f, 12f, 9f, 18f)
                }
                Glyph.Play -> {
                    val dx = ElymsIcons.playOffset.toPx() / factor
                    drawPath(Path().apply {
                        moveTo(5f + dx, 3f)
                        lineTo(20f + dx, 12f)
                        lineTo(5f + dx, 21f)
                        close()
                    }, color)
                }
                Glyph.Pause -> {
                    for (x in listOf(5f, 15f)) drawRect(color, Offset(x, 4f), Size(4f, 16f))
                }
                Glyph.Next -> {
                    val triangle = Path().apply {
                        moveTo(5f, 5f)
                        lineTo(16f, 12f)
                        lineTo(5f, 19f)
                        close()
                    }
                    drawPath(triangle, color.copy(alpha = ElymsIcons.TransportFillAlpha))
                    outline(triangle)
                    line(19f, 5f, 19f, 19f)
                }
                Glyph.Close -> {
                    line(6f, 6f, 18f, 18f)
                    line(18f, 6f, 6f, 18f)
                }
                Glyph.Drag -> {
                    line(3f, 9f, 21f, 9f)
                    line(3f, 15f, 21f, 15f)
                }
                Glyph.Queue -> {
                    line(3f, 5f, 20f, 5f)
                    line(3f, 11f, 12f, 11f)
                    line(3f, 17f, 9f, 17f)
                    line(18f, 10f, 18f, 18f)
                    line(18f, 10f, 21f, 11f)
                    drawCircle(color, 2.6f, Offset(16f, 18f))
                }
            }
        }
    }
}
