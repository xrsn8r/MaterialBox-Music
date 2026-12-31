package app.materialbox.music.ui

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.common.attempt
import app.materialbox.music.AppContainer
import app.materialbox.music.data.Endless
import app.materialbox.music.data.Song
import app.materialbox.music.player.NowPlaying
import app.materialbox.music.player.Repeat
import kotlinx.coroutines.launch

@Composable
internal fun Body(view: PlayerView, now: NowPlaying, song: Song, onFindLyrics: () -> Unit, modifier: Modifier) = Crossfade(view, if (view == PlayerView.QUEUE) modifier else modifier.fadedEdges(), label = "body") {
    when (it) {
        PlayerView.COVER -> Unit
        PlayerView.LYRICS -> LyricsView(now, song, onFindLyrics)
        PlayerView.QUEUE -> Queue(now)
        PlayerView.CONNECT -> ConnectView(now)
    }
}

/** Lists run out softly at the top and bottom, as there's nothing for them to disappear behind. */
internal fun Modifier.fadedEdges() = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val edge = 28.dp.toPx()
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), 0f, edge), size = size.copy(height = edge), blendMode = BlendMode.DstIn)
    drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - edge, size.height), topLeft = Offset(0f, size.height - edge), blendMode = BlendMode.DstIn)
}

@Composable
internal fun Queue(now: NowPlaying) {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val known = rememberSongs()
    // Songs that joined by themselves get a title, unless they were mixed with the others.
    val joined = remember(now.queue, now.added) { now.queue.indexOfFirst { it in now.added }.takeIf { it >= 0 && now.queue.drop(it).all(now.added::contains) } ?: -1 }
    Column(Modifier.fillMaxSize()) {
    MixRow(now)
    LazyColumn(Modifier.weight(1f).fadedEdges(), rememberLazyListState(now.index.coerceAtLeast(0) + if (joined in 0 until now.index) 1 else 0), contentPadding = PaddingValues(vertical = 12.dp)) {
        now.queue.forEachIndexed { i, id ->
            if (i == joined) item { Text("Related songs", Modifier.padding(start = 28.dp, end = 28.dp, top = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium) }
            item {
                val song = known(id)
                val current = i == now.index
                Row(
                    Modifier.fillMaxWidth().background(if (current) Color.White.copy(alpha = 0.1f) else Color.Transparent).clickable { container.player.skipTo(i) }.padding(start = 28.dp, end = 16.dp).height(64.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Cover(state.album(song?.albumId), Modifier.size(46.dp), MaterialTheme.shapes.small, song)
                    Column(Modifier.weight(1f)) {
                        Text(song?.title ?: "No longer available", style = MaterialTheme.typography.bodyLarge, fontWeight = if (current) FontWeight.SemiBold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        song?.artist?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Soft, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    if (!current) IconButton({ container.player.remove(i) }) { Icon(Icons.Rounded.Close, "Remove from queue", tint = Soft) }
                }
            }
        }
        item { EndlessRow(now) }
        item { AiRow(now) }
    }
    }
}

/** What's to come, and having the AI model put it in an order that flows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MixRow(now: NowPlaying) {
    val container = LocalAppContainer.current; val say = rememberToast()
    val mixing by container.mixing.collectAsStateWithLifecycle()
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    var settingUp by remember { mutableStateOf(false) }
    val coming = remember(now.queue, now.order, now.index) { now.coming.size }
    Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 20.dp, top = 8.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (coming == 0) "Last song" else "${songCount(coming)} to come", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (coming >= 3) Row(
            Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable(enabled = !mixing, role = Role.Button) {
                if (prefs?.aiKey == null || prefs?.aiModel == null) settingUp = true
                // It goes on when the player closes.
                else container.scope.launch { attempt { container.mixQueue() }.onSuccess { say("The queue is mixed") }.onFailure { say(it.message ?: "The queue couldn't be mixed. Try again.") } }
            }.padding(horizontal = 16.dp, vertical = 9.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(18.dp))
            Text(if (mixing) "Mixing…" else "Mix", style = MaterialTheme.typography.labelLarge)
        }
    }
    if (settingUp) GlassSheet({ settingUp = false }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Mix the queue with AI", style = MaterialTheme.typography.headlineSmall)
            AiSetup()
        }
    }
}

/** Whether the model also chooses what joins the endless queue. Only once there is one. */
@Composable
private fun AiRow(now: NowPlaying) {
    val container = LocalAppContainer.current
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    if (prefs?.aiKey == null || prefs?.aiModel == null || prefs?.endless != true && now.added.isEmpty()) return
    val on = prefs?.endlessAi == true
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch) { container.scope.launch { container.settings.setEndlessAi(it) } }.padding(start = 28.dp, end = 28.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.AutoAwesome, null, tint = Soft) }
        Column(Modifier.weight(1f)) {
            Text("Chosen by AI", style = MaterialTheme.typography.bodyLarge)
            Text(if (on) "Fits your queue, and learns from what you skip" else "Related artists decide what joins", style = MaterialTheme.typography.bodyMedium, color = Soft)
        }
        AppSwitch(on, null)
    }
}

/** Turning it on also stops repeating, since a queue that starts over never needs more songs. */
/** Not while another device plays: that one looks for its own songs. */
@Composable
internal fun StartRadioItem(song: Song, close: () -> Unit) {
    if (rememberElsewhere() != null) return
    val container = LocalAppContainer.current; val say = rememberToast()
    DropdownMenuItem({ Text("Start radio") }, { close(); container.startRadio(song); say("Radio: songs that go with ${song.title}") }, leadingIcon = { Icon(Icons.Rounded.Radio, null) })
}

internal fun setEndless(container: AppContainer, on: Boolean) {
    if (!on) container.endless.radio.value = null
    container.scope.launch { container.settings.setEndless(on) }
    if (on) container.player.repeat(Repeat.OFF)
}

@Composable
private fun EndlessRow(now: NowPlaying) {
    val container = LocalAppContainer.current
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val state by container.endless.state.collectAsStateWithLifecycle()
    val radio = container.endless.radio.collectAsStateWithLifecycle().value?.takeIf { it.number == now.number && rememberElsewhere() == null }
    val on = prefs?.endless == true || radio != null
    val from = radio?.song?.let(rememberSongs())?.title
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).toggleable(on, role = Role.Switch) { setEndless(container, it) }.padding(start = 28.dp, end = 28.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) { Icon(if (radio != null) Icons.Rounded.Radio else Icons.Rounded.AllInclusive, null, tint = Soft) }
        Column(Modifier.weight(1f)) {
            Text(if (radio != null) "Radio" else "Endless queue", style = MaterialTheme.typography.bodyLarge)
            Text(when {
                !on -> "The music stops after the last song"
                now.repeat != Repeat.OFF -> "Waits while repeat is on"
                state == Endless.State.LOOKING -> "Looking for related songs…"
                state == Endless.State.NOTHING -> "No related songs found so far"
                from != null -> "Songs that go with $from"
                else -> "Related songs join before the last one ends"
            }, style = MaterialTheme.typography.bodyMedium, color = Soft)
        }
        AppSwitch(on, null)
    }
}
