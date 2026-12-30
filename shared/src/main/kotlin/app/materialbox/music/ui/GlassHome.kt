package app.materialbox.music.ui

import androidx.compose.ui.Alignment
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.materialbox.music.data.Album
import app.materialbox.music.data.LibraryState
import app.materialbox.music.data.Playlist
import app.materialbox.music.data.Song
import kotlinx.coroutines.delay
import java.time.LocalTime

// Home in the Liquid glass style.

/** What the chips at the top choose between. */
internal enum class HomePart(val label: String) { HOME("Home"), EXPLORE("Explore"), PLAYLISTS("Playlists") }

private const val IN_COLUMN = 4
/** Songs in a row beyond this aren't seen. */
private const val MOST = 24

/** The greeting, with the ways to your history and the settings, which have no tab here. */
@Composable
internal fun GlassHead(actions: Actions, onSettings: () -> Unit) {
    val hour by produceState(LocalTime.now().hour) { while (true) { delay(60_000); value = LocalTime.now().hour } }
    ScreenTitle(greeting(hour), Modifier.belowStatusBar().padding(horizontal = 16.dp)) {
        RefreshButton(); HistoryButton(actions)
        FilledTonalIconButton(onSettings) { Icon(Icons.Rounded.Settings, "Settings") }
    }
}

/** Songs four to a column, the columns side by side. */
@Composable
internal fun SongColumns(title: String, songs: List<Song>, state: LibraryState, actions: Actions) {
    if (songs.isEmpty()) return
    val shown = remember(songs) { songs.take(MOST) }
    val columns = remember(shown) { shown.chunked(IN_COLUMN) }
    val list = rememberLazyListState()
    Column(Modifier.padding(bottom = 8.dp)) {
        RowTitle(title)
        LazyRow(state = list, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(20.dp), flingBehavior = rememberSnapFlingBehavior(list)) {
            items(columns.size, key = { columns[it].first().id }) { c ->
                Column(Modifier.width(if (columns.size == 1) 340.dp else 296.dp)) {
                    columns[c].forEachIndexed { i, s ->
                        val album = state.album(s.albumId)
                        SongRow(s, { actions.play(songs, c * IN_COLUMN + i, false) }, onAlbum = album?.let { { actions.album(it) } }, inset = 0.dp, swipes = false, subtitle = s.artist ?: album?.title) {
                            Cover(album, Modifier.size(48.dp), MaterialTheme.shapes.small, s)
                        }
                    }
                }
            }
        }
    }
}

/** Playlists as covers side by side. */
@Composable
internal fun PlaylistCards(playlists: List<Playlist>, liked: Int, actions: Actions) = Column(Modifier.padding(bottom = 8.dp)) {
    RowTitle("Your playlists")
    SideRow {
        if (liked > 0) item("liked") { Card("Liked Songs", songCount(liked), actions.liked) { LikedCover(cardSide(), MaterialTheme.shapes.large) } }
        items(playlists.size, key = { playlists[it].id }) { i ->
            val p = playlists[i]
            Card(p.name, songCount(p.entries.size), { actions.playlist(p.id) }) { PlaylistCover(p, Modifier.size(cardSide()), MaterialTheme.shapes.large) }
        }
    }
}

@Composable
private fun Card(title: String, line: String, onClick: () -> Unit, cover: @Composable () -> Unit) = Column(Modifier.width(cardSide()).clip(MaterialTheme.shapes.large).clickable(onClick = onClick)) {
    cover()
    CardText(title, line)
}

/** Below a cover. */
@Composable
internal fun CardText(title: String, line: String) {
    Text(title, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(line, Modifier.padding(top = 2.dp, bottom = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Albums and songs of yours. */
internal fun LazyListScope.ownMusic(state: LibraryState, recent: List<Album>, week: List<Album>, added: List<Album>, /** The songs that fill the columns, and their title. */ songs: Pair<String, List<Song>>?, singles: List<Song>, actions: Actions) {
    if (recent.isNotEmpty()) item("recent") { AlbumRow("Recently played", recent, actions) }
    if (songs != null) item("songs") { SongColumns(songs.first, songs.second, state, actions) }
    if (added.isNotEmpty()) item("added") { AlbumRow("New in your TorBox", added, actions) }
    if (week.isNotEmpty()) item("week") { AlbumRow("Your week", week, actions) }
    if (singles.isNotEmpty()) item("singles") { SongColumns("Singles", singles, state, actions) }
    item("end") { Spacer(Modifier.height(8.dp)) }
}

/** A playlist in the library. Holding it pins it. */
@Composable
internal fun PlaylistLine(p: Playlist, onClick: () -> Unit) = Pinnable(p) { hold ->
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).combinedClickable(onClick = onClick, onLongClickLabel = "Pin or unpin", onLongClick = hold).padding(horizontal = GridEdge, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PlaylistCover(p, Modifier.size(56.dp), MaterialTheme.shapes.small)
        Column(Modifier.weight(1f)) {
            Text(p.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(songCount(p.entries.size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
