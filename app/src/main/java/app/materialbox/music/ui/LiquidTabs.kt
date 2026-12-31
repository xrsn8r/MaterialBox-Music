package app.materialbox.music.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val Edge = 4.dp

/** How far from the start the middle of a tab is, in a bar this [wide]. */
internal fun tabMiddle(index: Int, of: Int, wide: Dp): Dp = Edge + (wide - Edge * 2) / of * (index + 0.5f)

/**
 * The tabs, with a drop of glass on the open one. Under a finger the drop swells out of the bar, follows, and
 * magnifies the tab below it, which it opens where it's let go. [source] is the page behind the bar.
 */
@Composable
internal fun LiquidTabs(items: List<DockItem>, selected: Int, onSelect: (Int) -> Unit, source: Backdrop, modifier: Modifier = Modifier) = BoxWithConstraints(modifier) {
    val scope = rememberCoroutineScope(); val haptics = LocalHapticFeedback.current
    val current by rememberUpdatedState(selected); val open by rememberUpdatedState(onSelect)
    val at = remember { Animatable(selected.toFloat()) }; val held = remember { Animatable(0f) }; val size = remember { Animatable(0f) }
    var down by remember { mutableStateOf(false) }
    val last = items.lastIndex
    LaunchedEffect(selected) {
        if (down || at.targetValue == selected.toFloat()) return@LaunchedEffect
        // On its way from one tab to the other it's a drop as well.
        launch { held.animateTo(1f, spring(1f, 1000f)); held.animateTo(0f, spring(1f, 300f)) }
        launch { size.animateTo(1f, spring(0.6f, 400f)); size.animateTo(0f, spring(0.55f, 250f)) }
        at.animateTo(selected.toFloat(), spring(0.8f, 420f))
    }
    val each = (maxWidth - Edge * 2) / items.size
    @Composable fun row(tint: Color, modifier: Modifier, tab: (Int) -> Modifier) = Row(modifier.fillMaxSize().padding(Edge)) {
        items.forEachIndexed { i, item ->
            Column(tab(i).width(each).fillMaxHeight(), Arrangement.Center, Alignment.CenterHorizontally) {
                Icon(item.selectedIcon, null, Modifier.size(26.dp), tint = tint)
                Text(item.label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = tint)
            }
        }
    }
    row(Color.White, Modifier.pointerInput(items.size) {
        val wide = (this.size.width - Edge.toPx() * 2) / items.size
        fun under(x: Float) = ((x - Edge.toPx()) / wide - 0.5f).coerceIn(0f, last.toFloat())
        awaitEachGesture {
            val first = awaitFirstDown(); first.consume(); down = true
            var near = current; var x = first.position.x; var up = false
            fun follow() {
                val to = under(x); if (to.roundToInt() != near) { near = to.roundToInt(); haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }
                scope.launch { at.animateTo(to, spring(1f, 900f)) }
            }
            scope.launch { held.animateTo(1f, spring(1f, 1000f)) }; scope.launch { size.animateTo(1f, spring(0.55f, 300f)) }
            // A tap on a tab brings the drop to its middle, and a drag brings it to the finger.
            near = under(x).roundToInt(); scope.launch { at.animateTo(near.toFloat(), spring(0.8f, 420f)) }
            try {
                while (true) {
                    val e = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: break
                    if (!e.pressed) { up = !e.isConsumed; e.consume(); break }
                    if (kotlin.math.abs(e.position.x - x) > 0f && kotlin.math.abs(e.position.x - first.position.x) > viewConfiguration.touchSlop) { x = e.position.x; follow() }
                    e.consume()
                }
            } finally {
                down = false; val to = if (up) near else current
                scope.launch { at.animateTo(to.toFloat(), spring(0.8f, 420f)) }
                scope.launch { held.animateTo(0f, spring(1f, 260f)) }; scope.launch { size.animateTo(0f, spring(0.5f, 240f)) }
                if (up) open(near)
            }
        }
    }) { i -> Modifier.semantics(mergeDescendants = true) { role = Role.Tab; this.selected = i == selected; contentDescription = items[i].label; onClick { open(i); true } } }

    // What the drop shows: the bar and its tabs once more, a little larger.
    val chosen = rememberLiquidSource(); val glass = bends
    if (glass) Box(Modifier.fillMaxSize().liquidSource(chosen, hidden = true, ground = null).clearAndSetSemantics {}) {
        Box(Modifier.fillMaxSize().liquid(source, shadow = false))
        row(Color.White, Modifier) { Modifier.graphicsLayer { val s = 1f + 0.16f * held.value; scaleX = s; scaleY = s } }
    }
    val both = remember(source, chosen) { Both(source, chosen) { at.value; held.value; size.value } }
    val drop = Modifier.padding(Edge).offset { IntOffset((at.value * each.toPx()).roundToInt(), 0) }
    if (!glass) Box(drop.width(each).fillMaxHeight().pane(Capsule, Color.White.copy(alpha = 0.14f)))
    else Box(drop.drawBackdrop(
        both, { Capsule },
        effects = { val h = held.value.coerceIn(0f, 1f); lens(9.dp.toPx() * h, 8.dp.toPx() * h, chromaticAberration = true) },
        highlight = { Highlight.Default.copy(width = 1.dp, alpha = (0.35f + 0.65f * held.value).coerceIn(0f, 1f)) },
        shadow = { Shadow(radius = 16.dp, color = Color.Black.copy(alpha = 0.3f), alpha = held.value.coerceIn(0f, 1f)) },
        innerShadow = { InnerShadow(radius = 8.dp, alpha = held.value.coerceIn(0f, 1f)) },
        layerBlock = {
            // It has no size until it has been laid out.
            if (!(this.size.minDimension > 0f)) return@drawBackdrop
            // The faster it goes, the longer and flatter it gets.
            val v = (at.velocity / 14f).coerceIn(-0.2f, 0.2f); val by = 27.dp.toPx() * size.value
            scaleX = (1f + by / this.size.width) / (1f - kotlin.math.abs(v) * 0.75f); scaleY = (1f + by / this.size.height) * (1f - kotlin.math.abs(v) * 0.4f)
        },
        onDrawSurface = { drawRect(Color.White.copy(alpha = 0.13f - 0.06f * held.value.coerceIn(0f, 1f))) },
    ).width(each).fillMaxHeight())
}
