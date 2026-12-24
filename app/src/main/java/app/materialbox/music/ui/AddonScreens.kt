package app.materialbox.music.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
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
import app.materialbox.music.data.attempt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Null while it's still being asked. */
internal typealias Answer<T> = Result<T>?

/** What [addon] has for [query], asked for once typing pauses. */
@Composable
internal fun rememberAddonPage(addon: Addon?, query: String, again: Int = 0): State<Answer<AddonPage>> {
    val addons = LocalAppContainer.current.addons
    val words = query.trim()
    fun ready(): Answer<AddonPage> = addon?.takeIf { words.isEmpty() }?.let(addons::browsed)?.let { Result.success(it) }
    return produceState(ready(), addon, words, again) {
        value = ready()
        if (addon == null || value != null) return@produceState
        if (words.isNotEmpty()) delay(500)
        value = attempt { if (words.isEmpty()) addons.browse(addon) else addons.search(addon, words) }
    }
}

/** Switches between your own library and the addons that are on. */
@Composable
internal fun SourceChips(addons: List<Addon>, picked: Addon?, modifier: Modifier = Modifier, onPick: (Addon?) -> Unit) {
    if (addons.isNotEmpty()) Row(modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(picked == null, { onPick(null) }, { Text("Your library") }, shape = CircleShape)
        addons.forEach { a -> FilterChip(a == picked, { onPick(a) }, { Text(a.name) }, shape = CircleShape) }
    }
}

@Composable
internal fun AddonAlbums(albums: List<AddonAlbum>, onOpen: (AddonAlbum) -> Unit) {
    RowTitle("Albums")
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(albums, key = { "${it.kind}:${it.id}" }) { a -> AlbumCard(a.shown(), { onOpen(a) }, Modifier.width(152.dp)) }
    }
}

/** [onOpen] is null when the albums are already shown above. */
internal fun LazyListScope.addonResults(addon: Addon, query: String, answer: Answer<AddonPage>, actions: Actions, onOpen: ((AddonAlbum) -> Unit)?) {
    val page = answer?.getOrNull()
    when {
        answer == null -> item("asking") { if (query.isNotBlank() || addon.browsable) Busy() }
        page == null -> item("problem") { Message("That didn't work", answer.exceptionOrNull()?.message ?: "Try again in a moment.") }
        page.isEmpty -> item("empty") { if (query.isBlank()) Message("Search ${addon.name}", "Type a song, album or artist.") else Message("Nothing found", "${addon.name} doesn't have this.") }
        else -> {
            if (page.albums.isNotEmpty() && onOpen != null) item("albums") { AddonAlbums(page.albums, onOpen) }
            if (page.songs.isNotEmpty()) item("songs") { RowTitle("Songs") }
            itemsIndexed(page.songs, key = { _, s -> s.id }) { i, s ->
                SongRow(s, { actions.play(page.songs, i, false) }) { Cover(null, Modifier.size(48.dp), MaterialTheme.shapes.small, s) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Busy() = Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }

private fun AddonAlbum.shown() = Album("${Addons.PREFIX}$addon:$kind:$id", title, artist ?: if (kind == "playlist") "Playlist" else "", year, emptyList(), coverUrl = coverUrl)

@Composable
internal fun AddonAlbumScreen(of: AddonAlbum, padding: PaddingValues, actions: Actions, onBack: () -> Unit) {
    val addons = LocalAppContainer.current.addons
    var tries by remember { mutableIntStateOf(0) }
    val answer by produceState<Answer<Album>>(null, of, tries) { value = null; value = attempt { addons.album(of) } }
    val album = answer?.getOrNull()
    if (album != null && album.songs.isNotEmpty()) return AlbumPage(album, padding, actions, onBack)
    Column(Modifier.statusBarsPadding().padding(horizontal = 16.dp)) {
        ScreenTitle(of.title, onBack = onBack)
        val now = answer
        when {
            now == null -> Busy()
            album != null -> Message("No songs in this", "The addon has the album, but none of its songs.")
            else -> Message("That didn't work", now.exceptionOrNull()?.message ?: "Try again in a moment.") { Button({ tries++ }) { Text("Try again") } }
        }
    }
}

/** The box for an addon's link, and the ones that are already here. */
@Composable
fun AddonSettings() {
    val container = LocalAppContainer.current
    val installed by container.addons.installed.collectAsStateWithLifecycle()
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    var link by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<Addon?>(null) }
    fun add() {
        if (link.isBlank() || busy) return
        busy = true; problem = null
        container.scope.launch {
            attempt { container.addons.install(link) }.onSuccess { link = "" }.onFailure { problem = it.message ?: "That didn't work." }
            busy = false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Search and stream music from other places. Paste an addon's manifest.json link.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        installed.forEach { a ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(a.name, style = MaterialTheme.typography.bodyLarge, color = if (a.on) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (a.on) a.host else "Off", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton({ removing = a }) { Icon(Icons.Rounded.Delete, "Remove ${a.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                Switch(a.on, { on -> container.scope.launch { container.addons.turn(a.key, on) } }, Modifier.padding(start = 4.dp).semantics { contentDescription = "Use ${a.name}" })
            }
        }
        val pages = installed.filter { it.on && it.browsable }
        if (pages.isNotEmpty()) Column {
            Text("Home opens with", style = MaterialTheme.typography.bodyLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val home = pages.firstOrNull { it.key == prefs?.home }
                fun pick(a: Addon?) { container.scope.launch { container.settings.setHome(a?.key) } }
                FilterChip(home == null, { pick(null) }, { Text("Your library") }, shape = CircleShape)
                pages.forEach { a -> FilterChip(a == home, { pick(a) }, { Text(a.name) }, shape = CircleShape) }
            }
        }
        TextField(
            link, { link = it; problem = null }, Modifier.fillMaxWidth(), singleLine = true, shape = MaterialTheme.shapes.large,
            placeholder = { Text("https://…/manifest.json") },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }),
            colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest, focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
        )
        problem?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        FilledTonalButton(::add, enabled = link.isNotBlank() && !busy) { Text(if (busy) "Checking…" else "Add addon") }
        Text("Addons are made by other people, and see what you search for in them. Only use ones whose music you have the right to play.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    removing?.let { a ->
        AlertDialog(
            { removing = null }, title = { Text("Remove ${a.name}?") }, text = { Text("You'll need its link to add it again.") },
            confirmButton = { TextButton({ removing = null; container.scope.launch { container.addons.remove(a.key); if (prefs?.home == a.key) container.settings.setHome(null) } }) { Text("Remove") } },
            dismissButton = { TextButton({ removing = null }) { Text("Cancel") } },
        )
    }
}
