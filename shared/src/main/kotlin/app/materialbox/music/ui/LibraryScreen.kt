package app.materialbox.music.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.Addons
import app.materialbox.music.data.Album
import app.materialbox.music.data.Artist
import app.materialbox.music.data.Smart
import app.materialbox.music.data.isSameAs
import app.materialbox.music.data.looksPartial

private enum class Shelf(val label: String) { LIKED("Liked"), ALBUMS("Albums"), PLAYLISTS("Playlists"), ARTISTS("Artists"), SONGS("Songs"), DOWNLOADED("Offline") }

enum class Order(val label: String) { TITLE("Title"), ARTIST("Artist"), NEWEST("Newest first"), ADDED("Recently added") }

/** Without "The" and accents, so "The Meadowlarks" is under M. */
private fun filed(s: String?) = s?.let { plain(it).removePrefix("the ") } ?: "\uffff"

fun List<Album>.inOrder(order: Order): List<Album> = when (order) {
    Order.TITLE -> sortedBy { filed(it.title) }
    Order.ARTIST -> sortedWith(compareBy<Album> { filed(it.artist) }.thenBy { it.year ?: 0 }.thenBy { filed(it.title) })
    Order.NEWEST -> sortedWith(compareByDescending<Album> { it.year ?: 0 }.thenBy { filed(it.title) })
    Order.ADDED -> sortedByDescending { it.addedAt }
}

