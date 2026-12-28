package app.materialbox.music.ui

import app.materialbox.music.data.Owned
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import app.materialbox.music.data.Release
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.Album
import app.materialbox.music.data.Artist
import app.materialbox.music.data.CoverSearch
import app.materialbox.music.data.LibraryState
import app.materialbox.music.data.Listening
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The albums of ten years, starting with [from]. */
internal class Decade(val from: Int, val albums: List<Album>) { val name get() = "${from}s" }

/** The newest first. Albums without a year aren't in any. */
internal fun LibraryState.decades(): List<Decade> = albums.filter { it.id != MusicParser.LOOSE && (it.year ?: 0) > 1000 }.groupBy { it.year!! / 10 * 10 }
    .map { (from, all) -> Decade(from, all.sortedByDescending { it.year }) }.sortedByDescending { it.from }

/** Those you listen to most, then those you have the most of. */
internal fun List<Artist>.favouritesFirst(played: List<String>): List<Artist> {
    val place = played.withIndex().associate { (i, name) -> CoverSearch.plain(name) to i }
    return sortedWith(compareBy<Artist> { place[CoverSearch.plain(it.name)] ?: Int.MAX_VALUE }.thenByDescending { a -> a.albums.sumOf { it.songs.size } })
}

private const val ARTISTS = 20

/** What the search page shows before anything is typed. */
internal class SearchStart(val recent: List<String>, /** Releases you don't have, as albums. */ val new: List<Release>, val artists: List<Artist>, val decades: List<Decade>)

@Composable
internal fun rememberSearchStart(state: LibraryState): SearchStart {
    val container = LocalAppContainer.current
    val recent by container.settings.searched.collectAsStateWithLifecycle()
    val pages by container.history.pages.collectAsStateWithLifecycle()
    val artists by produceState(emptyList<Artist>(), state.artists, pages) {
        value = withContext(Dispatchers.Default) { state.artists.favouritesFirst(Listening.since(0, pages, state).artists.map { it.what }).take(ARTISTS) }
    }
    val decades = remember(state.albums) { state.decades() }
    val found by container.newReleases.found.collectAsStateWithLifecycle()
    val new = remember(found, state.albums) { val owned = Owned(state.albums); found.filter { it !in owned }.take(NUMBERED) }
    return remember(recent, new, artists, decades) { SearchStart(recent, new, artists, decades) }
}

internal fun LazyListScope.searchStart(start: SearchStart, actions: Actions, onSearch: (String) -> Unit, onForget: (String?) -> Unit, onRelease: (Release) -> Unit) {
    if (start.recent.isNotEmpty()) item("recent") {
        Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Recent searches", Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
            TextButton({ onForget(null) }) { Text("Clear") }
        }
    }
    items(start.recent, key = { "recent:$it" }) { q ->
        Row(Modifier.animateItem().fillMaxWidth().clickableRow { onSearch(q) }.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.History, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(q, Modifier.weight(1f).padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton({ onForget(q) }) { Icon(Icons.Rounded.Close, "Forget “$q”", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    if (start.new.size >= NUMBERED_LEAST) item("new") {
        val shown = remember(start.new) { start.new.associateBy { it.shown(it.artist) } }
        NumberedRow("New for you", shown.keys.toList()) { a -> shown[a]?.let(onRelease) }
    }
    if (start.artists.isNotEmpty()) item("your artists") {
        Column(Modifier.padding(top = if (start.recent.isEmpty()) 0.dp else 12.dp, bottom = 12.dp)) {
            RowTitle("Your artists")
            SideRow { items(start.artists, key = { it.name }) { a -> ArtistCard(a.name, a.albums.firstOrNull(), null, null) { actions.artist(a.name) } } }
        }
    }
    if (start.decades.isNotEmpty()) item("decades") {
        RowTitle("Browse by decade")
        BoxWithConstraints(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            val columns = (maxWidth / 184.dp).toInt().coerceIn(2, 6)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                start.decades.chunked(columns).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { d -> DecadeCard(d, Modifier.weight(1f)) { actions.decade(d.from) } }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
    if (start.recent.isEmpty() && start.artists.isEmpty()) item("hint") { Message("Find anything", "Songs, albums and artists, from your TorBox and your addons.") }
}

/** An artist as a round picture. [line] is what there's to say about them. */
@Composable
internal fun ArtistCard(name: String, album: Album?, song: Song?, line: String?, onClick: () -> Unit) =
    Column(Modifier.width(112.dp).clip(MaterialTheme.shapes.large).clickable(onClick = onClick).padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Cover(album, Modifier.size(104.dp), CircleShape, song)
        Text(name, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (line != null) Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

internal fun albumCount(n: Int) = if (n == 1) "1 album" else "$n albums"

@Composable
private fun Decade.covers() = albums.take(3).map { rememberCover(it) }.filterNotNull().distinct()

/** Its colour is that of its newest album, whose cover stands in the corner. */
@Composable
private fun DecadeCard(decade: Decade, modifier: Modifier, onClick: () -> Unit) {
    val first = decade.albums.first()
    Box(modifier.height(96.dp).clip(RoundedCornerShape(24.dp)).background(rememberShade(rememberCover(first), first.title)).clickable(onClick = onClick)) {
        Cover(first, Modifier.align(Alignment.BottomEnd).offset(x = 14.dp, y = 20.dp).size(86.dp).graphicsLayer { rotationZ = 14f }, RoundedCornerShape(12.dp))
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(decade.name, style = MaterialTheme.typography.titleLarge)
            Text(albumCount(decade.albums.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
        }
    }
}

/** All albums of ten years. */
@Composable
internal fun DecadeScreen(from: Int, padding: PaddingValues, actions: Actions, onBack: () -> Unit) {
    val state by LocalAppContainer.current.library.state.collectAsStateWithLifecycle()
    val decade = remember(state.albums, from) { state.decades().firstOrNull { it.from == from } ?: Decade(from, emptyList()) }
    val songs = remember(decade) { decade.albums.flatMap { it.songs } }
    val covers = decade.covers(); val grid = rememberLazyGridState()
    // It stays behind the covers of the albums, and leaves with the title.
    Box(Modifier.graphicsLayer { val gone = if (grid.firstVisibleItemIndex > 0) size.height else grid.firstVisibleItemScrollOffset.toFloat(); translationY = -gone }) { HeadHaze(covers, 320.dp) }
    LazyVerticalGrid(
        GridCells.Adaptive(328.dp), Modifier.fillMaxSize().belowStatusBar().padding(start = padding.side), grid,
        contentPadding = padding.sides(), 
    ) {
        item("title", { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.padding(horizontal = GridEdge)) {
                ScreenTitle(decade.name, onBack = onBack)
                Text("${albumCount(decade.albums.size)}  ·  ${songCount(songs.size)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (songs.isNotEmpty()) PlayRow(songs, actions, Modifier.padding(vertical = 16.dp))
            }
        }
        items(decade.albums, key = { it.id }) { AlbumBanner(it, Modifier.padding(horizontal = GridEdge, vertical = 5.dp)) { actions.album(it) } }
    }
}
