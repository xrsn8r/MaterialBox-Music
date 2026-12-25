package app.materialbox.music.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Lets the rows of a list be dragged to another place by a handle. */
@Stable
internal class Reorder(private val list: LazyListState, private val scope: CoroutineScope, private val edge: Float, private val onSwap: () -> Unit, private val onMoved: (String, Int) -> Unit) {
    /** The keys of the rows, as they're shown while one is on its way. */
    var order by mutableStateOf(emptyList<String>())
    var held by mutableStateOf<String?>(null); private set
    /** Where the finger has the top of that row. */
    private var top by mutableFloatStateOf(0f)
    private var landing by mutableStateOf(false)

    private fun item(key: Any?): LazyListItemInfo? = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    private fun take(key: String) { val i = item(key) ?: return; if (landing) return; top = i.offset.toFloat(); held = key }

    private fun drag(by: Float) { if (held != null && !landing) top += by }

    private fun drop() {
        val key = held ?: return
        if (landing) return
        landing = true
        scope.launch {
            try {
                // The last bit of a quick movement may not be on screen yet.
                withFrameNanos {}; if (swap()) withFrameNanos {}
                onMoved(key, order.indexOf(key))
                item(key)?.let { animate(top, it.offset.toFloat()) { v, _ -> top = v } }
            } finally { held = null; landing = false }
        }
    }

    /** The held row trades places with the one its middle is over. */
    private fun swap(): Boolean {
        val me = item(held) ?: return false
        val middle = (top + me.size / 2).toInt()
        val over = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key != me.key && it.key in order && middle in it.offset..it.offset + it.size } ?: return false
        val from = order.indexOf(held); val to = order.indexOf(over.key)
        // Already done, only not laid out yet.
        if (to - from != over.index - me.index) return false
        // Otherwise the list would follow its first row to the new place.
        if (list.firstVisibleItemIndex == me.index || list.firstVisibleItemIndex == over.index) list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        order = order.toMutableList().apply { add(to, removeAt(from)) }
        onSwap()
        return true
    }

    /** How far the held row is past the top (below zero) or bottom of the list. */
    private fun past(): Float {
        val me = item(held ?: return 0f) ?: return 0f
        val view = list.layoutInfo
        val above = top - edge; val below = top + me.size + edge - (view.viewportEndOffset - view.afterContentPadding)
        return if (landing) 0f else if (above < 0) above else if (below > 0) below else 0f
    }

    /** Goes along with the finger, and with the list as it catches up. */
    suspend fun follow() = snapshotFlow { if (held == null || landing) null else top to list.layoutInfo }.collect { if (it != null) swap() }

    /** Scrolls on while a row is held at the top or bottom of the list. */
    suspend fun scrollAtEdges() = snapshotFlow { sign(past()) }.collectLatest { way ->
        while (way != 0f) { withFrameNanos {}; if (list.scrollBy((past() / 6).coerceIn(-edge / 3, edge / 3)) == 0f) break }
    }

    @Composable
    fun row(scope: LazyItemScope, key: String): Modifier = with(scope) {
        if (key != held) Modifier.animateItem()
        else Modifier.zIndex(1f).graphicsLayer { translationY = top - (item(key)?.offset ?: return@graphicsLayer) }.background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.large)
    }

    fun handle(key: String): Modifier = Modifier.pointerInput(key) {
        detectVerticalDragGestures({ take(key) }, ::drop, ::drop) { change, by -> change.consume(); drag(by) }
    }
}

@Composable
internal fun rememberReorder(list: LazyListState, keys: List<String>, onMoved: (key: String, to: Int) -> Unit): Reorder {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val moved by rememberUpdatedState(onMoved)
    val edge = with(LocalDensity.current) { 56.dp.toPx() }
    val rows = remember(list) { Reorder(list, scope, edge, { haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) }) { k, to -> moved(k, to) }.also { it.order = keys } }
    LaunchedEffect(keys) { rows.order = keys }
    LaunchedEffect(rows) { launch { rows.follow() }; rows.scrollAtEdges() }
    return rows
}
