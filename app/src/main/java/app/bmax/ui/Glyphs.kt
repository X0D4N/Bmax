package app.bmax.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.bmax.core.Modality

/** Bmax's own icon set, drawn on a 24-unit grid with a single stroke weight. */
enum class Glyph {
    Back, Forward, Download, Check, Close, Mic, Stop, Aperture, Image, Play, Copy, Sliders,
    Library, Spark, Anywhere, Text, Vision, Sound, Ink, Action, Trash, Plus, Swap, Flow, Share;

    companion object {
        fun of(m: Modality) = when (m) {
            Modality.TEXT -> Text; Modality.VISION -> Vision; Modality.SOUND -> Sound
            Modality.INK -> Ink; Modality.ACTION -> Action
        }
    }
}

@Composable
fun Icon(glyph: Glyph, tint: Color, modifier: Modifier = Modifier, size: Dp = 22.dp, weight: Float = 1.7f) {
    Canvas(modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val st = Stroke(width = weight * u * (24f / 22f), cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun p(vararg pts: Pair<Float, Float>, close: Boolean = false) = Path().apply {
            pts.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * u, y * u) else lineTo(x * u, y * u) }
            if (close) close()
        }
        fun line(vararg pts: Pair<Float, Float>) = drawPath(p(*pts), tint, style = st)
        fun o(x: Float, y: Float) = Offset(x * u, y * u)
        draw(glyph, u, st, tint, ::line, ::o)
    }
}

