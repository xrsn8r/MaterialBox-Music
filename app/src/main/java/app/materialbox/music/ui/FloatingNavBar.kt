package app.materialbox.music.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.animation.animateColorAsState
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState

data class NavBarItem(val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

/** Height of the bar's controls; screens pad their content by this plus margins. */
val NavBarControlHeight = 64.dp

/** Side margin of the bar, and the gap between its pieces. */
val NavBarSideMargin = 16.dp
val NavBarGap = 12.dp

/**
 * Space a mini-player gets beside the compact bar (Apple Music style): from the left edge past
 * the single tab button, and from the right edge past the search button.
 */
val NavBarCompactInset = NavBarSideMargin + NavBarControlHeight + NavBarGap

/**
 * Duet-style floating navigation: a pill of icon tabs and a separate round search button,
 * both frosted with Haze blur on Android 16+ (a translucent surface on older versions).
 */
@Composable
fun FloatingNavBar(
    items: List<NavBarItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    searchSelected: Boolean,
    onSearch: () -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    /** Scrolled down: the tabs shrink to one button for the current tab, leaving room in the middle. */
    compact: Boolean = false,
    onExpand: () -> Unit = {},
    /** The tab open before Search. The compact button leads back to it, as Search has its own button. */
    lastIndex: Int = 0,
) {
    val p by animateFloatAsState(if (compact) 1f else 0f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "compact")
    BoxWithConstraints(modifier.navigationBarsPadding().padding(horizontal = NavBarSideMargin, vertical = 12.dp)) {
    val fullPill = maxWidth - NavBarControlHeight - NavBarGap
    val pillW = fullPill + (NavBarControlHeight - fullPill) * p
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(pillW)) {
            if (p < 1f) SwipeablePill(items, selectedIndex, onSelect, hazeState, Modifier.fillMaxWidth().graphicsLayer { alpha = (1f - p * 2f).coerceIn(0f, 1f) })
            if (p > 0f) {
                val current = items.getOrNull(selectedIndex)
                val last = items[lastIndex]
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(NavBarControlHeight)
                        .graphicsLayer { alpha = (p * 2f - 1f).coerceIn(0f, 1f) }
                        .frosted(hazeState)
                        .padding(6.dp)
                        .clip(CircleShape)
                        .background(if (current != null) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .clickable(role = Role.Button) { if (current != null) onExpand() else onSelect(lastIndex) }
                        .semantics { contentDescription = if (current != null) "Show tabs" else last.label },
                    contentAlignment = Alignment.Center,
                ) {
                    if (current != null) Icon(current.selectedIcon, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                    else Icon(last.icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.weight(1f))

        val searchBg by animateColorAsState(
            if (searchSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
            MaterialTheme.motionScheme.defaultEffectsSpec(),
            label = "search",
        )
        Box(
            Modifier
                .size(NavBarControlHeight)
                .frosted(hazeState)
                .padding(6.dp)
                .clip(CircleShape)
                .background(searchBg)
                .clickable(role = Role.Tab, onClick = onSearch)
                .semantics { contentDescription = "Search"; selected = searchSelected },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (searchSelected) Icons.Rounded.Search else Icons.Outlined.Search,
                contentDescription = null,
                tint = if (searchSelected) MaterialTheme.colorScheme.onSecondaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    }
}

/**
 * The tab pill. One highlight slides between tabs. Dragging along the pill makes the highlight
 * follow the finger continuously (with a tick at each tab); on release it snaps to the nearest
 * tab and opens it. Taps work as usual.
 */
@Composable
private fun SwipeablePill(
    items: List<NavBarItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val count = items.size
    // The gesture handler outlives recompositions, so it must read the latest values.
    val currentSelected by rememberUpdatedState(selectedIndex)
    val currentOnSelect by rememberUpdatedState(onSelect)

    var dragging by remember { mutableStateOf(false) }
    var hoverIndex by remember { mutableIntStateOf(selectedIndex) }
    val indicatorX = remember { Animatable(0f) }
    var tabWidthPx by remember { mutableFloatStateOf(0f) }
    val spatial = MaterialTheme.motionScheme.fastSpatialSpec<Float>()

    // Follow the selected tab when not dragging (tab changes, first layout).
    LaunchedEffect(selectedIndex, tabWidthPx) {
        if (!dragging && tabWidthPx > 0f && selectedIndex >= 0) {
            hoverIndex = selectedIndex
            if (indicatorX.value == 0f && selectedIndex > 0) indicatorX.snapTo(selectedIndex * tabWidthPx)
            else indicatorX.animateTo(selectedIndex * tabWidthPx, spatial)
        }
    }

    val shown = if (dragging) hoverIndex else selectedIndex
    val indicatorAlpha by animateFloatAsState(if (shown >= 0) 1f else 0f, label = "indicatorAlpha")

    BoxWithConstraints(
        modifier
            .height(NavBarControlHeight)
            .frosted(hazeState)
            .padding(6.dp)
            .pointerInput(count) {
                val tabW = size.width.toFloat() / count
                fun indexAt(x: Float) = (x / tabW).toInt().coerceIn(0, count - 1)
                fun follow(x: Float) {
                    val i = indexAt(x)
                    if (i != hoverIndex) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    hoverIndex = i
                    scope.launch { indicatorX.snapTo((x - tabW / 2).coerceIn(0f, tabW * (count - 1))) }
                }
                fun release() {
                    dragging = false
                    val target = hoverIndex
                    scope.launch { indicatorX.animateTo(target * tabW, spatial) }
                    if (target != currentSelected) currentOnSelect(target)
                }
                detectHorizontalDragGestures(
                    onDragStart = { dragging = true; follow(it.x) },
                    onDragEnd = { release() },
                    onDragCancel = { release() },
                ) { change, _ ->
                    change.consume()
                    follow(change.position.x)
                }
            },
    ) {
        val tabWidth = maxWidth / count
        val density = LocalDensity.current
        SideEffect { tabWidthPx = with(density) { tabWidth.toPx() } }
        Box(
            Modifier
                .offset { IntOffset(indicatorX.value.roundToInt(), 0) }
                .width(tabWidth)
                .fillMaxHeight()
                .graphicsLayer { alpha = indicatorAlpha }
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondaryContainer)
        )
        Row(Modifier.fillMaxSize()) {
            items.forEachIndexed { index, item ->
                val active = index == shown
                val tint by animateColorAsState(
                    if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    MaterialTheme.motionScheme.fastEffectsSpec(),
                    label = "tint",
                )
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .clickable(role = Role.Tab) { onSelect(index) }
                        .semantics { contentDescription = item.label; this.selected = index == selectedIndex },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (active) item.selectedIcon else item.icon, contentDescription = null, tint = tint)
                }
            }
        }
    }
}
