package app.materialbox.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.Addons
import app.materialbox.music.data.Album
import app.materialbox.music.data.Artist
import app.materialbox.music.data.LibraryState
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.Owned
import app.materialbox.music.data.Smart
import app.materialbox.music.data.Song
import app.materialbox.music.data.filledFrom
import app.materialbox.music.data.isSameAs
import app.materialbox.music.data.looksPartial
import app.materialbox.music.update.UpdateState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** What tapping things does, the same on every screen. */
class Actions(val album: (Album) -> Unit, val artist: (String) -> Unit, val play: (songs: List<Song>, start: Int, shuffle: Boolean) -> Unit, val add: () -> Unit = {}, val liked: () -> Unit = {}, val playlist: (String) -> Unit = {}, val ask: () -> Unit = {}, val history: () -> Unit = {}, val smart: (Smart) -> Unit = {}, val recap: (Int) -> Unit = {}, val decade: (Int) -> Unit = {}, val releases: () -> Unit = {}, /** What music was played from, for the top of Home. */ private val played: (String) -> Unit = {}) {
    /** The same, but playing something remembers that it came from this playlist, or from Liked Songs. */
    fun from(id: String) = Actions(album, artist, { songs, start, shuffle -> play(songs, start, shuffle); played(id) }, add, liked, playlist, ask, history, smart, recap, decade, releases, played)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Refreshable(state: LibraryState, also: suspend () -> Unit = {}, content: @Composable () -> Unit) {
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
internal fun HomeScreen(padding: PaddingValues, actions: Actions, list: LazyListState, onAddonAlbum: (AddonAlbum) -> Unit = {}, /** The picks at the top, on a phone. */ front: Front? = null) {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val recent = remember(state.albums, prefs?.recent) { prefs?.recent.orEmpty().mapNotNull(state::album) }
    val added = remember(state.albums) { state.albums.filter { it.id != MusicParser.LOOSE }.take(20) }
    val liked by container.liked.songs.collectAsStateWithLifecycle()
    val playlists by container.playlists.all.collectAsStateWithLifecycle()
    val pinned = playlists.filter { it.pinned == true }
    val quick = front?.picks?.mapNotNull { it.album } ?: remember(recent, added, pinned.size, liked.isEmpty()) { (recent + added).distinctBy { it.id }.take(8 - pinned.size - if (liked.isEmpty()) 0 else 1) }
    // Rows further down only show what isn't at the top already.
    val earlier = remember(recent, quick) { recent - quick.toSet() }
    val new = remember(added, quick) { added - quick.toSet() }
    val installed by container.addons.installed.collectAsStateWithLifecycle()
    val addons = remember(installed) { installed.filter { it.on } }
    val owned = remember(state.albums) { Owned(state.albums) }
    val found by container.discovery.found.collectAsStateWithLifecycle()
    val looking by container.discovery.busy.collectAsStateWithLifecycle()
    val discover = remember(found, owned, addons) { found.toShow(owned, addons) }
    LaunchedEffect(addons, state.loaded) { if (addons.isNotEmpty() && state.loaded) container.scope.launch { container.discover() } }
    LaunchedEffect(state.loaded, prefs?.findCovers) { if (state.loaded) container.scope.launch { container.lookForReleases() } }
    // Dozens of artists take a while, so that goes on by itself.
    Refreshable(state, also = { container.scope.launch { container.lookForReleases(60 * 60_000L) }; if (addons.isNotEmpty()) container.discover(force = true) }) {
        LazyColumn(Modifier.fillMaxSize(), list, padding) {
            item {
                val title = @Composable { ScreenTitle("Home", Modifier.padding(horizontal = 16.dp)) { HistoryButton(actions); AddButton(actions) } }
                Column(if (front == null) Modifier.belowStatusBar() else Modifier) {
                    if (front != null) { FrontPager(front, actions, title); FrontPills(front); Spacer(Modifier.height(16.dp)) } else title()
                    if (front == null && (liked.isNotEmpty() || pinned.isNotEmpty() || quick.isNotEmpty())) Shortcuts(liked.isNotEmpty(), pinned, quick, actions, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
                    if (state.albums.isNotEmpty() || addons.isNotEmpty()) AskRow(state.albums, actions, quiet = front != null)
                    UpdateNotice()
                    Arrivals(state.arriving, Modifier.padding(horizontal = 16.dp))
                    if (state.albums.isEmpty()) NoLibrary(state, actions)
                    else {
                        if (state.error != null) Text(state.error!!, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        if (earlier.isNotEmpty()) AlbumRow("Recently played", earlier, actions)
                        else if (new.isNotEmpty()) AlbumRow("New in your TorBox", new, actions)
                    }
                }
            }
            item("for you") { ForYou(actions) }
            item("releases") { NewReleasesRow(actions, owned, onAddonAlbum) }
            if (earlier.isNotEmpty() && new.isNotEmpty()) item { AlbumRow("New in your TorBox", new, actions) }
            items(discover.rows, key = { "discover:${it.title}" }) { AddonAlbums(it.title, it.albums, onAddonAlbum) }
            if (discover.isEmpty && looking) item("looking") { RowTitle("Discover"); Busy() }
            addonSongs("Songs to discover", discover.songs, actions)
            state.album(MusicParser.LOOSE)?.let { singles ->
                item { RowTitle("Singles") }
                items(singles.songs.take(8), key = { it.id }) { song -> CoverSongRow(song, null, { actions.play(singles.songs, singles.songs.indexOf(song), false) }, null) }
            }
        }
    }
}

/** Asking for a playlist, and playing anything at all. */
@Composable
private fun AskRow(albums: List<Album>, actions: Actions, /** Nothing here stands out. */ quiet: Boolean) = Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Surface(actions.ask, Modifier.weight(1f).height(56.dp), shape = CircleShape, color = seeThrough()) {
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary)
            Text("Describe a playlist", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
    if (albums.isEmpty()) return@Row
    if (quiet) Surface({ actions.play(albums.flatMap { it.songs }, 0, true) }, Modifier.size(56.dp), shape = CircleShape, color = seeThrough(), contentColor = MaterialTheme.colorScheme.primary) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Shuffle, "Shuffle everything") } }
    else FilledIconButton({ actions.play(albums.flatMap { it.songs }, 0, true) }, Modifier.size(56.dp)) { Icon(Icons.Rounded.Shuffle, "Shuffle everything") }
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
    SideRow {
        items(albums, key = { it.id }) { AlbumCard(it, { actions.album(it) }, Modifier.width(152.dp)) }
    }
}

@Composable
private fun CoverSongRow(song: Song, album: Album?, onClick: () -> Unit, onAlbum: (() -> Unit)?, inset: Dp = 16.dp) =
    SongRow(song, onClick, onAlbum = onAlbum, inset = inset, subtitle = song.artist ?: album?.title) { Cover(album, Modifier.size(48.dp), MaterialTheme.shapes.small, song) }

/** Half the space between two covers in a grid; the grid's own sides add the rest of the page margin. */
internal val GridEdge = 8.dp
internal fun PaddingValues.sides() = PaddingValues(start = 16.dp - GridEdge, end = 16.dp - GridEdge, bottom = calculateBottomPadding())

private enum class Shelf(val label: String) { ALBUMS("Albums"), ARTISTS("Artists"), SONGS("Songs"), PLAYLISTS("Playlists"), DOWNLOADED("Downloaded") }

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
    GlassMenu(open, { open = false }) { Order.entries.forEach { o -> DropdownMenuItem({ Text(o.label) }, { open = false; onPick(o) }, trailingIcon = { if (o == order) Icon(Icons.Rounded.Check, null) }) } }
}