private fun DrawScope.draw(
    g: Glyph, u: Float, st: Stroke, c: Color,
    line: (Array<out Pair<Float, Float>>) -> Unit,
    o: (Float, Float) -> Offset,
) {
    fun l(vararg pts: Pair<Float, Float>) = line(pts)
    when (g) {
        Glyph.Back -> { l(19f to 12f, 5f to 12f); l(11f to 6f, 5f to 12f, 11f to 18f) }
        Glyph.Forward -> { l(5f to 12f, 19f to 12f); l(13f to 6f, 19f to 12f, 13f to 18f) }
        Glyph.Download -> { l(12f to 4f, 12f to 15f); l(7f to 10.5f, 12f to 15.5f, 17f to 10.5f); l(5f to 19.5f, 19f to 19.5f) }
        Glyph.Check -> l(5f to 12.5f, 10f to 17.5f, 19f to 7f)
        Glyph.Close -> { l(6f to 6f, 18f to 18f); l(18f to 6f, 6f to 18f) }
        Glyph.Mic -> {
            drawRoundRect(c, o(9f, 3.5f), Size(6f * u, 11f * u), CornerRadius(3f * u), style = st)
            drawArc(c, 0f, 180f, false, o(5.5f, 6f), Size(13f * u, 11.5f * u), style = st)
            l(12f to 17.5f, 12f to 20.5f)
        }
        Glyph.Stop -> drawRoundRect(c, o(6.5f, 6.5f), Size(11f * u, 11f * u), CornerRadius(2.5f * u))
        Glyph.Aperture -> {
            drawCircle(c, 8.5f * u, o(12f, 12f), style = st)
            drawCircle(c, 3.2f * u, o(12f, 12f), style = st)
            l(12f to 3.5f, 12f to 8.8f)
        }
        Glyph.Image -> {
            drawRoundRect(c, o(3.5f, 5f), Size(17f * u, 14f * u), CornerRadius(2.5f * u), style = st)
            l(3.8f to 16.5f, 9f to 11.5f, 14f to 16f, 16.5f to 13.5f, 20.2f to 17f)
            drawCircle(c, 1.4f * u, o(15.5f, 9f))
        }
        Glyph.Play -> l(8f to 5.5f, 18.5f to 12f, 8f to 18.5f, 8f to 5.5f)
        Glyph.Copy -> {
            drawRoundRect(c, o(8.5f, 8.5f), Size(11f * u, 11f * u), CornerRadius(2f * u), style = st)
            l(15.5f to 5.5f, 15.5f to 4.5f, 4.5f to 4.5f, 4.5f to 15.5f, 5.5f to 15.5f)
        }
        Glyph.Sliders -> {
            l(4f to 8f, 20f to 8f); l(4f to 16f, 20f to 16f)
            drawCircle(c, 2.2f * u, o(9f, 8f)); drawCircle(c, 2.2f * u, o(15f, 16f))
        }
        Glyph.Library -> { l(4f to 6f, 20f to 6f); l(4f to 12f, 20f to 12f); l(4f to 18f, 13f to 18f) }
        Glyph.Spark -> {
            l(12f to 3.5f, 13.6f to 10.4f, 20.5f to 12f, 13.6f to 13.6f, 12f to 20.5f, 10.4f to 13.6f, 3.5f to 12f, 10.4f to 10.4f, 12f to 3.5f)
        }
        Glyph.Anywhere -> {
            drawCircle(c, 2f * u, o(12f, 12f))
            drawArc(c, 200f, 140f, false, o(6f, 6f), Size(12f * u, 12f * u), style = st)
            drawArc(c, 20f, 140f, false, o(6f, 6f), Size(12f * u, 12f * u), style = st)
            drawArc(c, 210f, 120f, false, o(2.5f, 2.5f), Size(19f * u, 19f * u), style = st)
            drawArc(c, 30f, 120f, false, o(2.5f, 2.5f), Size(19f * u, 19f * u), style = st)
        }
        Glyph.Text -> { l(5f to 7f, 19f to 7f); l(5f to 12f, 19f to 12f); l(5f to 17f, 13f to 17f) }
        Glyph.Vision -> { drawCircle(c, 7.5f * u, o(12f, 12f), style = st); drawCircle(c, 2.4f * u, o(12f, 12f)) }
        Glyph.Sound -> { l(5f to 10f, 5f to 14f); l(9f to 6f, 9f to 18f); l(13f to 8.5f, 13f to 15.5f); l(17f to 4.5f, 17f to 19.5f); l(21f to 10.5f, 21f to 13.5f) }
        Glyph.Ink -> drawPath(Path().apply {
            moveTo(4f * u, 16f * u)
            cubicTo(7f * u, 4f * u, 11f * u, 4f * u, 12f * u, 12f * u)
            cubicTo(13f * u, 20f * u, 17f * u, 20f * u, 20f * u, 8f * u)
        }, c, style = st)
        Glyph.Action -> { l(6f to 18f, 18f to 6f); l(9f to 6f, 18f to 6f, 18f to 15f) }
        Glyph.Trash -> { l(4.5f to 7f, 19.5f to 7f); l(9.5f to 7f, 9.5f to 4.5f, 14.5f to 4.5f, 14.5f to 7f); l(6.5f to 7f, 7.5f to 19.5f, 16.5f to 19.5f, 17.5f to 7f) }
        Glyph.Plus -> { l(12f to 5f, 12f to 19f); l(5f to 12f, 19f to 12f) }
        Glyph.Flow -> { // three models, chained
            drawCircle(c, 2.6f * u, o(5.5f, 7f), style = st)
            drawCircle(c, 2.6f * u, o(18.5f, 7f), style = st)
            drawCircle(c, 2.6f * u, o(12f, 17.5f))
            l(8.1f to 7f, 15.9f to 7f); l(17.2f to 9.3f, 13.4f to 15.2f)
        }
        Glyph.Share -> {
            l(12f to 14.5f, 12f to 3.5f); l(7.5f to 8f, 12f to 3.5f, 16.5f to 8f)
            l(8f to 11f, 5f to 11f, 5f to 20f, 19f to 20f, 19f to 11f, 16f to 11f)
        }
        Glyph.Swap -> { l(5f to 9f, 18f to 9f); l(14f to 5f, 18f to 9f, 14f to 13f); l(19f to 15f, 6f to 15f); l(10f to 11f, 6f to 15f, 10f to 19f) }
    }
}
