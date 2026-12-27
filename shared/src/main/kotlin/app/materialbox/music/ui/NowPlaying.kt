package app.materialbox.music.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.materialbox.music.data.Song
import app.materialbox.music.player.NowPlaying
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How far the player page is open: 0 is the mini-player, 1 fills the screen. It follows the finger in between. */
@Stable
class PlayerSheet(private val scope: CoroutineScope) {
    val open = Animatable(0f)
    /** Lyrics or the queue, when that's what the page was opened for. */
    var asked by mutableStateOf<PlayerView?>(null)
    /** Whether the page is light behind the clock. */
    var light by mutableStateOf(false)
    val shown get() = open.value > 0f || open.targetValue > 0f
    fun open() { scope.launch { open.animateTo(1f) } }
    fun close() { scope.launch { open.animateTo(0f) } }
    fun drag(by: Float) { scope.launch { open.snapTo((open.value + by).coerceIn(0f, 1f)) } }
    /** [speed] is upwards, in screens per second. */
    fun settle(speed: Float) { if (if (kotlin.math.abs(speed) > 0.6f) speed > 0 else open.value > 0.5f) open() else close() }
}

@Composable
fun rememberPlayerSheet(): PlayerSheet { val scope = rememberCoroutineScope(); return remember { PlayerSheet(scope) } }

@Composable
internal fun Modifier.dragsSheet(sheet: PlayerSheet, height: Float) = draggable(
    rememberDraggableState { sheet.drag(-it / height) }, Orientation.Vertical, onDragStopped = { v -> sheet.settle(-v / height) },
)

/** For a page that scrolls: pulled further down at its top, it moves the sheet instead. */
@Composable
internal fun Modifier.pullsSheet(sheet: PlayerSheet, height: Float, on: () -> Boolean): Modifier {
    val wanted by rememberUpdatedState(on)
    return nestedScroll(remember(sheet, height) {
        object : NestedScrollConnection {
            private var pulling = false
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!pulling || available.y >= 0) return Offset.Zero
                if (sheet.open.value >= 1f) { pulling = false; return Offset.Zero }
                sheet.drag(-available.y / height); return available.copy(x = 0f)
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!isPhone || !wanted() || source != NestedScrollSource.UserInput || available.y <= 0) return Offset.Zero
                pulling = true; sheet.drag(-available.y / height); return available.copy(x = 0f)
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!pulling) return Velocity.Zero
                pulling = false; sheet.settle(-available.y / height); return available
            }
        }
    })
}

/** Finds a song by its id, wherever it's from. */
@Composable
internal fun rememberSongs(): (String) -> Song? {
    val container = LocalAppContainer.current
    val library by container.library.state.collectAsStateWithLifecycle()
    val added by container.addons.songs.collectAsStateWithLifecycle()
    val shared by container.connect.songs.collectAsStateWithLifecycle()
    return { id -> library.songs[id] ?: added[id] ?: shared[id] }
}

/** The position, refreshed only while playing and on screen. */
@Composable
internal fun rememberPosition(now: NowPlaying): Long {
    val player = LocalAppContainer.current.player
    val lifecycle = LocalLifecycleOwner.current
    var at by remember(now.songId) { mutableLongStateOf(player.positionMs) }
    LaunchedEffect(now.songId, now.playing, now.durationMs, now.jumps) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            at = player.positionMs
            while (now.playing) { delay(500); at = player.positionMs }
        }
    }
    return at
}

/**
 * How far the song is, from 0 to 1, for bars that glide along. It moves on by less than a pixel at a time, so a long song
 * needs few steps. Read it only while drawing.
 */
@Composable
internal fun rememberGlide(now: NowPlaying, length: Long = now.durationMs): State<Float> {
    val player = LocalAppContainer.current.player; val lifecycle = LocalLifecycleOwner.current; val saving = LocalPowerSave.current
    fun part() = if (length > 0) (player.positionMs.toFloat() / length).coerceIn(0f, 1f) else 0f
    val at = remember(now.songId, length) { mutableFloatStateOf(part()) }
    LaunchedEffect(at, now.playing, now.jumps, saving) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            at.floatValue = part()
            while (now.playing) { delay(if (saving) 500 else (length / 3_000).coerceIn(16, 500)); at.floatValue = part() }
        }
    }
    return at
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PlayPause(now: NowPlaying, modifier: Modifier, icon: Int) {
    val player = LocalAppContainer.current.player
    IconButton({ player.toggle() }, modifier) {
        if (now.loading) LoadingIndicator(Modifier.size(icon.dp).semantics { contentDescription = "Loading" })
        else Icon(if (now.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (now.playing) "Pause" else "Play", Modifier.size(icon.dp))
    }
}
