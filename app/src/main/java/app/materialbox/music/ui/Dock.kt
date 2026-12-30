package app.materialbox.music.ui

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material.icons.rounded.FastForward
import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.Song
import app.materialbox.music.player.NowPlaying
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class DockItem(val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

private val TopRow = 64.dp
private val Tabs = 58.dp
/** Around the dock, at its sides and below it. */
internal val DockMargin = 14.dp
/** How much of the page the whole dock covers, without the system's own bar. */
internal fun dockHeight(topRow: Boolean) = Tabs + DockMargin + if (topRow) TopRow else 0.dp

/** Neutral on every page, so nothing in it changes colour with the music. */
private val dockGlass: Color @Composable get() = if (LocalPureBlack.current) Color(0xFF141417) else if (LocalDarkTheme.current) Color(0xFF1B1B1F) else Color(0xFFFAFAFC)
private val dockInk: Color @Composable get() = if (LocalDarkTheme.current) Color.White else Color(0xFF19191C)

/**
 * The one piece of glass at the bottom of the app: what's playing (or, on Search, the search field) above the tabs.
 * [folded] hides the tabs, as long as there's something above them.
 */
@Composable
internal fun Dock(
    items: List<DockItem>, selected: Int, onSelect: (Int) -> Unit, haze: HazeState, folded: Boolean, modifier: Modifier = Modifier,
    top: (@Composable () -> Unit)?,
) = CompositionLocalProvider(LocalContentColor provides dockInk) {
    Column(modifier.widthIn(max = 520.dp).fillMaxWidth().frosted(haze, RoundedCornerShape(34.dp), dockGlass, thick = true)) {
        if (top != null) Box(Modifier.fillMaxWidth().height(TopRow)) { top() }
        val motion = MaterialTheme.motionScheme
        AnimatedVisibility(!folded || top == null, enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(), exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(), label = "tabs") {
            DockTabs(items, selected, onSelect, Modifier.fillMaxWidth().height(Tabs).padding(horizontal = 8.dp, vertical = 8.dp))
        }
    }
}

/** What's playing. The line below it is how far the song is. */
@Composable
internal fun DockPlayer(now: NowPlaying, song: Song, sheet: PlayerSheet, height: Float, liquid: Boolean = false, /** Without the button for the next song, so the title has room. */ small: Boolean = false) {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val error by container.connect.problem.collectAsStateWithLifecycle()
    val elsewhere = rememberElsewhere()
    val swipe = rememberSongSwipe(song)
    val ink = LocalContentColor.current
    Row(
        Modifier.fillMaxSize().graphicsLayer { alpha = (1f - sheet.open.value * 3f).coerceIn(0f, 1f) }.then(if (liquid) Modifier else Modifier.progress(now, ink))
            .clickable(onClickLabel = "Open player") { sheet.open() }.dragsSheet(sheet, height).changesSongs(swipe, now).padding(start = 9.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).fillMaxHeight().onSizeChanged { swipe.width = it.width.toFloat() }.clipToBounds(), contentAlignment = Alignment.CenterStart) {
            swipe.places.forEach { p ->
                key(p.key) {
                    Row(Modifier.graphicsLayer { translationX = swipe.offset(p); alpha = swipe.near(p) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                        Cover(state.album(p.song.albumId), Modifier.size(if (liquid) 40.dp else 46.dp), if (liquid) RoundedCornerShape(10.dp) else CircleShape, p.song)
                        Column(Modifier.weight(1f)) {
                            Text(p.song.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val wrong = error.takeIf { p.song.id == song.id }
                            if (wrong == null && elsewhere != null) PlayingOn(elsewhere) else Text(
                                wrong ?: p.song.artist ?: p.song.album, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (wrong != null) MaterialTheme.colorScheme.error else ink.copy(alpha = 0.66f),
                            )
                        }
                    }
                }
            }
        }
        PlayPause(now, Modifier.size(48.dp), 28)
        if (!small) IconButton({ container.player.next() }, Modifier.size(48.dp)) { Icon(if (liquid) Icons.Rounded.FastForward else Icons.Rounded.SkipNext, "Next", Modifier.size(28.dp)) }
    }
}

/** A hairline at the bottom, of which the part that has played is brighter. */
@Composable
private fun Modifier.progress(now: NowPlaying, ink: Color): Modifier {
    val at = rememberGlide(now)
    return drawBehind {
        val y = size.height - 1.dp.toPx(); val side = 20.dp.toPx(); val wide = size.width - side * 2
        drawLine(ink.copy(alpha = 0.12f), Offset(side, y), Offset(side + wide, y), 1.5.dp.toPx(), StrokeCap.Round)
        if (now.durationMs > 0) drawLine(ink.copy(alpha = 0.75f), Offset(side, y), Offset(side + wide * at.value, y), 1.5.dp.toPx(), StrokeCap.Round)
    }
}

/** The search field, with what's playing as a small cover at its end. */
@Composable
internal fun DockSearch(query: String, onQuery: (String) -> Unit, onDone: () -> Unit, playing: (@Composable () -> Unit)?, /** Between it and the tabs below. */ line: Boolean = true) {
    val ink = LocalContentColor.current
    val listen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(onQuery)
    }
    val toast = rememberToast()
    Row(Modifier.fillMaxSize().drawBehind {
        if (!line) return@drawBehind
        val y = size.height - 1.dp.toPx(); drawLine(ink.copy(alpha = 0.12f), Offset(20.dp.toPx(), y), Offset(size.width - 20.dp.toPx(), y), 1.5.dp.toPx(), StrokeCap.Round)
    }.padding(start = 20.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Search, null, Modifier.size(24.dp))
        BasicTextField(
            query, onQuery, Modifier.weight(1f).padding(start = 14.dp).semantics { contentDescription = SEARCH_HINT }, singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = ink), cursorBrush = SolidColor(ink),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onDone() }),
        ) { field ->
            Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) Text(SEARCH_HINT, style = MaterialTheme.typography.bodyLarge, color = ink.copy(alpha = 0.66f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                field()
            }
        }
        if (query.isNotEmpty()) IconButton({ onQuery("") }) { Icon(Icons.Rounded.Close, "Clear") }
        else IconButton({
            val ask = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            if (runCatching { listen.launch(ask) }.isFailure) toast("This phone has no speech recognition")
        }) { Icon(Icons.Rounded.Mic, "Search by voice") }
        playing?.invoke()
    }
}