@Composable
private fun OrderButton(order: Order, onPick: (Order) -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    TextButton({ open = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, "Sort by", Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(order.label) }
    GlassMenu(open, { open = false }) { Order.entries.forEach { o -> DropdownMenuItem({ Text(o.label) }, { open = false; onPick(o) }, trailingIcon = { if (o == order) Icon(Icons.Rounded.Check, null) }) } }
}

@Composable
fun LibraryScreen(padding: PaddingValues, actions: Actions, grid: LazyGridState = rememberLazyGridState(), /** Another part of it, with a place of its own. */ onGrid: (LazyGridState) -> Unit = {}) {
    val state by LocalAppContainer.current.library.state.collectAsStateWithLifecycle()
    val liked by LocalAppContainer.current.liked.songs.collectAsStateWithLifecycle()
    val playlists by LocalAppContainer.current.playlists.all.collectAsStateWithLifecycle()
    val made by LocalAppContainer.current.made.collectAsStateWithLifecycle()
    val glass = LocalLiquidGlass.current
    var picked by rememberSaveable { mutableStateOf(Shelf.ALBUMS) }
    // The other style has a tile for what you liked.
    val shelf = if (glass || picked != Shelf.LIKED) picked else Shelf.ALBUMS
    var order by rememberSaveable { mutableStateOf(Order.TITLE) }
    val saved by LocalAppContainer.current.offline.songs.collectAsStateWithLifecycle()
    val albums = remember(state.albums, order) { state.albums.inOrder(order) }
    val songs = remember(albums, order) { albums.flatMap { it.songs }.let { all -> if (order == Order.TITLE) all.sortedBy { filed(it.title) } else all } }
    val here = saved.keys
    val added = rememberDownloadedFromAddons()
    val downloaded = remember(albums, here, added, order) {
        // The rest of an album that's partly in TorBox belongs to that one.
        val (rest, others) = added.partition { a -> albums.any { it.looksPartial && it.isSameAs(a.title, a.artist) } }
        (albums.filter { a -> a.songs.any { it.id in here } || a.looksPartial && rest.any { a.isSameAs(it.title, it.artist) } } + others).inOrder(order)
    }
    val kept = if (glass) rememberKept(liked, state) else emptyList()
    val columns = (pageWidth() / 190.dp).toInt().coerceAtLeast(2)
    val title = @Composable { ScreenTitle("Library", Modifier.padding(horizontal = GridEdge)) {
        if (state.albums.isNotEmpty()) FilledTonalIconButton({ actions.play(state.albums.flatMap { it.songs }, 0, true) }) { Icon(Icons.Rounded.Shuffle, "Shuffle everything") }
        if (glass) FilledTonalIconButton(actions.history) { Icon(Icons.Rounded.History, "Listening history") }
        RefreshButton(); AddButton(actions)
    } }
    fun LazyGridScope.line(key: Any, content: @Composable () -> Unit) = item(key, { GridItemSpan(maxLineSpan) }) { content() }
    fun LazyGridScope.part(shelf: Shelf) {
        if (shelf != Shelf.LIKED || kept.isNotEmpty()) line("order") {
            Row(Modifier.padding(horizontal = GridEdge), verticalAlignment = Alignment.CenterVertically) {
                val n = when (shelf) { Shelf.ALBUMS -> albums.size; Shelf.ARTISTS -> state.artists.size; Shelf.SONGS -> songs.size; Shelf.LIKED -> kept.size; Shelf.PLAYLISTS -> playlists.size; Shelf.DOWNLOADED -> downloaded.sumOf { a -> a.songs.count { saved[it.id]?.done == true } } }
                val what = when (shelf) { Shelf.ALBUMS -> "album"; Shelf.ARTISTS -> "artist"; Shelf.PLAYLISTS -> "playlist"; else -> "song" }
                Text("$n $what${if (n == 1) "" else "s"}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (shelf == Shelf.LIKED) TextButton({ kept.filter { it.second }.map { it.first }.takeIf { it.isNotEmpty() }?.let { actions.from(Pick.LIKED).play(it, 0, true) } }) { Icon(Icons.Rounded.Shuffle, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Shuffle") }
                else if (shelf != Shelf.ARTISTS && shelf != Shelf.PLAYLISTS) OrderButton(order) { order = it } else Spacer(Modifier.height(48.dp))
            }
        }
        when (shelf) {
            Shelf.LIKED -> {
                if (kept.isEmpty()) line("nothing liked") { Message("No liked songs yet", "Tap the star on any song to save it here.", icon = Icons.Rounded.StarBorder) }
                val playable = kept.filter { it.second }.map { it.first }; val from = actions.from(Pick.LIKED)
                each(kept, key = { "liked:${it.first.id}" }, span = { GridItemSpan(maxLineSpan) }) { (s, there) -> KeptSongRow(s, there, state.album(s.albumId), playable, from) }
            }
            Shelf.PLAYLISTS -> {
                if (glass) playlists.sortedBy { it.pinned != true }.forEach { p -> line("playlist:${p.id}") { PlaylistLine(p) { actions.playlist(p.id) } } }
                else each(playlists, key = { "playlist:${it.id}" }) { p -> PlaylistBanner(p, BannerRoom) { actions.playlist(p.id) } }
                line("new") {
                    val tools = LocalPlaylistTools.current
                    val buttons = @Composable { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (tools != null) FilledTonalButton({ tools.make(actions.playlist) }) { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("New playlist") }
                        TextButton(actions.add) { Text("Import from Spotify") }
                    } }
                    if (playlists.isEmpty()) Message("No playlists yet", "Make one from any songs you like, or paste the link of a public Spotify playlist.", icon = Icons.AutoMirrored.Rounded.QueueMusic) { buttons() }
                    else Box(Modifier.padding(horizontal = GridEdge, vertical = 8.dp)) { buttons() }
                }
                line("smart") { Text("These fill themselves", Modifier.padding(horizontal = GridEdge).padding(top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium) }
                Smart.entries.forEach { s -> line("smart:$s") { SmartRow(s, made?.lists?.get(s).orEmpty(), state, GridEdge) { actions.smart(s) } } }
            }
            Shelf.DOWNLOADED -> {
                if (downloaded.isEmpty()) line("nothing") { Message("Nothing downloaded yet", "Open an album and tap the arrow next to Shuffle to keep it on your $thisDevice.", icon = Icons.Rounded.Download) }
                if (glass) each(downloaded, key = { it.id }) { AlbumCard(it, { actions.album(it) }, CardRoom) }
                else each(downloaded, key = { it.id }) { AlbumBanner(it, BannerRoom) { actions.album(it) } }
            }
            Shelf.ALBUMS -> if (glass) each(albums, key = { it.id }) { AlbumCard(it, { actions.album(it) }, CardRoom) } else eachIndexed(albums, key = { a -> a.id }) { i, a -> AlbumBanner(a, BannerRoom, if (i == 0 && isPhone) ({ actions.play(a.songs, 0, false) }) else null) { actions.album(a) } }
            Shelf.ARTISTS -> state.artists.forEach { a -> line("artist:${a.name}") { ArtistRow(a, GridEdge) { actions.artist(a.name) } } }
            Shelf.SONGS -> each(songs, key = { it.id }, span = { GridItemSpan(maxLineSpan) }) { s ->
                val album = state.album(s.albumId)
                CoverSongRow(s, album, { actions.play(songs, songs.indexOf(s), false) }, { album?.let(actions.album) }, GridEdge)
            }
        }
    }
    val cells = if (glass) GridCells.Fixed(columns) else GridCells.Adaptive(328.dp)
    val empty = state.albums.isEmpty() && added.isEmpty() && playlists.isEmpty()
    Refreshable(state) {
        if (glass && !empty) Slides(GlassShelves, shelf, { picked = it }, cells, padding, grid, onGrid, { title(); if (state.arriving.isNotEmpty()) Arrivals(state.arriving, Modifier.padding(horizontal = GridEdge)) }) { part(it) }
        else LazyVerticalGrid(cells, Modifier.fillMaxSize().belowStatusBar(), grid, contentPadding = padding.sides(), verticalArrangement = Arrangement.spacedBy(0.dp)) {
            line("title") { title() }
            if (state.arriving.isNotEmpty()) line("arriving") { Arrivals(state.arriving, Modifier.padding(horizontal = GridEdge)) }
            val pinned = playlists.filter { it.pinned == true }
            if (!glass && (liked.isNotEmpty() || pinned.isNotEmpty())) line("pinned") { Pinned(liked.isNotEmpty(), pinned, actions, Modifier.padding(horizontal = GridEdge).padding(bottom = 8.dp)) }
            if (empty) { line("none") { NoLibrary(state, actions) }; return@LazyVerticalGrid }
            line("shelves") { Pills(Shelf.entries.filter { it != Shelf.LIKED }.map { it to it.label }, shelf, Modifier.padding(vertical = 4.dp), GridEdge) { picked = it } }
            part(shelf)
        }
    }
}

