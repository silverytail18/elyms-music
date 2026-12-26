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

internal enum class Glyph {
    Compass, Search, Book, History, Refresh, Settings, Back, More,
    ChevronDown, Play, Pause, Previous, Next, Repeat, Shuffle, Lyrics, Queue, Close, Drag,
}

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
                Glyph.ChevronDown -> {
                    line(6f, 9.5f, 12f, 15.5f)
                    line(12f, 15.5f, 18f, 9.5f)
                }
                Glyph.Play -> {
                    val dx = ElymsIcons.playOffset.toPx() / factor
                    drawPath(Path().apply {
                        moveTo(6.5f + dx, 4.4f)
                        lineTo(19.5f + dx, 12f)
                        lineTo(6.5f + dx, 19.6f)
                        close()
                    }, color)
                }
                Glyph.Pause -> {
                    for (x in listOf(6f, 14f)) drawRect(color, Offset(x, 4.5f), Size(4f, 15f))
                }
                Glyph.Previous -> {
                    line(6f, 6.5f, 6f, 17.5f)
                    val triangle = Path().apply {
                        moveTo(18f, 7.2f)
                        lineTo(10f, 12f)
                        lineTo(18f, 16.8f)
                        close()
                    }
                    drawPath(triangle, color.copy(alpha = ElymsIcons.TransportFillAlpha))
                    outline(triangle)
                }
                Glyph.Next -> {
                    val triangle = Path().apply {
                        moveTo(6f, 7.2f)
                        lineTo(14f, 12f)
                        lineTo(6f, 16.8f)
                        close()
                    }
                    drawPath(triangle, color.copy(alpha = ElymsIcons.TransportFillAlpha))
                    outline(triangle)
                    line(18f, 6.5f, 18f, 17.5f)
                }
                Glyph.Repeat -> {
                    line(17f, 3f, 20.5f, 6.5f)
                    line(20.5f, 6.5f, 17f, 10f)
                    outline(Path().apply {
                        moveTo(3.5f, 11f)
                        lineTo(3.5f, 10f)
                        cubicTo(3.5f, 8.07f, 5.07f, 6.5f, 7f, 6.5f)
                        lineTo(20.5f, 6.5f)
                    })
                    line(7f, 21f, 3.5f, 17.5f)
                    line(3.5f, 17.5f, 7f, 14f)
                    outline(Path().apply {
                        moveTo(20.5f, 13f)
                        lineTo(20.5f, 14f)
                        cubicTo(20.5f, 15.93f, 18.93f, 17.5f, 17f, 17.5f)
                        lineTo(3.5f, 17.5f)
                    })
                }
                Glyph.Shuffle -> {
                    outline(Path().apply {
                        moveTo(16.5f, 4f)
                        lineTo(20f, 4f)
                        lineTo(20f, 7.5f)
                    })
                    line(4f, 19.5f, 20f, 4f)
                    outline(Path().apply {
                        moveTo(20f, 16.5f)
                        lineTo(20f, 20f)
                        lineTo(16.5f, 20f)
                    })
                    line(14.8f, 14.8f, 20f, 20f)
                    line(4f, 4.5f, 9.2f, 9.7f)
                }
                Glyph.Lyrics -> {
                    line(4f, 7f, 20f, 7f)
                    line(4f, 12f, 16f, 12f)
                    line(4f, 17f, 13f, 17f)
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
                    line(4f, 7f, 16f, 7f)
                    line(4f, 12f, 20f, 12f)
                    line(4f, 17f, 14f, 17f)
                    drawCircle(color, 2f, Offset(19f, 17f), style = stroke)
                }
            }
        }
    }
}
