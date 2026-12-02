package com.pintagrama.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pintagrama.core.model.NoteType

private fun vector(name: String, pathData: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        addPath(PathParser().parsePathString(pathData).toNodes(), fill = SolidColor(Color.Black))
    }.build()

object AppIcons {
    val Undo = vector("Undo", "M12.5,8c-2.65,0 -5.05,0.99 -6.9,2.6L2,7v9h9l-3.62,-3.62c1.39,-1.16 3.16,-1.88 5.12,-1.88 3.54,0 6.55,2.31 7.6,5.5l2.37,-0.78C21.08,11.03 17.15,8 12.5,8z")
    val Redo = vector("Redo", "M18.4,10.6C16.55,8.99 14.15,8 11.5,8c-4.65,0 -8.58,3.03 -9.96,7.22L3.9,16c1.05,-3.19 4.05,-5.5 7.6,-5.5 1.95,0 3.73,0.72 5.12,1.88L13,16h9V7l-3.6,3.6z")
    val Stop = vector("Stop", "M6,6h12v12H6z")
}

/** Note value icon drawn with vector shapes so it stays crisp at any size. */
@Composable
fun NoteGlyph(type: NoteType, modifier: Modifier = Modifier, size: Dp = 26.dp, color: Color = LocalContentColor.current) {
    Canvas(modifier.size(size)) {
        val u = this.size.minDimension / 24f
        fun head(cx: Float, cy: Float, rx: Float, ry: Float, filled: Boolean) {
            rotate(-20f, Offset(cx * u, cy * u)) {
                if (filled) {
                    drawOval(color, Offset((cx - rx) * u, (cy - ry) * u), Size(2 * rx * u, 2 * ry * u))
                } else {
                    drawOval(color, Offset((cx - rx) * u, (cy - ry) * u), Size(2 * rx * u, 2 * ry * u), style = Stroke(2f * u))
                }
            }
        }
        fun stem(x: Float, y1: Float, y2: Float) =
            drawLine(color, Offset(x * u, y1 * u), Offset(x * u, y2 * u), strokeWidth = 2f * u, cap = StrokeCap.Butt)
        when (type) {
            NoteType.WHOLE -> {
                drawOval(color, Offset(5f * u, 7.6f * u), Size(14f * u, 8.8f * u), style = Stroke(2f * u))
            }
            NoteType.HALF -> { head(9.5f, 17f, 4.8f, 3.3f, false); stem(14f, 16.2f, 3.5f) }
            NoteType.QUARTER -> { head(9.5f, 17f, 4.8f, 3.3f, true); stem(14f, 16.2f, 3.5f) }
            NoteType.EIGHTH -> {
                head(8.5f, 17f, 4.6f, 3.2f, true); stem(13f, 16.2f, 3.5f)
                flag(this, u, color, 13f, 3.5f)
            }
            NoteType.SIXTEENTH -> {
                head(8.5f, 18f, 4.4f, 3f, true); stem(13f, 17.2f, 3f)
                flag(this, u, color, 13f, 3f)
                flag(this, u, color, 13f, 8.5f)
            }
        }
    }
}

private fun flag(scope: DrawScope, u: Float, color: Color, x: Float, y: Float) {
    val p = Path().apply {
        moveTo(x * u, y * u)
        cubicTo((x) * u, (y + 4.5f) * u, (x + 6f) * u, (y + 4.5f) * u, (x + 5f) * u, (y + 9.5f) * u)
    }
    scope.drawPath(p, color, style = Stroke(1.9f * u, cap = StrokeCap.Round))
}

@Composable
fun DotGlyph(modifier: Modifier = Modifier, color: Color = LocalContentColor.current) {
    Canvas(modifier.size(26.dp)) { drawCircle(color, radius = 3.4f * size.minDimension / 24f) }
}

@Composable
fun RestGlyph(modifier: Modifier = Modifier, color: Color = LocalContentColor.current) {
    Canvas(modifier.size(26.dp)) {
        val u = size.minDimension / 24f
        val p = Path().apply {
            moveTo(9f * u, 3.5f * u); lineTo(15f * u, 9f * u); lineTo(10f * u, 13.5f * u); lineTo(15.5f * u, 18.5f * u)
            cubicTo(12.9f * u, 17.9f * u, 11.1f * u, 19f * u, 12.3f * u, 21.5f * u)
        }
        drawPath(p, color, style = Stroke(2.2f * u, cap = StrokeCap.Round))
    }
}
