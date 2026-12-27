package app.materialbox.music.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.materialbox.music.data.Album
import app.materialbox.music.data.Artist
import app.materialbox.music.data.LibraryState
import app.materialbox.music.data.Song
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Refreshable(state: LibraryState, also: suspend () -> Unit = {}, content: @Composable () -> Unit) {
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    PullToRefreshBox(
        busy || state.refreshing && state.loaded,
        { scope.launch { busy = true; try { coroutineScope { launch { container.library.refresh(thorough = true) }; also() } } finally { busy = false } } },
        Modifier.fillMaxSize(),
    ) { content() }
}

/** What to show instead of the library while there isn't one. */
@Composable
internal fun NoLibrary(state: LibraryState, actions: Actions) {
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    when {
        state.error != null -> Message("Couldn't load your music", state.error) { Button({ scope.launch { container.library.refresh() } }) { Text("Try again") } }
        !state.loaded || state.refreshing -> LoadingBox(Modifier.height(320.dp))
        else -> Message("No music yet", "Add an album to TorBox here or on its website. Pull down to look again.") { Button(actions.add) { Text("Add music") } }
    }
}

@Composable
fun RowTitle(text: String) = Text(text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)

@Composable
internal fun AlbumRow(title: String, albums: List<Album>, actions: Actions) = Column(Modifier.padding(bottom = 8.dp)) {
    RowTitle(title)
    SideRow {
        items(albums, key = { it.id }) { AlbumCard(it, { actions.album(it) }, Modifier.width(152.dp)) }
    }
}

@Composable
internal fun CoverSongRow(song: Song, album: Album?, onClick: () -> Unit, onAlbum: (() -> Unit)?, inset: Dp = 16.dp) =
    SongRow(song, onClick, onAlbum = onAlbum, inset = inset, subtitle = song.artist ?: album?.title) { Cover(album, Modifier.size(48.dp), MaterialTheme.shapes.small, song) }

/** Half the space between two covers in a grid; the grid's own sides add the rest of the page margin. */
internal val GridEdge = 8.dp

internal fun PaddingValues.sides() = PaddingValues(start = 16.dp - GridEdge, end = 16.dp - GridEdge, bottom = calculateBottomPadding())

@Composable
internal fun AddButton(actions: Actions) = FilledTonalIconButton(actions.add) { Icon(Icons.Rounded.Add, "Add music") }

@Composable
internal fun ArtistRow(artist: Artist, inset: Dp = 16.dp, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().then(Modifier.clickableRow(onClick)).padding(horizontal = inset, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Cover(artist.albums.first(), Modifier.size(56.dp), CircleShape)
    Column {
        Text(artist.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(albumCount(artist.albums.size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun PlayButtons(songs: List<Song>, actions: Actions, modifier: Modifier = Modifier) = Row(modifier.widthIn(max = 440.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Button({ actions.play(songs, 0, false) }, Modifier.weight(1f).height(56.dp), contentPadding = ButtonDefaults.ButtonWithIconContentPadding) { Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text("Play") }
    FilledTonalButton({ actions.play(songs, 0, true) }, Modifier.weight(1f).height(56.dp), contentPadding = ButtonDefaults.ButtonWithIconContentPadding) { Icon(Icons.Rounded.Shuffle, null); Spacer(Modifier.width(8.dp)); Text("Shuffle") }
}
