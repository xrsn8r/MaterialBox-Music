package app.materialbox.music.ui

import app.materialbox.common.Reorder
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch

/** A few rows that can be dragged to another place by a handle. Inside a page that scrolls; for long lists there's [Reorder]. */
@Composable
internal fun DragColumn(keys: List<String>, gap: Dp, onMoved: (key: String, to: Int) -> Unit, row: @Composable (key: String, handle: Modifier) -> Unit) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val between = with(LocalDensity.current) { gap.toPx() }
    val moved by rememberUpdatedState(onMoved)
    /** A dropped row shows in its new place right away, before it's saved. */
    var order by remember(keys) { mutableStateOf(keys) }
    val now by rememberUpdatedState(order)
    val heights = remember { mutableStateMapOf<String, Int>() }
    var held by remember { mutableStateOf<String?>(null) }
    var target by remember { mutableStateOf(0) }
    var by by remember { mutableFloatStateOf(0f) }
    var landing by remember { mutableStateOf(false) }
    fun height(key: String) = (heights[key] ?: 0) + between
    /** How far the held row travels to get to [place]. */
    fun way(key: String, place: Int): Float {
        val from = now.indexOf(key)
        return if (place > from) now.subList(from + 1, place + 1).sumOf { height(it).toDouble() }.toFloat() else -now.subList(place, from).sumOf { height(it).toDouble() }.toFloat()
    }
    fun drop() {
        val key = held ?: return
        if (landing) return
        landing = true
        scope.launch {
            try {
                animate(by, way(key, target)) { v, _ -> by = v }
                if (key in now && target != now.indexOf(key)) { order = (now - key).toMutableList().apply { add(target, key) }; moved(key, target) }
            } finally { held = null; landing = false }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        order.forEachIndexed { i, key ->
            key(key) {
                val from = order.indexOf(held)
                val aside by animateFloatAsState(when {
                    held == null || key == held -> 0f
                    i in (from + 1)..target -> -height(held!!)
                    i in target until from -> height(held!!)
                    else -> 0f
                })
                fun shift(to: Int): Boolean { if (to !in order.indices) return false; moved(key, to); return true }
                Box(
                    Modifier.zIndex(if (key == held) 1f else 0f).onSizeChanged { heights[key] = it.height }
                        .graphicsLayer { translationY = if (held == null) 0f else if (key == held) by else aside }
                        .then(if (key == held) Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.medium) else Modifier)
                        .semantics { customActions = listOf(CustomAccessibilityAction("Move up") { shift(i - 1) }, CustomAccessibilityAction("Move down") { shift(i + 1) }) },
                ) {
                    row(key, Modifier.pointerInput(key) {
                        detectVerticalDragGestures({ if (held == null) { held = key; target = now.indexOf(key); by = 0f } }, ::drop, ::drop) { change, dy ->
                            change.consume()
                            if (held != key || landing) return@detectVerticalDragGestures
                            by = (by + dy).coerceIn(way(key, 0), way(key, now.lastIndex))
                            val near = now.indices.minBy { kotlin.math.abs(way(key, it) - by) }
                            if (near != target) { target = near; haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) }
                        }
                    })
                }
            }
        }
    }
}
