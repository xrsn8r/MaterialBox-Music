package app.materialbox.music.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import app.materialbox.music.data.Song
import app.materialbox.music.player.NowPlaying
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.CancellationException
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
private fun Modifier.dragsSheet(sheet: PlayerSheet, height: Float) = draggable(
    rememberDraggableState { sheet.drag(-it / height) }, Orientation.Vertical, onDragStopped = { v -> sheet.settle(-v / height) },
)

/** The position, refreshed only while playing and on screen. */
@Composable
private fun rememberPosition(now: NowPlaying): Long {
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
private fun PlayPause(now: NowPlaying, modifier: Modifier, icon: Int) {
    val player = LocalAppContainer.current.player
    IconButton({ player.toggle() }, modifier) {
        if (now.loading) LoadingIndicator(Modifier.size(icon.dp).semantics { contentDescription = "Loading" })
        else Icon(if (now.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (now.playing) "Pause" else "Play", Modifier.size(icon.dp))
    }
}

@Composable
fun NowPlayingPage(now: NowPlaying, song: Song, sheet: PlayerSheet, height: Float, actions: Actions) {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val album = state.album(song.albumId)
    val cover = rememberCover(album, song)
    var queue by remember { mutableStateOf(false) }
    PredictiveBackHandler(sheet.shown) { progress ->
        try {
            progress.collect { sheet.open.snapTo(1f - it.progress * 0.25f) }
            sheet.close()
        } catch (e: CancellationException) { sheet.open(); throw e }
    }
    ArtworkTheme(rememberArtworkSeed(cover)) {
        Surface(
            // It covers the app, so taps must not reach what's underneath.
            Modifier.fillMaxSize().graphicsLayer { translationY = (1f - sheet.open.value) * size.height }.pointerInput(Unit) {}.dragsSheet(sheet, height),
            color = MaterialTheme.colorScheme.background,
        ) {
            BoxWithConstraints {
                CoverHaze(cover, maxHeight)
                val wide = maxWidth > maxHeight
                val header: @Composable () -> Unit = {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalIconButton({ sheet.close() }) { Icon(Icons.Rounded.KeyboardArrowDown, "Close player") }
                        Text(
                            song.album, Modifier.weight(1f).padding(horizontal = 8.dp).then(if (album != null) Modifier.clickableRow { sheet.close(); actions.album(album) } else Modifier).padding(8.dp),
                            style = MaterialTheme.typography.titleSmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        FilledTonalIconButton({ queue = true }) { Icon(Icons.AutoMirrored.Rounded.QueueMusic, "Queue") }
                    }
                }
                val frame = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 16.dp)
                if (wide) Row(frame, horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(album, Modifier.fillMaxHeight(), MaterialTheme.shapes.extraLarge, song)
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) { header(); Controls(now, song, sheet, actions) }
                } else Column(frame, horizontalAlignment = Alignment.CenterHorizontally) {
                    header()
                    Box(Modifier.weight(1f).padding(vertical = 24.dp), contentAlignment = Alignment.Center) { Cover(album, Modifier.widthIn(max = 480.dp), MaterialTheme.shapes.extraLarge, song) }
                    Controls(now, song, sheet, actions)
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
        if (queue) QueueSheet(now) { queue = false }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Controls(now: NowPlaying, song: Song, sheet: PlayerSheet, actions: Actions) {
    val container = LocalAppContainer.current
    val player = container.player
    val error by container.playbackError.collectAsStateWithLifecycle()
    val at = rememberPosition(now)
    var dragged by remember(song.id) { mutableStateOf<Float?>(null) }
    val length = now.durationMs.takeIf { it > 0 } ?: song.durationMs
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(song.title, Modifier.basicMarquee(), style = MaterialTheme.typography.headlineMedium, maxLines = 1)
        val artist = song.artist
        if (error != null) Text(error!!, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error, maxLines = 2)
        else if (artist != null) Text(artist, Modifier.clip(MaterialTheme.shapes.small).clickable(!song.fromAddon) { sheet.close(); actions.artist(container.library.state.value.album(song.albumId)?.artist ?: artist) }, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Slider(
            dragged ?: if (length > 0) (at.toFloat() / length).coerceIn(0f, 1f) else 0f, { dragged = it },
            Modifier.padding(top = 8.dp).semantics { contentDescription = "Position"; stateDescription = time(at) }, enabled = length > 0,
            onValueChangeFinished = { dragged?.let { player.seekTo((it * length).toLong()) }; dragged = null },
        )
        Row(Modifier.fillMaxWidth()) {
            Text(time(dragged?.let { (it * length).toLong() } ?: at), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (length > 0) time(length) else "", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Toggle(Icons.Rounded.Shuffle, "Shuffle", now.shuffle) { player.toggleShuffle() }
            IconButton({ player.previous() }, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipPrevious, "Previous", Modifier.size(36.dp)) }
            FilledIconButton({ player.toggle() }, IconButtonDefaults.shapes(), Modifier.size(80.dp)) {
                if (now.loading) LoadingIndicator(Modifier.size(48.dp).semantics { contentDescription = "Loading" }, color = MaterialTheme.colorScheme.onPrimary)
                else Icon(if (now.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (now.playing) "Pause" else "Play", Modifier.size(40.dp))
            }
            IconButton({ player.next() }, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipNext, "Next", Modifier.size(36.dp)) }
            Toggle(if (now.repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, if (now.repeat == Player.REPEAT_MODE_ONE) "Repeat song" else "Repeat", now.repeat != Player.REPEAT_MODE_OFF) { player.cycleRepeat() }
        }
    }
}

@Composable
private fun Toggle(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) =
    IconButton(onClick, Modifier.size(48.dp).clip(CircleShape).background(if (on) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)) {
        Icon(icon, label, Modifier.semantics { stateDescription = if (on) "On" else "Off" }, tint = if (on) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueSheet(now: NowPlaying, onDismiss: () -> Unit) {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val list = rememberLazyListState((now.index - 1).coerceAtLeast(0))
    GlassSheet(onDismiss) {
        Text("Queue", Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
        val added by container.addons.songs.collectAsStateWithLifecycle()
        LazyColumn(Modifier.fillMaxWidth(), list) {
            itemsIndexed(now.queue) { i, id ->
                val song = state.songs[id] ?: added[id]
                Row(
                    Modifier.fillMaxWidth().clickable { container.player.skipTo(i) }.padding(start = 24.dp, end = 12.dp).height(64.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Cover(state.album(song?.albumId), Modifier.size(44.dp), MaterialTheme.shapes.small, song)
                    Column(Modifier.weight(1f)) {
                        Text(song?.title ?: "No longer available", style = MaterialTheme.typography.bodyLarge, color = if (i == now.index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        song?.artist?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    if (i != now.index) IconButton({ container.player.remove(i) }) { Icon(Icons.Rounded.Close, "Remove from queue", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
}
