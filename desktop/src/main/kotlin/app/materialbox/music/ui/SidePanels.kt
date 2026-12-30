package app.materialbox.music.ui

import androidx.compose.material.icons.automirrored.rounded.MenuOpen
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.Song
import app.materialbox.music.player.NowPlaying
import dev.chrisbanes.haze.HazeState

internal val LibraryWidth = 280.dp
internal val PlayingWidth = 340.dp
internal val PanelGap = 12.dp
private val PanelShape = RoundedCornerShape(28.dp)

/** What fits beside a page that still has room for itself. What's playing goes first. */
internal data class Panels(val library: Boolean, val playing: Boolean) {
    companion object {
        /** Pure. */
        fun fitting(width: Dp, wantLibrary: Boolean, wantPlaying: Boolean): Panels {
            val playing = wantPlaying && width >= 1200.dp
            return Panels(wantLibrary && width >= (if (playing) 1480.dp else 1120.dp), playing)
        }
    }
}

@Composable
private fun Heading(text: String, modifier: Modifier = Modifier) = Text(text, modifier.padding(horizontal = 20.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)

/** Everything you own, one click away on every page. What you played last is at the top. */
@Composable
internal fun LibraryPanel(actions: Actions, haze: HazeState, modifier: Modifier, onHide: () -> Unit, /** The buttons of the main pages. */ places: @Composable () -> Unit) {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val playlists by container.playlists.all.collectAsStateWithLifecycle()
    val liked by container.liked.songs.collectAsStateWithLifecycle()
    var part by rememberSaveable { mutableStateOf("All") }
    val recent = prefs?.recent.orEmpty()
    val albums = remember(state.albums, recent) { val at = recent.withIndex().associate { it.value to it.index }; state.albums.filter { it.id != MusicParser.LOOSE }.sortedBy { at[it.id] ?: Int.MAX_VALUE } }
    val lists = remember(playlists) { playlists.sortedByDescending { it.pinned == true } }
    Column(modifier.width(LibraryWidth).frosted(haze, PanelShape).padding(top = 10.dp)) {
        places()
        Row(Modifier.padding(top = 10.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Heading("Your library", Modifier.weight(1f))
            IconButton(onHide) { Icon(Icons.AutoMirrored.Rounded.MenuOpen, "Hide your library", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Pills(listOf("All" to "All", "Playlists" to "Playlists", "Albums" to "Albums"), part, Modifier.padding(bottom = 8.dp), 16.dp) { part = it }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 12.dp)) {
            if (part != "Albums") {
                if (liked.isNotEmpty()) item("liked") { Line("Liked Songs", songCount(liked.size), actions.liked) { LikedCover(48.dp, MaterialTheme.shapes.small) } }
                items(lists, key = { "p:${it.id}" }) { p -> Pinnable(p) { hold -> Line(p.name, "Playlist", { actions.playlist(p.id) }) { PlaylistCover(p, Modifier.size(48.dp), MaterialTheme.shapes.small) } } }
            }
            if (part != "Playlists") items(albums, key = { it.id }) { a -> Line(a.title, a.artist ?: songCount(a.songs.size), { actions.album(a) }) { Cover(a, Modifier.size(48.dp), MaterialTheme.shapes.small) } }
        }
    }
}

@Composable
private fun Line(title: String, about: String, onClick: () -> Unit, picture: @Composable () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(role = Role.Button, onClick = onClick).padding(8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    picture()
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** What's playing with its cover, which moves if the album has a clip, and what comes after it. */
@Composable
internal fun PlayingPanel(now: NowPlaying, song: Song, actions: Actions, haze: HazeState, modifier: Modifier, onOpen: () -> Unit) {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle(); val known = rememberSongs()
    val album = state.album(song.albumId)
    val next = remember(now.queue, now.order, now.index, now.repeat) {
        val order = now.order ?: now.queue.indices.toList(); order.drop(order.indexOf(now.index) + 1).filter { it in now.queue.indices }.take(NEXT)
    }
    val list = rememberLazyListState()
    LaunchedEffect(now.songId) { list.animateScrollToItem(0) }
    LazyColumn(modifier.width(PlayingWidth).frosted(haze, PanelShape), list, contentPadding = PaddingValues(bottom = 12.dp)) {
        item("cover") {
            MovingCover(album, Modifier.padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable(onClickLabel = "Open the player", role = Role.Button, onClick = onOpen), RoundedCornerShape(20.dp), song)
            Row(Modifier.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(song.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    song.artist?.let { a -> Text(a, Modifier.clip(MaterialTheme.shapes.small).clickable { actions.artist(state.artistOf(song) ?: a) }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    if (album != null && album.id != MusicParser.LOOSE) Text(album.title, Modifier.clip(MaterialTheme.shapes.small).clickable { actions.album(album) }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val on = isLiked(song)
                IconButton({ container.liked.toggle(song) }) { Icon(if (on) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (on) "Remove star" else "Add star", tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Spacer(Modifier.height(20.dp))
            if (next.isNotEmpty()) Heading("Next up", Modifier.padding(bottom = 4.dp))
        }
        items(next, key = { "$it:${now.queue[it]}" }) { i ->
            val s = known(now.queue[i])
            Column(Modifier.padding(horizontal = 8.dp)) { Line(s?.title ?: "No longer available", s?.artist.orEmpty(), { container.player.skipTo(i) }) { Cover(state.album(s?.albumId), Modifier.size(48.dp), MaterialTheme.shapes.small, s) } }
        }
    }
}
private const val NEXT = 20
