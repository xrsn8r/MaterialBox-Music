package app.materialbox.music.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

// Drawn for the Apple Music style, whose icons Material doesn't have.

private fun icon(name: String, draw: ImageVector.Builder.() -> Unit) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(draw).build()
private val Solid = SolidColor(Color.Black)

private fun PathBuilder.bubble() {
    moveTo(6f, 3.6f); horizontalLineTo(18f)
    curveTo(19.9f, 3.6f, 21.2f, 4.9f, 21.2f, 6.8f); verticalLineTo(14f)
    curveTo(21.2f, 15.9f, 19.9f, 17.2f, 18f, 17.2f); horizontalLineTo(11.6f)
    lineTo(8f, 20.6f); curveTo(7.6f, 21f, 7f, 20.7f, 7f, 20.2f); verticalLineTo(17.2f); horizontalLineTo(6f)
    curveTo(4.1f, 17.2f, 2.8f, 15.9f, 2.8f, 14f); verticalLineTo(6.8f)
    curveTo(2.8f, 4.9f, 4.1f, 3.6f, 6f, 3.6f); close()
}

private fun PathBuilder.quote(x: Float) {
    moveTo(x, 8f)
    curveTo(x + 1.2f, 8f, x + 1.9f, 8.8f, x + 1.9f, 10f)
    curveTo(x + 1.9f, 11.7f, x + 0.9f, 12.9f, x - 0.7f, 13.3f)
    curveTo(x - 0.3f, 12.7f, x - 0.1f, 12.2f, x, 11.6f)
    curveTo(x - 1.1f, 11.6f, x - 1.8f, 10.8f, x - 1.8f, 9.8f)
    curveTo(x - 1.8f, 8.8f, x - 1.1f, 8f, x, 8f); close()
}

/** A speech bubble with quotation marks. */
internal val QuoteBubble: ImageVector by lazy {
    icon("QuoteBubble") {
        path(stroke = Solid, strokeLineWidth = 1.7f, strokeLineJoin = StrokeJoin.Round) { bubble() }
        path(fill = Solid) { quote(9.7f); quote(14.5f) }
    }
}

/** The same, filled in. */
internal val QuoteBubbleFull: ImageVector by lazy { icon("QuoteBubbleFull") { path(fill = Solid, pathFillType = PathFillType.EvenOdd) { bubble(); quote(9.7f); quote(14.5f) } } }

/** Rings of sound over a small triangle. */
internal val PlayElsewhere: ImageVector by lazy {
    icon("PlayElsewhere") {
        fun ring(r: Float, open: Float) = path(stroke = Solid, strokeLineWidth = 1.6f, strokeLineCap = StrokeCap.Round) {
            // Open at the bottom, where the triangle is.
            val dx = r * kotlin.math.sin(open); val dy = r * kotlin.math.cos(open)
            moveTo(12f - dx, 11.4f + dy); arcTo(r, r, 0f, true, true, 12f + dx, 11.4f + dy)
        }
        ring(8.9f, 0.72f); ring(5.9f, 0.86f); ring(2.9f, 1.15f)
        path(fill = Solid, stroke = Solid, strokeLineWidth = 1f, strokeLineJoin = StrokeJoin.Round) { moveTo(12f, 14.6f); lineTo(16.6f, 20.4f); horizontalLineTo(7.4f); close() }
    }
}
