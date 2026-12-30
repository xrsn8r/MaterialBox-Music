package app.materialbox.music.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.materialbox.music.data.AppStyle

/** A small drawing of the app in each style to choose from. */
@Composable
internal fun AppStylePicker(chosen: AppStyle?, onChoose: (AppStyle) -> Unit) = Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).selectableGroup(), Arrangement.spacedBy(12.dp)) {
    val scheme = MaterialTheme.colorScheme
    AppStyle.entries.forEach { s ->
        val on = s == chosen; val shape = RoundedCornerShape(16.dp)
        Column(Modifier.weight(1f).widthIn(max = 150.dp).clip(shape).selectable(on, role = Role.RadioButton) { onChoose(s) }.padding(3.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            Canvas(Modifier.fillMaxWidth().aspectRatio(0.72f).border(if (on) 2.dp else 1.dp, if (on) scheme.primary else scheme.outlineVariant, shape).clip(shape)) { if (s == AppStyle.GLASS) glass() else material() }
            Text(s.label, style = MaterialTheme.typography.labelMedium, color = if (on) scheme.primary else scheme.onSurfaceVariant)
        }
    }
}

private fun DrawScope.box(x: Float, y: Float, w: Float, h: Float, color: Color, corner: Float = 0.5f) = drawRoundRect(color, Offset(x * size.width, y * size.height), Size(w * size.width, h * size.height), CornerRadius(corner * minOf(w * size.width, h * size.height)))

private fun DrawScope.material() {
    drawRect(Brush.verticalGradient(listOf(Color(0xFFB5533C), Color(0xFF3A1B22), Color(0xFF17101A))))
    box(0.08f, 0.40f, 0.62f, 0.08f, Color.White, 0.3f)
    box(0.08f, 0.52f, 0.5f, 0.09f, Color.White)
    listOf(0.08f, 0.40f, 0.72f).forEach { box(it, 0.66f, 0.28f, 0.14f, Color.White.copy(alpha = 0.2f), 0.2f) }
    box(0.06f, 0.83f, 0.88f, 0.13f, Color(0xFF1B1B1F)); box(0.10f, 0.855f, 0.18f, 0.08f, Color.White)
}

private fun DrawScope.glass() {
    drawRect(Color.Black)
    box(0.08f, 0.08f, 0.46f, 0.055f, Color.White, 0.3f); box(0.68f, 0.07f, 0.25f, 0.075f, Color(0xFF242427))
    box(0.08f, 0.18f, 0.2f, 0.055f, Color.White); listOf(0.31f, 0.54f).forEach { box(it, 0.18f, 0.2f, 0.055f, Color(0xFF242427)) }
    listOf(0.08f to Color(0xFF8E5BD0), 0.50f to Color(0xFFD0703E)).forEach { (x, c) -> box(x, 0.29f, 0.38f, 0.28f, c, 0.08f); box(x, 0.60f, 0.26f, 0.025f, Color.White.copy(alpha = 0.8f)) }
    listOf(0.68f to Color(0xFF3E8ED0), 0.80f to Color(0xFFC94F6D)).forEach { (y, c) -> box(0.08f, y, 0.13f, 0.09f, c, 0.12f); box(0.25f, y + 0.02f, 0.4f, 0.025f, Color.White.copy(alpha = 0.8f)) }
    fun pane(x: Float, w: Float) {
        box(x, 0.84f, w, 0.12f, Color(0xFF1C1C1F).copy(alpha = 0.86f))
        drawRoundRect(Color.White.copy(alpha = 0.3f), Offset(x * size.width, 0.84f * size.height), Size(w * size.width, 0.12f * size.height), CornerRadius(0.06f * size.height), Stroke(1.dp.toPx()))
    }
    pane(0.06f, 0.68f); pane(0.78f, 0.16f); box(0.08f, 0.855f, 0.32f, 0.09f, Color.White.copy(alpha = 0.18f))
}
