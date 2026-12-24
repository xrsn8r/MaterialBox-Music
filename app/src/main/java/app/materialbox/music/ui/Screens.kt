package app.materialbox.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.Album
import app.materialbox.music.data.attempt
import app.materialbox.music.data.Artist
import app.materialbox.music.data.LibraryState
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.Song
import app.materialbox.music.update.UpdateState
import kotlinx.coroutines.launch

/** What tapping things does, the same on every screen. */
class Actions(val album: (Album) -> Unit, val artist: (String) -> Unit, val play: (songs: List<Song>, start: Int, shuffle: Boolean) -> Unit, val add: () -> Unit = {}, val liked: () -> Unit = {})

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Refreshable(state: LibraryState, instead: (suspend () -> Unit)? = null, content: @Composable () -> Unit) {
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    PullToRefreshBox(
        busy || instead == null && state.refreshing && state.loaded,
        { scope.launch { if (instead == null) container.library.refresh(thorough = true) else { busy = true; try { instead() } finally { busy = false } } } },
        Modifier.fillMaxSize(),
    ) { content() }
}

/** What to show instead of the library while there isn't one. */
@Composable
private fun NoLibrary(state: LibraryState, actions: Actions) {
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    when {
        state.error != null -> Message("Couldn't load your music", state.error) { Button({ scope.launch { container.library.refresh() } }) { Text("Try again") } }
        !state.loaded || state.refreshing -> LoadingBox(Modifier.height(320.dp))
        else -> Message("No music yet", "Add an album to TorBox here or on its website. Pull down to look again.") { Button(actions.add) { Text("Add music") } }
    }
}

@Composable
internal fun HomeScreen(padding: PaddingValues, actions: Actions, onAddonAlbum: (AddonAlbum) -> Unit = {}) {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val recent = remember(state.albums, prefs?.recent) { prefs?.recent.orEmpty().mapNotNull(state::album) }
    val added = remember(state.albums) { state.albums.filter { it.id != MusicParser.LOOSE }.take(20) }
    val installed by container.addons.installed.collectAsStateWithLifecycle()
    val addons = installed.filter { it.on && it.browsable }
    // Opens with the one picked in Settings. Picking another here is just for now, and until that setting changes.
    var forNow by rememberSaveable { mutableStateOf<Pair<String?, String?>?>(null) }
    val source = forNow.let { if (it != null && it.first == prefs?.home) it.second else prefs?.home }
    val addon = addons.firstOrNull { it.key == source }
    var again by remember { mutableIntStateOf(0) }
    val answer by rememberAddonPage(addon, "", again)
    val offered = answer?.getOrNull()?.albums.orEmpty()
    val haze = rememberCover(recent.firstOrNull() ?: added.firstOrNull()).let { if (addon == null) it else offered.firstOrNull()?.coverUrl }
    Refreshable(state, addon?.let { a -> suspend { attempt { container.addons.browse(a) }.onSuccess { again++ }; Unit } }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            item {
                Box {
                    CoverHaze(haze, 320.dp)
                    Column(Modifier.statusBarsPadding()) {
                        ScreenTitle("Home", Modifier.padding(horizontal = 16.dp)) { AddButton(actions) }
                        UpdateNotice()
                        Arrivals(state.arriving, Modifier.padding(horizontal = 16.dp))
                        SourceChips(addons, addon, Modifier.padding(bottom = 8.dp)) { forNow = prefs?.home to it?.key }
                        if (addon != null) { if (offered.isNotEmpty()) AddonAlbums(offered, onAddonAlbum) }
                        else if (state.albums.isEmpty()) NoLibrary(state, actions)
                        else {
                            Button(
                                { actions.play(state.albums.flatMap { it.songs }, 0, true) },
                                Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(56.dp),
                            ) { Icon(Icons.Rounded.Shuffle, null); Spacer(Modifier.width(8.dp)); Text("Shuffle everything") }
                            if (state.error != null) Text(state.error!!, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.height(16.dp))
                            if (recent.isNotEmpty()) AlbumRow("Recently played", recent, actions)
                            else if (added.isNotEmpty()) AlbumRow("New in your TorBox", added, actions)
                        }
                    }
                }
            }
            if (addon != null) return@LazyColumn addonResults(addon, "", answer, actions, null)
            if (recent.isNotEmpty() && added.isNotEmpty()) item { AlbumRow("New in your TorBox", added, actions) }
            state.album(MusicParser.LOOSE)?.let { singles ->
                item { RowTitle("Singles") }
                items(singles.songs.take(8), key = { it.id }) { song -> CoverSongRow(song, null, { actions.play(singles.songs, singles.songs.indexOf(song), false) }, null) }
            }
        }
    }
}

