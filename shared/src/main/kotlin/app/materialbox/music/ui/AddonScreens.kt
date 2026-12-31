package app.materialbox.music.ui

import app.materialbox.music.data.AddonException
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.Addon
import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.AddonPage
import app.materialbox.music.data.Addons
import app.materialbox.music.data.Album
import app.materialbox.music.data.Owned
import app.materialbox.music.data.Song
import app.materialbox.common.attempt
import app.materialbox.music.data.merged
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Null while it's still being asked. */
internal typealias Answer<T> = Result<T>?

/** What all the addons together have for a search. */
class Everywhere(val page: AddonPage, val asking: Boolean, val problems: List<String>)

/** Asks every addon that's on once typing pauses, and shows each answer as it comes. */
@Composable
internal fun rememberEverywhere(on: List<Addon>, query: String, owned: Owned): Everywhere? {
    val addons = LocalAppContainer.current.addons
    val words = query.trim()
    if (on.isEmpty() || words.length < 2) return null
    var answers by remember(on, words) { mutableStateOf<Map<String, Result<AddonPage>>>(emptyMap()) }
    LaunchedEffect(on, words) {
        delay(500)
        on.forEach { a -> launch { val r = attempt { addons.search(a, words) }; answers = answers + (a.key to r) } }
    }
    return remember(answers, owned) { Everywhere(on.mapNotNull { answers[it.key]?.getOrNull() }.merged(owned), answers.size < on.size, on.mapNotNull { answers[it.key]?.exceptionOrNull()?.message }) }
}

@Composable
internal fun AddonAlbums(title: String, albums: List<AddonAlbum>, onOpen: (AddonAlbum) -> Unit) {
    RowTitle(title)
    SideRow {
        each(albums, key = { "${it.addon}:${it.kind}:${it.id}" }) { a -> AlbumCard(a.shown(), { onOpen(a) }, Modifier.width(cardSide())) }
    }
}

internal fun LazyListScope.addonSongs(title: String, songs: List<Song>, actions: Actions) {
    if (songs.isEmpty()) return
    item("addon songs") { RowTitle(title) }
    eachIndexed(songs, key = { s -> s.id }) { i, s -> SongRow(s, { actions.play(songs, i, false) }) { Cover(null, Modifier.size(48.dp), MaterialTheme.shapes.small, s) } }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun Busy() = Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }

internal fun AddonAlbum.shown() = Album("${Addons.PREFIX}$addon:$kind:$id", title, artist ?: if (kind == "playlist") "Playlist" else "", year, emptyList(), coverUrl = coverUrl)

@Composable
internal fun AddonAlbumScreen(of: AddonAlbum, padding: PaddingValues, actions: Actions, onOpen: (AddonAlbum) -> Unit, onBack: () -> Unit) {
    if (of.kind == "artist") return AddonArtistScreen(of, padding, actions, onOpen, onBack)
    val addons = LocalAppContainer.current.addons
    var tries by remember { mutableIntStateOf(0) }
    val answer by produceState<Answer<Album>>(addons.recent(of)?.let { Result.success(it) }, of, tries) { val had = value?.getOrNull(); if (had == null) value = null; val got = attempt { addons.album(of) }; if (got.isSuccess || had == null) value = got }
    val album = answer?.getOrNull()
    // Its cover and name are known already, so the page starts with those.
    if (answer == null || album != null && album.songs.isNotEmpty()) return AlbumPage(album ?: of.shown(), padding, actions, waiting = album == null, onBack = onBack)
    Column(Modifier.belowStatusBar().besides(padding).padding(horizontal = 16.dp)) {
        ScreenTitle(of.title, onBack = onBack)
        val now = answer
        when {
            album != null -> Message("No songs in this", "The addon has the album, but none of its songs.")
            else -> Message("That didn't work", now?.exceptionOrNull()?.message ?: "Try again in a moment.") { Button({ tries++ }) { Text("Try again") } }
        }
    }
}