/**
 * The parts of the library beside each other. The bar above them picks one, and it slides in from its side. What's above
 * the parts is only there once, and scrolls along with the one that's open.
 */
@Composable
private fun Slides(all: List<Shelf>, shelf: Shelf, onPick: (Shelf) -> Unit, cells: GridCells, padding: PaddingValues, first: LazyGridState, onGrid: (LazyGridState) -> Unit, above: @Composable () -> Unit, part: LazyGridScope.(Shelf) -> Unit) {
    val began = remember { shelf }
    val grids = all.associateWith { s -> if (s == began) first else rememberSaveable(s, saver = LazyGridState.Saver) { LazyGridState() } }
    val now = grids.getValue(shelf); var tall by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(now) { onGrid(now) }
    fun up(g: LazyGridState) = if (g.firstVisibleItemIndex > 0) tall else g.firstVisibleItemScrollOffset.coerceAtMost(tall)
    Box(Modifier.fillMaxSize().belowStatusBar().clipToBounds()) {
        // An empty row at the start would count as scrolled past.
        if (tall > 0) AnimatedContent(shelf, Modifier.fillMaxSize(), transitionSpec = {
            val side = if (all.indexOf(targetState) > all.indexOf(initialState)) 1 else -1; val move = spring(1f, 520f, IntOffset.VisibilityThreshold)
            slideInHorizontally(move) { it * side } togetherWith slideOutHorizontally(move) { -it * side } using null
        }, label = "part") { s ->
            LazyVerticalGrid(cells, Modifier.fillMaxSize(), grids.getValue(s), contentPadding = padding.sides(), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                item("above", { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(with(LocalDensity.current) { tall.toDp() })) }
                part(s)
            }
        }
        Column(Modifier.offset { IntOffset(0, -up(now)) }.onSizeChanged { tall = it.height }.scrollable(now, Orientation.Vertical, reverseDirection = true).padding(padding.sides().only())) {
            above()
            GlassSegments(all.map { it to it.label }, shelf, Modifier.padding(horizontal = GridEdge).padding(top = 2.dp, bottom = 6.dp)) { to ->
                // What's above stays where it is, unless the other one is further down anyway.
                if (to != shelf) { val g = grids.getValue(to); if (up(g) != up(now) || g.firstVisibleItemIndex > 0) g.requestScrollToItem(0, up(now)); onPick(to) }
            }
        }
    }
}

/** Without what's above and below. */
@Composable
private fun PaddingValues.only(): PaddingValues { val d = LocalLayoutDirection.current; return PaddingValues(start = calculateStartPadding(d), end = calculateEndPadding(d)) }

/** In the order of the glass bar. */
private val GlassShelves = listOf(Shelf.LIKED, Shelf.ALBUMS, Shelf.ARTISTS, Shelf.PLAYLISTS, Shelf.SONGS, Shelf.DOWNLOADED)

private val CardRoom = Modifier.padding(horizontal = GridEdge, vertical = 6.dp)
private val BannerRoom = Modifier.padding(horizontal = GridEdge, vertical = 5.dp)

/** Albums with songs from addons that are on the phone, or on their way. They can be opened without a connection. */
@Composable
internal fun rememberDownloadedFromAddons(): List<Album> {
    val container = LocalAppContainer.current
    val songs by container.addons.songs.collectAsStateWithLifecycle()
    val saved by container.offline.songs.collectAsStateWithLifecycle()
    return remember(songs, saved.keys) { Addons.albums(songs.values.filter { it.id in saved }) }
}