/** A slim card at the top of Home when there's a newer version. */
@Composable
private fun UpdateNotice() {
    val updates = LocalAppContainer.current.updates
    val found = (updates.state.collectAsStateWithLifecycle().value as? UpdateState.Available)?.takeIf { !it.dismissed } ?: return
    Surface(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Version ${found.update.version} is ready", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            FilledTonalButton({ updates.install(found.update) }) { Text("Update") }
            IconButton({ updates.dismiss() }) { Icon(Icons.Rounded.Close, "Later") }
        }
    }
}

@Composable
fun RowTitle(text: String) = Text(text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)

@Composable
private fun AlbumRow(title: String, albums: List<Album>, actions: Actions) = Column(Modifier.padding(bottom = 8.dp)) {
    RowTitle(title)
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(albums, key = { it.id }) { AlbumCard(it, { actions.album(it) }, Modifier.width(152.dp)) }
    }
}

@Composable
private fun CoverSongRow(song: Song, album: Album?, onClick: () -> Unit, onAlbum: (() -> Unit)?, inset: Dp = 16.dp) =
    SongRow(song, onClick, onAlbum = onAlbum, inset = inset, subtitle = song.artist ?: album?.title) { Cover(album, Modifier.size(48.dp), MaterialTheme.shapes.small, song) }

/** Half the space between two covers in a grid; the grid's own sides add the rest of the page margin. */
private val GridEdge = 8.dp
private fun PaddingValues.sides() = PaddingValues(start = 16.dp - GridEdge, end = 16.dp - GridEdge, bottom = calculateBottomPadding())

private enum class Shelf(val label: String) { ALBUMS("Albums"), ARTISTS("Artists"), SONGS("Songs"), DOWNLOADED("Downloaded") }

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
private fun AddButton(actions: Actions) = FilledTonalIconButton(actions.add) { Icon(Icons.Rounded.Add, "Add music") }

@Composable
private fun OrderButton(order: Order, onPick: (Order) -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    TextButton({ open = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, "Sort by", Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(order.label) }
    DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.large) { Order.entries.forEach { o -> DropdownMenuItem({ Text(o.label) }, { open = false; onPick(o) }, trailingIcon = { if (o == order) Icon(Icons.Rounded.Check, null) }) } }
}