/** On Search the player has no room of its own, but it's still one tap away. */
@Composable
internal fun DockCover(song: Song, sheet: PlayerSheet) {
    val state by LocalAppContainer.current.library.state.collectAsStateWithLifecycle()
    Cover(state.album(song.albumId), Modifier.size(42.dp).clip(CircleShape).clickable(onClickLabel = "Open player", role = Role.Button) { sheet.open() }.semantics { contentDescription = "Now playing: ${song.title}" }, CircleShape, song)
}

/**
 * One highlight slides between the tabs. Dragged along them it follows the finger, with a tick at each tab, and opens
 * the one where it's let go.
 */
@Composable
internal fun DockTabs(items: List<DockItem>, selectedIndex: Int, onSelect: (Int) -> Unit, modifier: Modifier, liquid: Boolean = false) {
    val haptics = LocalHapticFeedback.current; val scope = rememberCoroutineScope()
    val ink = dockInk; val paper = dockGlass
    val count = items.size
    // The gesture handler outlives recompositions, so it must read the latest values.
    val currentSelected by rememberUpdatedState(selectedIndex)
    val currentOnSelect by rememberUpdatedState(onSelect)
    var dragging by remember { mutableStateOf(false) }
    var hoverIndex by remember { mutableIntStateOf(selectedIndex) }
    val indicatorX = remember { Animatable(0f) }
    var tabWidthPx by remember { mutableFloatStateOf(0f) }
    var shownBefore by remember { mutableStateOf(false) }
    val spatial = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(selectedIndex, tabWidthPx) {
        if (dragging || tabWidthPx <= 0f) return@LaunchedEffect
        if (selectedIndex < 0) { shownBefore = false; return@LaunchedEffect }
        hoverIndex = selectedIndex
        // It appears where it belongs, and slides only from another tab.
        if (shownBefore) indicatorX.animateTo(selectedIndex * tabWidthPx, spatial) else indicatorX.snapTo(selectedIndex * tabWidthPx)
        shownBefore = true
    }
    val shown = if (dragging) hoverIndex else selectedIndex
    val seen by animateFloatAsState(if (shown >= 0) 1f else 0f, label = "seen")
    BoxWithConstraints(modifier.pointerInput(count) {
        val tabW = size.width.toFloat() / count
        fun follow(x: Float) {
            val i = (x / tabW).toInt().coerceIn(0, count - 1)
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
        detectHorizontalDragGestures({ dragging = true; follow(it.x) }, { release() }, { release() }) { change, _ -> change.consume(); follow(change.position.x) }
    }) {
        val tabWidth = maxWidth / count
        val density = LocalDensity.current
        SideEffect { tabWidthPx = with(density) { tabWidth.toPx() } }
        Box(Modifier.offset { IntOffset(indicatorX.value.roundToInt(), 0) }.width(tabWidth).fillMaxHeight().padding(horizontal = if (liquid) 0.dp else 4.dp).graphicsLayer { alpha = seen }.then(if (liquid) Modifier.background(ink.copy(alpha = 0.17f), CircleShape).rim() else Modifier.background(ink, CircleShape)))
        Row(Modifier.fillMaxSize()) {
            items.forEachIndexed { index, item ->
                val active = index == shown
                val tint by animateColorAsState(if (liquid) ink else if (active) paper else ink.copy(alpha = 0.66f), MaterialTheme.motionScheme.fastEffectsSpec(), label = "tint")
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(CircleShape).clickable(role = Role.Tab) { onSelect(index) }.semantics { contentDescription = item.label; this.selected = index == selectedIndex },
                    contentAlignment = Alignment.Center,
                ) {
                    if (liquid) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(item.selectedIcon, null, Modifier.size(26.dp), tint = tint)
                        Text(item.label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = tint)
                    } else Icon(if (active) item.selectedIcon else item.icon, null, Modifier.size(24.dp), tint = tint)
                }
            }
        }
    }
}
