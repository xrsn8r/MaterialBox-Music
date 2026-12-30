package app.materialbox.music.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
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
    val now = busy || state.refreshing && state.loaded
    fun refresh() { scope.launch { busy = true; try { coroutineScope { launch { container.library.refresh(thorough = true) }; also() } } finally { busy = false } } }
    // With a mouse there's a button for it. Pulling happened by accident while scrolling.
    if (isPhone) PullToRefreshBox(now, ::refresh, Modifier.fillMaxSize()) { content() }
    else CompositionLocalProvider(LocalRefresh provides Refresh(now, ::refresh)) { Box(Modifier.fillMaxSize()) { content() } }
}

private class Refresh(val busy: Boolean, val start: () -> Unit)
private val LocalRefresh = compositionLocalOf<Refresh?> { null }

/** Looks for new music. Only where the page can't be pulled down. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun RefreshButton() {
    val refresh = LocalRefresh.current ?: return
    FilledTonalIconButton({ if (!refresh.busy) refresh.start() }) { if (refresh.busy) LoadingIndicator(Modifier.size(28.dp).semantics { contentDescription = "Refreshing" }, LocalContentColor.current) else Icon(Icons.Rounded.Refresh, "Refresh") }
}

/** What to show instead of the library while there isn't one. */
@Composable
internal fun NoLibrary(state: LibraryState, actions: Actions) {
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    when {
        state.error != null -> Message("Couldn't load your music", state.error) { Button({ scope.launch { container.library.refresh() } }) { Text("Try again") } }
        !state.loaded || state.refreshing -> LoadingBox(Modifier.height(320.dp))
        else -> Message("No music yet", "Add an album to TorBox here or on its website. ${if (isPhone) "Pull down" else "Press refresh"} to look again.") { Button(actions.add) { Text("Add music") } }
    }
}

@Composable
fun RowTitle(text: String) = Text(text, if (LocalLiquidGlass.current) Modifier.padding(start = 16.dp, end = 16.dp, top = 22.dp, bottom = 14.dp) else Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)

@Composable
internal fun AlbumRow(title: String, albums: List<Album>, actions: Actions) = Column(Modifier.padding(bottom = 8.dp)) {
    RowTitle(title)
    SideRow {
        each(albums, key = { it.id }) { AlbumCard(it, { actions.album(it) }, Modifier.width(cardSide())) }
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
