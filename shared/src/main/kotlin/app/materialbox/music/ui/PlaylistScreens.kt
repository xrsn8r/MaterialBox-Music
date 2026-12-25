package app.materialbox.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.Album
import app.materialbox.music.data.Entry
import app.materialbox.music.data.Liked
import app.materialbox.music.data.Owned
import app.materialbox.music.data.Playlist
import app.materialbox.music.data.Song
import app.materialbox.music.data.attempt
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

/** Its own picture, or else the covers of the first albums in it. */
@Composable
internal fun PlaylistCover(p: Playlist, modifier: Modifier, shape: Shape) = Box(modifier.clip(shape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
    val state by LocalAppContainer.current.library.state.collectAsStateWithLifecycle()
    val songs = remember(p.entries) { if (p.cover != null) emptyList() else p.entries.mapNotNull { it.song }.distinctBy { it.albumId }.take(4) }
    @Composable fun One(s: Song, m: Modifier) = Cover(state.album(s.albumId), m, RectangleShape, s)
    when {
        p.cover != null -> AsyncImage(p.cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        songs.size == 4 -> Column { songs.chunked(2).forEach { row -> Row { row.forEach { One(it, Modifier.weight(1f)) } } } }
        songs.isNotEmpty() -> One(songs.first(), Modifier.fillMaxSize())
        else -> Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, Modifier.fillMaxSize(0.4f), tint = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

@Composable
internal fun PlaylistRow(p: Playlist, inset: Dp, onClick: () -> Unit) = Pinnable(p) { hold -> Row(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).combinedClickable(onClick = onClick, onLongClickLabel = "Pin or unpin", onLongClick = hold).padding(horizontal = inset, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    PlaylistCover(p, Modifier.size(56.dp), MaterialTheme.shapes.small)
    Column(Modifier.weight(1f)) {
        Text(p.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val state = if (p.looking > 0) "finding songs" else p.unsure.size.takeIf { it > 0 }?.let { "$it to choose" }
        Text(listOfNotNull(songCount(p.entries.size), state).joinToString("  ·  "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (p.pinned == true) Icon(Icons.Rounded.PushPin, "Pinned", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
} }

/** Holding the playlist offers to pin or unpin it. */
@Composable
private fun Pinnable(p: Playlist, content: @Composable (hold: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.onMenuClick { open = true }) {
        content { open = true }
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.large) { PinItem(p) { open = false } }
    }
}

@Composable
private fun PinItem(p: Playlist, close: () -> Unit) {
    val playlists = LocalAppContainer.current.playlists
    val pinned = p.pinned == true
    val possible = pinned || playlists.hasRoom
    DropdownMenuItem(
        { Text(if (pinned) "Unpin from Library" else if (possible) "Pin to Library" else "Pin to Library (unpin another first)") },
        { close(); playlists.pin(p.id, !pinned) }, enabled = possible, leadingIcon = { Icon(Icons.Rounded.PushPin, null) },
    )
}

private typealias TileContent = @Composable (Modifier) -> Unit

@Composable
private fun PlaylistTile(p: Playlist, actions: Actions, size: Dp, modifier: Modifier) = Box(modifier) {
    Pinnable(p) { hold -> Tile(p.name, Modifier.fillMaxWidth(), { actions.playlist(p.id) }, hold) { PlaylistCover(p, Modifier.size(size), RectangleShape) } }
}

/** The top of the library: Liked Songs and the pinned playlists. */
@Composable
internal fun Pinned(liked: Boolean, playlists: List<Playlist>, actions: Actions, modifier: Modifier = Modifier) = Tiles(buildList {
    if (liked) add { m -> Tile("Liked Songs", m, actions.liked) { LikedCover(64.dp, RectangleShape) } }
    playlists.forEach { p -> add { m -> PlaylistTile(p, actions, 64.dp, m) } }
}, 3, modifier)

/** The top of Home: what you'd most likely want to hear, up to eight things in all. */
@Composable
internal fun Shortcuts(liked: Boolean, playlists: List<Playlist>, albums: List<Album>, actions: Actions, modifier: Modifier = Modifier) = Tiles(buildList {
    if (liked) add { m -> Tile("Liked Songs", m, actions.liked) { LikedCover(56.dp, RectangleShape) } }
    playlists.forEach { p -> add { m -> PlaylistTile(p, actions, 56.dp, m) } }
    albums.forEach { a -> add { m ->
        val spots = LocalCoverSpots.current
        var cover by remember { mutableStateOf<LayoutCoordinates?>(null) }
        Tile(a.title, m, { spots.tap(cover); actions.album(a) }) { Cover(a, Modifier.size(56.dp).onPlaced { cover = it }, RectangleShape) }
    } }
}, 4, modifier)

/** Two in a row, or [wide] on a large screen. An odd one out gets a row of its own. */
@Composable
private fun Tiles(tiles: List<TileContent>, wide: Int, modifier: Modifier) = BoxWithConstraints(modifier.fillMaxWidth()) {
    val large = maxWidth > 600.dp
    val rows = if (large) tiles.chunked(wide) else if (tiles.size % 2 == 1) listOf(tiles.take(1)) + tiles.drop(1).chunked(2) else tiles.chunked(2)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { it(Modifier.weight(1f)) }
                if (large) repeat(wide - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Tile(name: String, modifier: Modifier, onClick: () -> Unit, onHold: (() -> Unit)? = null, cover: @Composable () -> Unit) = Row(
    modifier.clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainerHigh).combinedClickable(onClick = onClick, onLongClickLabel = onHold?.let { "Pin or unpin" }, onLongClick = onHold),
    verticalAlignment = Alignment.CenterVertically,
) {
    cover()
    Text(name, Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun PlaylistScreen(id: String, padding: PaddingValues, actions: Actions, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val playlists by container.playlists.all.collectAsStateWithLifecycle()
    val p = playlists.firstOrNull { it.id == id } ?: return
    val state by container.library.state.collectAsStateWithLifecycle()
    val addons by container.addons.installed.collectAsStateWithLifecycle()
    val saved by container.offline.songs.collectAsStateWithLifecycle()
    val rows = remember(p.entries, state.songs, addons, saved) {
        val now = Liked.whereabouts(state.songs, addons, saved.filterValues { it.done }.keys)
        p.entries.map { e -> e to e.song?.let(now) }
    }
    val playable = remember(rows) { rows.mapNotNull { (_, s) -> s?.takeIf { it.second }?.first } }
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    if (editing) return EditSongs(p, padding) { editing = false }

    val first = remember(p.entries) { p.entries.firstNotNullOfOrNull { it.song } }
    val cover = p.cover ?: rememberCover(state.album(first?.albumId), first)

    ArtworkTheme(rememberArtworkSeed(cover)) {
        LazyColumn(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentPadding = padding) {
            item("head") {
                Box {
                    CoverHaze(cover, 480.dp)
                    Column(Modifier.belowStatusBar().padding(16.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { BackButton(onBack); PlaylistMenu(p, { editing = true }, onBack) }
                        PageHead(0.56f, { PlaylistCover(p, it.aspectRatio(1f), MaterialTheme.shapes.extraLarge) }) { align ->
                            Text(p.name, style = MaterialTheme.typography.headlineMedium, textAlign = align, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            if (p.entries.isNotEmpty()) Text(songCount(p.entries.size), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            p.prompt?.let { Text(it, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = align, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                            if (p.prompt != null && p.entries.isEmpty()) Message("None of its songs turned up", "Try describing it differently, or let it choose from your addons too.")
                            if (p.prompt == null && p.entries.isEmpty()) Message("No songs in it yet", "Open the menu next to any song and choose \"Add to playlist\".")
                            Spacer(Modifier.height(20.dp))
                            if (playable.isNotEmpty()) Row(Modifier.widthIn(max = 440.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { PlayButtons(playable, actions, Modifier.weight(1f)); DownloadButton(playable, Modifier.size(56.dp)) }
                        }
                        Progress(p) { choosing = it }
                    }
                }
            }
            items(rows, key = { it.first.track }) { (e, found) ->
                if (found == null) { Waiting(e) { choosing = e.track }; return@items }
                val (song, there) = found
                val album = state.album(song.albumId)
                SongRow(
                    song, { if (there) actions.play(playable, playable.indexOf(song), false) }, Modifier.alpha(if (there) 1f else 0.5f),
                    subtitle = if (there) song.artist else if (song.fromAddon) "Its addon is off or removed" else "Not in your TorBox any more",
                    onAlbum = album?.let { { actions.album(it) } }, playable = there,
                    more = { close ->
                        DropdownMenuItem({ Text("Choose another version") }, { close(); choosing = e.track }, leadingIcon = { Icon(Icons.Rounded.SwapHoriz, null) })
                        DropdownMenuItem({ Text("Remove from playlist") }, { close(); container.playlists.remove(p.id, e.track) }, leadingIcon = { Icon(Icons.Rounded.Close, null) })
                    },
                ) { Cover(album, Modifier.size(48.dp), MaterialTheme.shapes.small, song) }
            }
        }
        choosing?.let { track -> ChooseSheet(p, track, { choosing = it }) { choosing = null } }
    }
}

/** How far the search for its songs is, and what's left for you to do. */
@Composable
private fun Progress(p: Playlist, onChoose: (String) -> Unit) {
    val playlists = LocalAppContainer.current.playlists
    val problem by playlists.problem.collectAsStateWithLifecycle()
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val unsure = p.unsure
    if (p.looking > 0 || unsure.isNotEmpty()) Surface(Modifier.fillMaxWidth().padding(top = 16.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (p.looking > 0) {
                val done = p.entries.size - p.looking
                Text(problem ?: "Finding the songs: $done of ${p.entries.size}", style = MaterialTheme.typography.bodyMedium)
                if (problem == null) LinearProgressIndicator({ done.toFloat() / p.entries.size }, Modifier.fillMaxWidth())
                else TextButton({ playlists.look() }) { Text("Try again") }
            }
            if (unsure.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (unsure.size == 1) "1 song isn't certain" else "${unsure.size} songs aren't certain", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Button({ onChoose(unsure.first().track) }) { Text("Choose") }
            }
        }
    }
    if (p.hidden > 0) Text(
        "Spotify only lists the first 100 songs of a playlist, so ${p.hidden} are missing here. Put those in another playlist on Spotify, and add it from the menu above.",
        Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodySmall, color = quiet, textAlign = TextAlign.Center,
    )
}

/** A song that hasn't been found yet, or that you have to pick. */
@Composable
private fun Waiting(e: Entry, onChoose: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(enabled = e.unsure, onClick = onChoose).padding(horizontal = 16.dp).heightIn(min = 64.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Box(Modifier.size(48.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        if (e.unsure) Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.primary)
    }
    Column(Modifier.weight(1f).alpha(if (e.unsure) 1f else 0.5f)) {
        Text(e.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(e.artist, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (e.unsure) Text("Choose", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun PlaylistMenu(p: Playlist, onEdit: () -> Unit, onGone: () -> Unit) = Box {
    val container = LocalAppContainer.current
    var open by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    FilledTonalIconButton({ open = true }) { Icon(Icons.Rounded.MoreVert, "Playlist options") }
    DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.large) {
        PinItem(p) { open = false }
        if (p.entries.isNotEmpty()) DropdownMenuItem({ Text("Edit songs") }, { open = false; onEdit() }, leadingIcon = { Icon(Icons.Rounded.SwapVert, null) })
        DropdownMenuItem({ Text("Rename") }, { open = false; renaming = true }, leadingIcon = { Icon(Icons.Rounded.Edit, null) })
        if (p.sources.isNotEmpty()) DropdownMenuItem({ Text("Update from Spotify") }, {
            open = false; busy = true
            container.scope.launch { attempt { container.playlists.update(p.id) }.onFailure { problem = it.message ?: "Couldn't read this playlist." }; busy = false }
        }, enabled = !busy, leadingIcon = { Icon(Icons.Rounded.Refresh, null) })
        if (p.sources.isNotEmpty()) DropdownMenuItem({ Text("Add another Spotify link") }, { open = false; adding = true }, leadingIcon = { Icon(Icons.Rounded.Add, null) })
        if (p.unsure.isNotEmpty()) DropdownMenuItem({ Text("Look for missing songs again") }, { open = false; container.playlists.lookAgain(p.id) }, leadingIcon = { Icon(Icons.Rounded.Search, null) })
        DropdownMenuItem({ Text("Delete playlist") }, { open = false; deleting = true }, leadingIcon = { Icon(Icons.Rounded.Delete, null) })
    }
    if (deleting) AlertDialog(
        { deleting = false }, title = { Text("Delete \"${p.name}\"?") }, text = { Text("Its songs stay in your TorBox and your downloads." + if (p.sources.isEmpty()) "" else " The playlist on Spotify isn't touched.") },
        confirmButton = { TextButton({ deleting = false; onGone(); container.playlists.delete(p.id) }) { Text("Delete") } }, dismissButton = { TextButton({ deleting = false }) { Text("Keep") } },
    )
    if (adding) AddLink(p) { adding = false }
    if (renaming) NameDialog("Rename playlist", p.name, "Rename", { renaming = false }) { container.playlists.rename(p.id, it) }
    problem?.let { AlertDialog({ problem = null }, title = { Text("Couldn't update") }, text = { Text(it) }, confirmButton = { TextButton({ problem = null }) { Text("OK") } }) }
}

@Composable
private fun AddLink(p: Playlist, onDone: () -> Unit) {
    val container = LocalAppContainer.current
    var link by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDone, title = { Text("Add another Spotify link") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Its songs go at the end of \"${p.name}\".")
                TextField(link, { link = it; problem = null }, singleLine = true, placeholder = { Text("Playlist link") }, isError = problem != null, supportingText = problem?.let { { Text(it) } })
            }
        },
        confirmButton = {
            TextButton({
                busy = true
                container.scope.launch { attempt { container.playlists.import(link, p.id) }.onSuccess { onDone() }.onFailure { problem = it.message ?: "Couldn't read this playlist." }; busy = false }
            }, enabled = link.isNotBlank() && !busy) { Text(if (busy) "Reading…" else "Add") }
        },
        dismissButton = { TextButton(onDone) { Text("Cancel") } },
    )
}

/** Picks the song for one place in the playlist, then goes on to the next one that isn't certain. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChooseSheet(p: Playlist, track: String, onNext: (String) -> Unit, onDismiss: () -> Unit) =
    GlassSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { ChooseSong(p, track, onNext, onDismiss) }

@Composable
internal fun ChooseSong(p: Playlist, track: String, onNext: (String) -> Unit, onDone: () -> Unit) {
    val container = LocalAppContainer.current
    val entry = p.entries.firstOrNull { it.track == track } ?: return
    val installed by container.addons.installed.collectAsStateWithLifecycle()
    val state by container.library.state.collectAsStateWithLifecycle()
    val on = remember(installed) { installed.filter { it.on } }
    val focus = LocalFocusManager.current
    var query by remember(track) { mutableStateOf("") }
    val mine = remember(state, query) { search(state, query)?.songs.orEmpty().take(20) }
    // Songs you already have are offered from the addons too: it may be the other version you want.
    val none = remember { Owned(emptyList()) }
    val more = rememberEverywhere(on, query, none)
    val searching = query.isNotBlank()
    val songs = if (searching) (mine + more?.page?.songs.orEmpty()).distinctBy { it.id } else entry.maybe
    fun next() {
        val left = p.unsure.map { it.track }
        val after = left.drop(left.indexOf(track) + 1).firstOrNull()
        if (entry.unsure && after != null) onNext(after) else onDone()
    }
    LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(0.86f), contentPadding = PaddingValues(bottom = 24.dp)) {
        item("wanted") {
            Column(Modifier.padding(horizontal = 24.dp)) {
                val left = p.unsure
                val at = left.indexOfFirst { it.track == track }
                Text(if (at >= 0 && left.size > 1) "Which one is it?  ${at + 1} of ${left.size}" else "Which one is it?", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                Text(entry.title, style = MaterialTheme.typography.headlineSmall)
                Text(listOfNotNull(entry.artist.ifEmpty { null }, entry.durationMs.takeIf { it > 0 }?.let(::time)).joinToString("  ·  "), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                TextField(
                    query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, shape = CircleShape,
                    placeholder = { Text("Search for it") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Rounded.Close, "Clear") } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    colors = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f).let { TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, unfocusedContainerColor = it, focusedContainerColor = it) },
                )
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.End) {
                    TextButton({ container.playlists.remove(p.id, track); next() }) { Text("Leave it out") }
                    if (entry.unsure) TextButton(::next) { Text("Decide later") }
                }
            }
        }
        if (songs.isEmpty() && more?.asking != true) item("none") {
            Text(
                if (searching) "Nothing found. Try fewer words, or only the title." else "Nothing close was found. Try a search with other words.",
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 24.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
        }
        items(songs, key = { it.id }) { s -> Candidate(s, chosen = s.id == entry.song?.id) { focus.clearFocus(); container.playlists.choose(p.id, track, s); next() } }
        if (more?.asking == true) item("asking") { Busy() }
        items(more?.problems.orEmpty()) { Text(it, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun Candidate(song: Song, chosen: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    val state by LocalAppContainer.current.library.state.collectAsStateWithLifecycle()
    Cover(state.album(song.albumId), Modifier.size(48.dp), MaterialTheme.shapes.small, song)
    Column(Modifier.weight(1f)) {
        Text(song.title, style = MaterialTheme.typography.bodyLarge, color = if (chosen) MaterialTheme.colorScheme.primary else Color.Unspecified, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(listOfNotNull(song.artist, song.album.ifEmpty { null }).joinToString("  ·  "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!song.fromAddon) Text("In your TorBox", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
    }
    if (song.durationMs > 0) Text(time(song.durationMs), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
