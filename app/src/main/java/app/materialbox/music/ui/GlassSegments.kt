package app.materialbox.music.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private val Tall = 52.dp
private val Side = 4.dp

/**
 * Parts of a page side by side in one bar of glass, with a light patch on the open one. Under a finger the patch becomes
 * a drop of glass that swells out of the bar, follows, and opens the part where it's let go. The bar scrolls along when
 * they don't all fit.
 */
@Composable
internal fun <T> GlassSegments(all: List<Pair<T, String>>, chosen: T, modifier: Modifier = Modifier, onChoose: (T) -> Unit) {
    val scope = rememberCoroutineScope(); val haptics = LocalHapticFeedback.current; val density = LocalDensity.current
    val current by rememberUpdatedState(chosen); val choose by rememberUpdatedState(onChoose)
    val scroll = rememberScrollState(); val places = remember { mutableStateMapOf<T, Pair<Float, Float>>() }
    // The patch, from the start of the whole row. Null until the places are known, so it doesn't slide in from nowhere.
    var middle by remember { mutableStateOf<Animatable<Float, AnimationVector1D>?>(null) }; val wide = remember { Animatable(0f) }
    val held = remember { Animatable(0f) }; val size = remember { Animatable(0f) }
    var down by remember { mutableStateOf(false) }; var finger by remember { mutableFloatStateOf(0f) }

    fun under(x: Float): T = places.minBy { (_, p) -> maxOf(p.first - x, x - p.first - p.second, 0f) }.key
    fun swell(on: Boolean) {
        scope.launch { held.animateTo(if (on) 1f else 0f, spring(1f, if (on) 1000f else 260f)) }
        scope.launch { size.animateTo(if (on) 1f else 0f, spring(if (on) 0.55f else 0.5f, if (on) 300f else 240f)) }
    }
    val at = places[chosen]
    LaunchedEffect(at, down) {
        if (at == null || down) return@LaunchedEffect
        val to = at.first + at.second / 2; val m = middle
        if (m == null) { middle = Animatable(to); wide.snapTo(at.second) }
        else { launch { wide.animateTo(at.second, spring(0.8f, 420f)) }; m.animateTo(to, spring(0.8f, 420f)) }
    }
    LaunchedEffect(at, down, scroll.maxValue, scroll.viewportSize) { if (at != null && !down) scroll.animateScrollTo((at.first + at.second / 2 - scroll.viewportSize / 2).toInt().coerceIn(0, scroll.maxValue), spring(1f, 420f)) }
    // Held near an end, the bar moves on below the finger.
    LaunchedEffect(down) {
        val edge = with(density) { 44.dp.toPx() }; val most = with(density) { 420.dp.toPx() }
        var last = withFrameNanos { it }
        while (down) withFrameNanos { t ->
            val s = (t - last) / 1e9f; last = t; val x = finger; val end = scroll.viewportSize
            val push = if (x < edge) x / edge - 1 else if (x > end - edge) 1 - (end - x) / edge else 0f
            if (push != 0f) scroll.dispatchRawDelta(push.coerceIn(-1f, 1f) * most * s)
        }
    }
    // It follows the finger, and is as wide as the parts it's between.
    LaunchedEffect(down) {
        if (!down) return@LaunchedEffect
        var near = under(finger + scroll.value)
        snapshotFlow { finger + scroll.value }.collect { x ->
            val first = places[all.first().first] ?: return@collect; val end = places[all.last().first] ?: return@collect
            val to = x.coerceIn(first.first + first.second / 2, end.first + end.second / 2)
            val now = under(x); if (now != near) { near = now; haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }
            launch { middle?.animateTo(to, spring(1f, 900f)) }; launch { places[now]?.let { wide.animateTo(it.second, spring(0.9f, 380f)) } }
        }
    }

    @Composable fun label(text: String, on: Boolean, part: Modifier, grown: Boolean) {
        val ink by animateColorAsState(if (on) Color.White else MaterialTheme.colorScheme.onSurfaceVariant, label = "ink")
        Box(part.height(Tall).padding(horizontal = 19.dp), contentAlignment = Alignment.Center) {
            Text(text, if (grown) Modifier.graphicsLayer { val s = 1f + 0.12f * held.value; scaleX = s; scaleY = s } else Modifier, style = MaterialTheme.typography.titleSmall, color = ink, maxLines = 1)
        }
    }
    val source = rememberLiquidSource(); val glass = bends
    Box(modifier.fillMaxWidth().height(Tall).pointerInput(Unit) {
        awaitEachGesture {
            val first = awaitFirstDown(); val slop = viewConfiguration.touchSlop
            fun changes(e: androidx.compose.ui.input.pointer.PointerEvent) = e.changes.firstOrNull { it.id == first.id }
            // A tap, a drag along the bar, a finger that stays, or the page being scrolled.
            var tapped = false; var gone = false; var there = first.position
            withTimeoutOrNull(140) {
                while (true) {
                    val c = changes(awaitPointerEvent()); if (c == null || c.isConsumed) { gone = true; break }
                    there = c.position; val by = c.position - first.position
                    if (!c.pressed) { c.consume(); tapped = true; break }
                    if (abs(by.y) > slop && abs(by.y) > abs(by.x)) { gone = true; break }
                    if (abs(by.x) > slop) { c.consume(); break }
                }
            }
            if (gone || places.isEmpty()) return@awaitEachGesture
            if (tapped) {
                val to = under(there.x + scroll.value)
                if (to != current) { scope.launch { held.animateTo(1f, spring(1f, 1000f)); held.animateTo(0f, spring(1f, 300f)) }; scope.launch { size.animateTo(1f, spring(0.6f, 400f)); size.animateTo(0f, spring(0.55f, 250f)) }; choose(to) }
                return@awaitEachGesture
            }
            finger = there.x; down = true; swell(true); var up = false
            try {
                while (true) {
                    val c = changes(awaitPointerEvent()) ?: break
                    if (c.isConsumed) break
                    c.consume(); if (!c.pressed) { up = true; break }
                    finger = c.position.x
                }
            } finally {
                down = false; swell(false)
                if (up) under(finger + scroll.value).let { if (it != current) choose(it) }
            }
        }
    }) {
        Box(Modifier.fillMaxSize().clearGlass(Capsule).clip(Capsule)) {
            if (!glass) middle?.let { m -> Box(Modifier.padding(vertical = Side).offset { IntOffset((m.value - wide.value / 2 - scroll.value).roundToInt(), 0) }.width(with(density) { wide.value.toDp() }).fillMaxHeight().background(Color.White.copy(alpha = 0.17f), Capsule)) }
            Row(Modifier.horizontalScroll(scroll, enabled = false).selectableGroup().padding(horizontal = Side)) {
                all.forEach { (it, text) ->
                    label(text, it == chosen, Modifier.onPlaced { c -> places[it] = c.positionInParent().x + with(density) { Side.toPx() } to c.size.width.toFloat() }
                        .semantics(mergeDescendants = true) { role = Role.Tab; selected = it == chosen; onClick { choose(it); true } }, false)
                }
            }
        }
        if (!glass) return@Box
        // What the drop shows: the bar and its parts once more, a little larger.
        Box(Modifier.fillMaxSize().liquidSource(source, hidden = true).clearAndSetSemantics {}) {
            Box(Modifier.fillMaxSize().pane(Capsule).clip(Capsule)) {
                Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).graphicsLayer { translationX = -scroll.value.toFloat() }.padding(horizontal = Side)) { all.forEach { (it, text) -> label(text, it == chosen, Modifier, true) } }
            }
        }
        val m = middle ?: return@Box
        Box(Modifier.padding(vertical = Side).offset { IntOffset((m.value - wide.value / 2 - scroll.value).roundToInt(), 0) }.drawBackdrop(
            source, { Capsule },
            effects = { val h = held.value.coerceIn(0f, 1f); lens(14.dp.toPx() * h, 20.dp.toPx() * h, chromaticAberration = true) },
            highlight = { Highlight.Default.copy(width = 1.dp, alpha = held.value.coerceIn(0f, 1f)) },
            shadow = { Shadow(radius = 16.dp, color = Color.Black.copy(alpha = 0.3f), alpha = held.value.coerceIn(0f, 1f)) },
            innerShadow = { InnerShadow(radius = 8.dp, alpha = held.value.coerceIn(0f, 1f)) },
            layerBlock = {
                // It has no size until it has been laid out.
                if (!(this.size.minDimension > 0f)) return@drawBackdrop
                val v = (m.velocity / 9000f).coerceIn(-0.2f, 0.2f); val by = 20.dp.toPx() * size.value
                scaleX = (1f + by / this.size.width) / (1f - abs(v) * 0.6f); scaleY = (1f + by / this.size.height) * (1f - abs(v) * 0.4f)
            },
            onDrawSurface = { drawRect(Color.White.copy(alpha = 0.17f - 0.08f * held.value.coerceIn(0f, 1f))) },
        ).width(with(density) { wide.value.toDp() }).fillMaxHeight())
    }
}
