package app.materialbox.music.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Parts of a page side by side in one bar of glass. The light patch slides to the one that's chosen, and the bar scrolls when they don't all fit. */
@Composable
internal fun <T> GlassSegments(all: List<Pair<T, String>>, chosen: T, modifier: Modifier = Modifier, onChoose: (T) -> Unit) {
    val scroll = rememberScrollState(); val places = remember { mutableStateMapOf<T, Pair<Float, Float>>() }
    val at = places[chosen]
    val move = spring<Float>(0.8f, 420f)
    // Nothing slides in before the places are known.
    val x = if (at == null) null else animateFloatAsState(at.first, move, label = "x"); val wide = if (at == null) null else animateFloatAsState(at.second, move, label = "width")
    LaunchedEffect(at, scroll.maxValue, scroll.viewportSize) { if (at != null) scroll.animateScrollTo((at.first + at.second / 2 - scroll.viewportSize / 2).toInt().coerceIn(0, scroll.maxValue)) }
    Box(modifier.fillMaxWidth().height(52.dp).clearGlass(CircleShape).clip(CircleShape)) {
        Row(
            Modifier.horizontalScroll(scroll).selectableGroup().padding(horizontal = 4.dp).drawBehind {
                if (x != null && wide != null) drawRoundRect(Color.White.copy(alpha = 0.17f), Offset(x.value, 4.dp.toPx()), Size(wide.value, size.height - 8.dp.toPx()), CornerRadius(size.height))
            },
        ) {
            all.forEach { (it, label) ->
                val on = it == chosen
                val ink by animateColorAsState(if (on) Color.White else MaterialTheme.colorScheme.onSurfaceVariant, label = "ink")
                Box(
                    Modifier.height(52.dp).onPlaced { c -> places[it] = c.positionInParent().x to c.size.width.toFloat() }
                        .clickable(remember { MutableInteractionSource() }, null, role = Role.Tab) { onChoose(it) }.semantics { selected = on }.padding(horizontal = 19.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(label, style = MaterialTheme.typography.titleSmall, color = ink, maxLines = 1) }
            }
        }
    }
}
