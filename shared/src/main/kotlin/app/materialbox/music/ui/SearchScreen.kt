package app.materialbox.music.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.Album
import app.materialbox.music.data.Artist
import app.materialbox.music.data.LibraryState
import app.materialbox.music.data.Owned
import app.materialbox.music.data.Song
import kotlinx.coroutines.launch

@Composable
internal fun SearchScreen(padding: PaddingValues, actions: Actions, list: LazyListState = rememberLazyListState(), onAddonAlbum: (AddonAlbum) -> Unit = {}) {
    val container = LocalAppContainer.current
    val installed by container.addons.installed.collectAsStateWithLifecycle()
    val addons = remember(installed) { installed.filter { it.on } }
    val state by container.library.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val found by remember { derivedStateOf { search(state, query) } }
    val owned = remember(state.albums) { Owned(state.albums) }
    val more = rememberEverywhere(addons, query, owned)
    var all by remember(query) { mutableStateOf(false) }
    val start = rememberSearchStart(state)
    // Only a search that led somewhere is worth keeping.
    fun done() { focus.clearFocus(); val q = query; container.scope.launch { container.settings.search(q) } }
    LazyColumn(Modifier.fillMaxSize().belowStatusBar(), list, padding) {
        item { ScreenTitle("Search", Modifier.padding(horizontal = 16.dp)) }
        item {
            SearchBox(query, { query = it }, "Songs, albums and artists", Modifier.padding(horizontal = 16.dp), seeThrough()) { done() }
            Spacer(Modifier.height(16.dp))
        }
        val r = found ?: return@LazyColumn searchStart(start, actions, { focus.clearFocus(); query = it }) { q -> container.scope.launch { container.settings.forgetSearch(q) } }
        val none = r.albums.isEmpty() && r.artists.isEmpty() && r.songs.isEmpty()
        if (none && (more == null || more.page.isEmpty && !more.asking && more.problems.isEmpty())) item { Message("Nothing found", if (addons.isEmpty()) "Search looks through the music in your TorBox." else "It's not in your TorBox or your addons.") }
        items(r.artists, key = { "artist:${it.name}" }) { a -> ArtistRow(a) { done(); actions.artist(a.name) } }
        if (r.albums.isNotEmpty()) item("albums") { AlbumRow("Albums", r.albums, Actions({ done(); actions.album(it) }, actions.artist, actions.play)) }
        val (artists, albums) = more?.page?.albums.orEmpty().partition { it.kind == "artist" }
        if (albums.isNotEmpty()) item("addon albums") { AddonAlbums(if (r.albums.isEmpty()) "Albums" else "Albums from your addons", albums) { done(); onAddonAlbum(it) } }
        if (artists.isNotEmpty()) item("addon artists") { AddonAlbums(if (r.artists.isEmpty()) "Artists" else "Artists from your addons", artists) { done(); onAddonAlbum(it) } }
        // A long list of your own songs would hide what the addons have.
        val mine = if (all || more == null || r.songs.size <= FEW_SONGS + 2) r.songs else r.songs.take(FEW_SONGS)
        if (r.songs.isNotEmpty()) item("songs") { RowTitle("Songs") }
        itemsIndexed(mine, key = { _, s -> s.id }) { i, s ->
            val album = state.album(s.albumId)
            CoverSongRow(s, album, { done(); actions.play(r.songs, i, false) }, { album?.let(actions.album) })
        }
        if (mine.size < r.songs.size) item("all songs") { TextButton({ all = true }, Modifier.padding(horizontal = 4.dp)) { Text("Show all ${r.songs.size} songs") } }
        if (more == null) return@LazyColumn
        addonSongs(if (r.songs.isEmpty()) "Songs" else "Songs from your addons", more.page.songs, Actions(actions.album, actions.artist, { songs, n, shuffled -> done(); actions.play(songs, n, shuffled) }))
        if (more.asking) item("asking") { Busy() }
        items(more.problems) { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

private const val FEW_SONGS = 5

class Found(val artists: List<Artist>, val albums: List<Album>, val songs: List<Song>)

/** Every word has to appear, in any order; accents and capitals don't matter. Null for an empty search. */
fun search(state: LibraryState, query: String): Found? {
    val words = plain(query).split(' ').filter { it.isNotEmpty() }.ifEmpty { return null }
    fun hit(vararg text: String?) = plain(text.filterNotNull().joinToString(" ")).let { t -> words.all { it in t } }
    return Found(
        state.artists.filter { hit(it.name) }.take(5),
        state.albums.filter { hit(it.title, it.artist) }.take(20),
        state.albums.flatMap { it.songs }.filter { hit(it.title, it.artist, it.album) }.sortedByDescending { hit(it.title) }.take(100),
    )
}

private val MARKS = Regex("\\p{Mn}+")

internal fun plain(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(MARKS, "").lowercase()