@Composable
fun LibraryScreen(padding: PaddingValues, actions: Actions) {
    val state by LocalAppContainer.current.library.state.collectAsStateWithLifecycle()
    val liked by LocalAppContainer.current.liked.songs.collectAsStateWithLifecycle()
    var shelf by rememberSaveable { mutableStateOf(Shelf.ALBUMS) }
    var order by rememberSaveable { mutableStateOf(Order.TITLE) }
    val saved by LocalAppContainer.current.offline.songs.collectAsStateWithLifecycle()
    val albums = remember(state.albums, order) { state.albums.inOrder(order) }
    val songs = remember(albums, order) { albums.flatMap { it.songs }.let { all -> if (order == Order.TITLE) all.sortedBy { filed(it.title) } else all } }
    val here = saved.keys
    val downloaded = remember(albums, here) { albums.filter { a -> a.songs.any { it.id in here } } }
    Refreshable(state) {
        LazyVerticalGrid(
            GridCells.Adaptive(152.dp), Modifier.fillMaxSize().statusBarsPadding(),
            contentPadding = padding.sides(), verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            fun line(key: Any, content: @Composable () -> Unit) = item(key, { GridItemSpan(maxLineSpan) }) { content() }
            line("title") { ScreenTitle("Library", Modifier.padding(horizontal = GridEdge)) { AddButton(actions) } }
            if (state.arriving.isNotEmpty()) line("arriving") { Arrivals(state.arriving, Modifier.padding(horizontal = GridEdge)) }
            if (liked.isNotEmpty()) line("liked") { LikedRow(liked.size, GridEdge, actions.liked) }
            if (state.albums.isEmpty()) { line("none") { NoLibrary(state, actions) }; return@LazyVerticalGrid }
            line("shelves") {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = GridEdge, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Shelf.entries.forEach { FilterChip(shelf == it, { shelf = it }, { Text(it.label) }, shape = CircleShape) }
                }
            }
            line("order") {
                Row(Modifier.padding(horizontal = GridEdge), verticalAlignment = Alignment.CenterVertically) {
                    val n = when (shelf) { Shelf.ALBUMS -> albums.size; Shelf.ARTISTS -> state.artists.size; Shelf.SONGS -> songs.size; Shelf.DOWNLOADED -> downloaded.sumOf { a -> a.songs.count { saved[it.id]?.done == true } } }
                    val what = when (shelf) { Shelf.ALBUMS -> "album"; Shelf.ARTISTS -> "artist"; else -> "song" }
                    Text("$n $what${if (n == 1) "" else "s"}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (shelf != Shelf.ARTISTS) OrderButton(order) { order = it } else Spacer(Modifier.height(48.dp))
                }
            }
            when (shelf) {
                Shelf.DOWNLOADED -> {
                    if (downloaded.isEmpty()) line("nothing") { Message("Nothing downloaded yet", "Open an album and tap the arrow next to Shuffle to keep it on your phone.") }
                    items(downloaded, key = { it.id }) { AlbumCard(it, { actions.album(it) }, Modifier.padding(horizontal = GridEdge)) }
                }
                Shelf.ALBUMS -> items(albums, key = { it.id }) { AlbumCard(it, { actions.album(it) }, Modifier.padding(horizontal = GridEdge)) }
                Shelf.ARTISTS -> state.artists.forEach { a -> line("artist:${a.name}") { ArtistRow(a, GridEdge) { actions.artist(a.name) } } }
                Shelf.SONGS -> items(songs, key = { it.id }, span = { GridItemSpan(maxLineSpan) }) { s ->
                    val album = state.album(s.albumId)
                    CoverSongRow(s, album, { actions.play(songs, songs.indexOf(s), false) }, { album?.let(actions.album) }, GridEdge)
                }
            }
        }
    }
}

