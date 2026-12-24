package app.materialbox.music.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.materialbox.music.data.Song
import app.materialbox.music.player.NowPlaying
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How far the player page is open: 0 is the mini-player, 1 fills the screen. It follows the finger in between. */
@Stable
class PlayerSheet(private val scope: CoroutineScope) {
    val open = Animatable(0f)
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

/** The position, refreshed only while playing and on screen. */
@Composable
internal fun rememberPosition(now: NowPlaying): Long {
    val player = LocalAppContainer.current.player
    val lifecycle = LocalLifecycleOwner.current
    var at by remember(now.songId) { mutableLongStateOf(player.positionMs) }
    LaunchedEffect(now.songId, now.playing, now.durationMs) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            at = player.positionMs
            while (now.playing) { delay(500); at = player.positionMs }
        }
    }
    return at
}

@Composable
fun MiniPlayer(now: NowPlaying, song: Song, sheet: PlayerSheet, height: Float, haze: HazeState, modifier: Modifier = Modifier) {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val error by container.playbackError.collectAsStateWithLifecycle()
    val at = rememberPosition(now)
    val fill = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    Row(
        modifier.height(NavBarControlHeight).graphicsLayer { alpha = (1f - sheet.open.value * 3f).coerceIn(0f, 1f) }
            .frosted(haze)
            .drawBehind { if (now.durationMs > 0) drawRect(fill, size = Size(size.width * (at.toFloat() / now.durationMs).coerceIn(0f, 1f), size.height)) }
            .clickable(onClickLabel = "Open player") { sheet.open() }.dragsSheet(sheet, height).padding(start = 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Cover(state.album(song.albumId), Modifier.size(48.dp), CircleShape, song)
        Column(Modifier.weight(1f)) {
            Text(song.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                error ?: song.artist ?: song.album, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        PlayPause(now, Modifier.size(48.dp), 28)
    }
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