@Composable
fun LibraryScreen(padding: PaddingValues, actions: Actions, grid: LazyGridState = rememberLazyGridState()) {
    val state by LocalAppContainer.current.library.state.collectAsStateWithLifecycle()
    val liked by LocalAppContainer.current.liked.songs.collectAsStateWithLifecycle()
    val playlists by LocalAppContainer.current.playlists.all.collectAsStateWithLifecycle()
    val made by LocalAppContainer.current.made.collectAsStateWithLifecycle()
    var shelf by rememberSaveable { mutableStateOf(Shelf.ALBUMS) }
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
    Refreshable(state) {
        LazyVerticalGrid(
            GridCells.Adaptive(152.dp), Modifier.fillMaxSize().belowStatusBar(), grid,
            contentPadding = padding.sides(), verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            fun line(key: Any, content: @Composable () -> Unit) = item(key, { GridItemSpan(maxLineSpan) }) { content() }
            line("title") { ScreenTitle("Library", Modifier.padding(horizontal = GridEdge)) { AddButton(actions) } }
            if (state.arriving.isNotEmpty()) line("arriving") { Arrivals(state.arriving, Modifier.padding(horizontal = GridEdge)) }
            val pinned = playlists.filter { it.pinned == true }
            if (liked.isNotEmpty() || pinned.isNotEmpty()) line("pinned") { Pinned(liked.isNotEmpty(), pinned, actions, Modifier.padding(horizontal = GridEdge).padding(bottom = 8.dp)) }
            if (state.albums.isEmpty() && added.isEmpty() && playlists.isEmpty()) { line("none") { NoLibrary(state, actions) }; return@LazyVerticalGrid }
            line("shelves") {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = GridEdge, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Shelf.entries.forEach { FilterChip(shelf == it, { shelf = it }, { Text(it.label) }, shape = CircleShape) }
                }
            }
            line("order") {
                Row(Modifier.padding(horizontal = GridEdge), verticalAlignment = Alignment.CenterVertically) {
                    val n = when (shelf) { Shelf.ALBUMS -> albums.size; Shelf.ARTISTS -> state.artists.size; Shelf.SONGS -> songs.size; Shelf.PLAYLISTS -> playlists.size; Shelf.DOWNLOADED -> downloaded.sumOf { a -> a.songs.count { saved[it.id]?.done == true } } }
                    val what = when (shelf) { Shelf.ALBUMS -> "album"; Shelf.ARTISTS -> "artist"; Shelf.PLAYLISTS -> "playlist"; else -> "song" }
                    Text("$n $what${if (n == 1) "" else "s"}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (shelf != Shelf.ARTISTS && shelf != Shelf.PLAYLISTS) OrderButton(order) { order = it } else Spacer(Modifier.height(48.dp))
                }
            }
            when (shelf) {
                Shelf.PLAYLISTS -> {
                    playlists.forEach { p -> line("playlist:${p.id}") { PlaylistRow(p, GridEdge) { actions.playlist(p.id) } } }
                    line("new") {
                        val tools = LocalPlaylistTools.current
                        val buttons = @Composable { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (tools != null) FilledTonalButton({ tools.make(actions.playlist) }) { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("New playlist") }
                            TextButton(actions.add) { Text("Import from Spotify") }
                        } }
                        if (playlists.isEmpty()) Message("No playlists yet", "Make one from any songs you like, or paste the link of a public Spotify playlist.") { buttons() }
                        else Box(Modifier.padding(horizontal = GridEdge, vertical = 8.dp)) { buttons() }
                    }
                    line("smart") { Text("These fill themselves", Modifier.padding(horizontal = GridEdge).padding(top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium.copy(fontFamily = HeaderFont)) }
                    Smart.entries.forEach { s -> line("smart:$s") { SmartRow(s, made?.lists?.get(s).orEmpty(), state, GridEdge) { actions.smart(s) } } }
                }
                Shelf.DOWNLOADED -> {
                    if (downloaded.isEmpty()) line("nothing") { Message("Nothing downloaded yet", "Open an album and tap the arrow next to Shuffle to keep it on your $thisDevice.") }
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
        Text(albumCount(artist.albums.size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun PlayButtons(songs: List<Song>, actions: Actions, modifier: Modifier = Modifier) = Row(modifier.widthIn(max = 440.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Button({ actions.play(songs, 0, false) }, Modifier.weight(1f).height(56.dp), contentPadding = ButtonDefaults.ButtonWithIconContentPadding) { Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text("Play") }
    FilledTonalButton({ actions.play(songs, 0, true) }, Modifier.weight(1f).height(56.dp), contentPadding = ButtonDefaults.ButtonWithIconContentPadding) { Icon(Icons.Rounded.Shuffle, null); Spacer(Modifier.width(8.dp)); Text("Shuffle") }
}

/** Albums with songs from addons that are on the phone, or on their way. They can be opened without a connection. */
@Composable
private fun rememberDownloadedFromAddons(): List<Album> {
    val container = LocalAppContainer.current
    val songs by container.addons.songs.collectAsStateWithLifecycle()
    val saved by container.offline.songs.collectAsStateWithLifecycle()
    return remember(songs, saved.keys) { Addons.albums(songs.values.filter { it.id in saved }) }
}

@Composable
fun AlbumScreen(id: String, padding: PaddingValues, actions: Actions, onBack: () -> Unit) {
    val state by LocalAppContainer.current.library.state.collectAsStateWithLifecycle()
    val added = rememberDownloadedFromAddons()
    val album = state.album(id) ?: added.firstOrNull { it.id == id }
    if (album == null && id.startsWith(Addons.PREFIX)) { Column(Modifier.belowStatusBar().padding(horizontal = 16.dp)) { ScreenTitle("Album", onBack = onBack); Message("Nothing downloaded here any more", "You can still find it in its addon.") }; return }
    if (album == null) { Column(Modifier.belowStatusBar().padding(horizontal = 16.dp)) { ScreenTitle("Album", onBack = onBack); if (state.loaded) Message("Not in your TorBox any more", "It may have expired or been removed there.") }; return }
    val addons = LocalAppContainer.current.addons
    val installed by addons.installed.collectAsStateWithLifecycle()
    val partial = album.looksPartial && album.artist != null
    // What was downloaded shows right away and without a connection; the addons may know the rest.
    val whole by produceState<Album?>(null, album, installed) { value = if (partial) addons.whole(album) else null }
    val filled = remember(album, whole, added) { if (!partial) null else (whole ?: added.firstOrNull { album.isSameAs(it.title, it.artist) })?.let { album.filledFrom(it) } }
    AlbumPage(filled ?: album, padding, actions, onBack)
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
                    Column(Modifier.belowStatusBar().padding(horizontal = 16.dp, vertical = 16.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { BackButton(onBack); Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { EditAlbumButton(album); AddToPlaylistButton(album.songs) } }
                        PageHead(0.68f, { MovingCover(album, it.onPlaced(LocalPageCover.current), MaterialTheme.shapes.extraLarge) }) { align ->
                            Text(album.title, style = MaterialTheme.typography.headlineMedium, textAlign = align, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            album.artist?.let { a ->
                                Text(a, Modifier.padding(vertical = 4.dp).offset(x = if (align == TextAlign.Start) (-8).dp else 0.dp).clickableRow { actions.artist(a) }.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, textAlign = align)
                            }
                            Text(
                                listOfNotNull(album.year?.toString(), songCount(album.songs.size), album.songs.map { it.format }.distinct().singleOrNull()?.ifEmpty { null }).joinToString("  ·  "),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val lent = if (album.fromAddon) 0 else album.songs.count { it.fromAddon }
                            if (lent > 0) Text("${album.songs.size - lent} from your TorBox, $lent from your addons", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(20.dp))
                            Row(Modifier.widthIn(max = 440.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { PlayButtons(album.songs, actions, Modifier.weight(1f)); DownloadButton(album.songs, Modifier.size(56.dp)) }
                        }
                    }
                }
            }
            discs.forEach { (disc, songs) ->
                if (discs.size > 1) item("disc$disc") { Text("Disc $disc", Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(songs, key = { it.id }) { song ->
                    SongRow(song, { actions.play(album.songs, album.songs.indexOf(song), false) }, subtitle = song.artist?.takeIf { it != album.artist }) { if (album.id == MusicParser.LOOSE || Addons.isMixed(album.id)) Cover(album, Modifier.size(48.dp), MaterialTheme.shapes.small, song) else TrackNumber(song, it) }
                }
            }
        }
    }
}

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
            TextField(
                query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true, shape = CircleShape,
                placeholder = { Text("Songs, albums and artists") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Rounded.Close, "Clear") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { done() }),
                colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, unfocusedContainerColor = seeThrough(), focusedContainerColor = seeThrough()),
            )
            Spacer(Modifier.height(16.dp))
        }
        val r = found ?: return@LazyColumn searchStart(start, actions, { focus.clearFocus(); query = it }) { q -> container.scope.launch { container.settings.forgetSearch(q) } }
        val none = r.albums.isEmpty() && r.artists.isEmpty() && r.songs.isEmpty()
        if (none && (more == null || more.page.isEmpty && !more.asking && more.problems.isEmpty())) item { Message("Nothing found", if (addons.isEmpty()) "Search looks through the music in your TorBox." else "It's not in your TorBox or your addons.") }
        items(r.artists, key = { "artist:${it.name}" }) { a -> ArtistRow(a) { done(); actions.artist(a.name) } }
        if (r.albums.isNotEmpty()) item("albums") { AlbumRow("Albums", r.albums, Actions({ done(); actions.album(it) }, actions.artist, actions.play)) }
        if (more != null && more.page.albums.isNotEmpty()) item("addon albums") { AddonAlbums(if (r.albums.isEmpty()) "Albums" else "Albums from your addons", more.page.albums) { done(); onAddonAlbum(it) } }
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
private fun plain(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(MARKS, "").lowercase()