@Composable
private fun ArtistRow(artist: Artist, inset: Dp = 16.dp, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().then(Modifier.clickableRow(onClick)).padding(horizontal = inset, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Cover(artist.albums.first(), Modifier.size(56.dp), CircleShape)
    Column {
        Text(artist.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (artist.albums.size == 1) "1 album" else "${artist.albums.size} albums", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun ArtistScreen(name: String, padding: PaddingValues, actions: Actions, onBack: () -> Unit) {
    val state by LocalAppContainer.current.library.state.collectAsStateWithLifecycle()
    val artist = state.artists.firstOrNull { it.name.equals(name, ignoreCase = true) }
    LazyVerticalGrid(GridCells.Adaptive(152.dp), Modifier.fillMaxSize().statusBarsPadding(), contentPadding = padding.sides()) {
        item("title", { GridItemSpan(maxLineSpan) }) { ScreenTitle(artist?.name ?: name, Modifier.padding(horizontal = GridEdge), onBack) }
        if (artist == null) return@LazyVerticalGrid
        item("play", { GridItemSpan(maxLineSpan) }) { PlayButtons(artist.albums.flatMap { it.songs }, actions, Modifier.padding(horizontal = GridEdge).padding(bottom = 16.dp)) }
        items(artist.albums, key = { it.id }) { AlbumCard(it, { actions.album(it) }, Modifier.padding(horizontal = GridEdge)) }
    }
}

@Composable
internal fun PlayButtons(songs: List<Song>, actions: Actions, modifier: Modifier = Modifier) = Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Button({ actions.play(songs, 0, false) }, Modifier.weight(1f).height(56.dp), contentPadding = ButtonDefaults.ButtonWithIconContentPadding) { Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text("Play") }
    FilledTonalButton({ actions.play(songs, 0, true) }, Modifier.weight(1f).height(56.dp), contentPadding = ButtonDefaults.ButtonWithIconContentPadding) { Icon(Icons.Rounded.Shuffle, null); Spacer(Modifier.width(8.dp)); Text("Shuffle") }
}

@Composable
fun AlbumScreen(id: String, padding: PaddingValues, actions: Actions, onBack: () -> Unit) {
    val state by LocalAppContainer.current.library.state.collectAsStateWithLifecycle()
    val album = state.album(id)
    if (album == null) { Column(Modifier.statusBarsPadding().padding(horizontal = 16.dp)) { ScreenTitle("Album", onBack = onBack); if (state.loaded) Message("Not in your TorBox any more", "It may have expired or been removed there.") }; return }
    AlbumPage(album, padding, actions, onBack)
}

@Composable
internal fun AlbumPage(album: Album, padding: PaddingValues, actions: Actions, onBack: () -> Unit) {
    val cover = rememberCover(album)
    ArtworkTheme(rememberArtworkSeed(cover)) {
        val discs = remember(album) { album.songs.groupBy { it.disc ?: 1 } }
        // The album's own page colour, so the haze fades into it without an edge.
        LazyColumn(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentPadding = padding) {
            item {
                Box {
                    CoverHaze(cover, 560.dp)
                    Column(Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 16.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.align(Alignment.Start)) { BackButton(onBack) }
                        Cover(album, Modifier.fillMaxWidth(0.68f), MaterialTheme.shapes.extraLarge)
                        Spacer(Modifier.height(20.dp))
                        Text(album.title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        album.artist?.let { a ->
                            Text(a, Modifier.padding(4.dp).then(if (album.fromAddon) Modifier else Modifier.clickableRow { actions.artist(a) }).padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
                        }
                        Text(
                            listOfNotNull(album.year?.toString(), songCount(album.songs.size), album.songs.map { it.format }.distinct().singleOrNull()?.ifEmpty { null }).joinToString("  ·  "),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(20.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { PlayButtons(album.songs, actions, Modifier.weight(1f)); if (!album.fromAddon) DownloadButton(album.songs, Modifier.size(56.dp)) }
                    }
                }
            }
            discs.forEach { (disc, songs) ->
                if (discs.size > 1) item("disc$disc") { Text("Disc $disc", Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(songs, key = { it.id }) { song ->
                    SongRow(song, { actions.play(album.songs, album.songs.indexOf(song), false) }, subtitle = song.artist?.takeIf { it != album.artist }) { if (album.id == MusicParser.LOOSE) Cover(album, Modifier.size(48.dp), MaterialTheme.shapes.small, song) else TrackNumber(song, it) }
                }
            }
        }
    }
}

@Composable
internal fun SearchScreen(padding: PaddingValues, actions: Actions, onAddonAlbum: (AddonAlbum) -> Unit = {}) {
    val installed by LocalAppContainer.current.addons.installed.collectAsStateWithLifecycle()
    val addons = installed.filter { it.on }
    var source by rememberSaveable { mutableStateOf<String?>(null) }
    val addon = addons.firstOrNull { it.key == source }
    val state by LocalAppContainer.current.library.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val found by remember { derivedStateOf { search(state, query) } }
    val answer by rememberAddonPage(addon, query)
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = padding) {
        item { ScreenTitle("Search", Modifier.padding(horizontal = 16.dp)) }
        item {
            TextField(
                query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true, shape = CircleShape,
                placeholder = { Text("Songs, albums and artists") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Rounded.Close, "Clear") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh, focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            )
            Spacer(Modifier.height(12.dp))
            // Asking an addon tells it what you're looking for, so that only happens once you pick it.
            SourceChips(addons, addon, Modifier.padding(bottom = 4.dp)) { source = it?.key }
        }
        if (addon != null) return@LazyColumn addonResults(addon, query, answer, Actions(actions.album, actions.artist, { songs, i, shuffled -> focus.clearFocus(); actions.play(songs, i, shuffled) })) { focus.clearFocus(); onAddonAlbum(it) }
        val r = found ?: return@LazyColumn
        if (r.albums.isEmpty() && r.artists.isEmpty() && r.songs.isEmpty()) item { Message("Nothing found", "Search looks through the music in your TorBox.") }
        items(r.artists, key = { "artist:${it.name}" }) { a -> ArtistRow(a) { focus.clearFocus(); actions.artist(a.name) } }
        if (r.albums.isNotEmpty()) item("albums") { AlbumRow("Albums", r.albums, Actions({ focus.clearFocus(); actions.album(it) }, actions.artist, actions.play)) }
        if (r.songs.isNotEmpty()) item("songs") { RowTitle("Songs") }
        itemsIndexed(r.songs, key = { _, s -> s.id }) { i, s ->
            val album = state.album(s.albumId)
            CoverSongRow(s, album, { focus.clearFocus(); actions.play(r.songs, i, false) }, { album?.let(actions.album) })
        }
    }
}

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
private fun plain(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(MARKS, "").lowercase()