/** An artist as an addon knows them. */
@Composable
private fun AddonArtistScreen(of: AddonAlbum, padding: PaddingValues, actions: Actions, onOpen: (AddonAlbum) -> Unit, onBack: () -> Unit) {
    val addons = LocalAppContainer.current.addons
    var tries by remember { mutableIntStateOf(0) }
    val answer by produceState<Answer<AddonPage>>(null, of, tries) { value = null; value = attempt { addons.artist(of) } }
    LazyColumn(Modifier.fillMaxSize().belowStatusBar(), contentPadding = padding) {
        item { ScreenTitle(of.title, Modifier.padding(horizontal = 16.dp), onBack = onBack) }
        val now = answer; val page = now?.getOrNull()
        when {
            now == null -> item { Busy() }
            page == null -> item { Message("That didn't work", now.exceptionOrNull()?.message ?: "Try again in a moment.") { Button({ tries++ }) { Text("Try again") } } }
            page.isEmpty -> item { Message("Nothing here", "The addon has no music by ${of.title}.") }
            else -> {
                if (page.albums.isNotEmpty()) item("albums") { AddonAlbums("Albums", page.albums, onOpen) }
                addonSongs("Songs", page.songs, actions)
            }
        }
    }
}

/** The box for an addon's link, and the ones that are already here. */
@Composable
fun AddonSettings() {
    val copy = rememberPrivateCopy()
    val container = LocalAppContainer.current
    val installed by container.addons.installed.collectAsStateWithLifecycle()
    var link by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Throwable?>(null) }
    val browser = LocalUriHandler.current
    fun open(page: String) { runCatching { browser.openUri(page) } }
    var removing by remember { mutableStateOf<Addon?>(null) }
    fun add() {
        if (link.isBlank() || busy) return
        busy = true; problem = null
        container.scope.launch {
            attempt { container.addons.install(link) }.onSuccess { link = "" }.onFailure { problem = it }
            busy = false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Music from other places, together with yours in Search and on Home, and lyrics. Paste an addon's manifest.json link.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (installed.size > 1) Text("When several have the same song, the one highest in this list is used. The others step in when it can't play.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val byKey = installed.associateBy { it.key }
        DragColumn(remember(installed) { installed.map { it.key } }, 12.dp, { key, to -> container.scope.launch { container.addons.move(key, to) } }) { key, handle ->
            val a = byKey[key] ?: return@DragColumn
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (installed.size > 1) Box(handle.size(width = 40.dp, height = 48.dp), contentAlignment = Alignment.CenterStart) { Icon(Icons.Rounded.DragHandle, "Drag ${a.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                Column(Modifier.weight(1f)) {
                    Text(a.name, style = MaterialTheme.typography.bodyLarge, color = if (a.on) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (!a.on) "Off" else if (a.plays) a.host else "${a.host} · Lyrics only", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box {
                    var menu by remember { mutableStateOf(false) }
                    IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "More for ${a.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                    GlassMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Copy link") }, { menu = false; copy(a.manifest) }, leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) })
                        a.setUp?.let { page -> DropdownMenuItem({ Text("Change its settings") }, { menu = false; open(page) }, leadingIcon = { Icon(Icons.Rounded.Tune, null) }) }
                        DropdownMenuItem({ Text("Remove") }, { menu = false; removing = a }, leadingIcon = { Icon(Icons.Rounded.Delete, null) })
                    }
                }
                AppSwitch(a.on, { on -> container.scope.launch { container.addons.turn(a.key, on) } }, Modifier.padding(start = 4.dp).semantics { contentDescription = "Use ${a.name}" })
            }
        }
        TextField(
            link, { link = it; problem = null }, Modifier.fillMaxWidth(), singleLine = true, shape = MaterialTheme.shapes.large,
            placeholder = { Text("https://…/manifest.json") },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }),
            colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest, focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
        )
        problem?.let { p ->
            val page = (p as? AddonException)?.setUp
            Text(p.message ?: "That didn't work.", style = MaterialTheme.typography.bodyMedium, color = if (page != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
            if (page != null) Button({ open(page) }) { Text("Set it up") }
        }
        FilledTonalButton(::add, enabled = link.isNotBlank() && !busy) { Text(if (busy) "Checking…" else "Add addon") }
        Text("Addons are made by other people, and see what you search for and play, and which artists Home looks for. For addons without a search, songs are looked up on Deezer. Only use ones whose music you have the right to play.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    removing?.let { a ->
        AlertDialog(
            { removing = null }, title = { Text("Remove ${a.name}?") }, text = { Text("You'll need its link to add it again.") },
            confirmButton = { TextButton({ removing = null; container.scope.launch { container.addons.remove(a.key) } }) { Text("Remove") } },
            dismissButton = { TextButton({ removing = null }) { Text("Cancel") } },
        )
    }
}
