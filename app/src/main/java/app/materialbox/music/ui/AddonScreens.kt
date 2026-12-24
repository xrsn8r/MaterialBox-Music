package app.materialbox.music.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.platform.LocalContext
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
import app.materialbox.music.data.attempt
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
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(albums, key = { "${it.addon}:${it.kind}:${it.id}" }) { a -> AlbumCard(a.shown(), { onOpen(a) }, Modifier.width(152.dp)) }
    }
}

internal fun LazyListScope.addonSongs(title: String, songs: List<Song>, actions: Actions) {
    if (songs.isEmpty()) return
    item("addon songs") { RowTitle(title) }
    itemsIndexed(songs, key = { _, s -> s.id }) { i, s -> SongRow(s, { actions.play(songs, i, false) }) { Cover(null, Modifier.size(48.dp), MaterialTheme.shapes.small, s) } }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun Busy() = Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }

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

/** An addon's link can hold a private key, so Android is told not to show it in its "copied" preview. */
private fun copyPrivately(context: Context, link: String) {
    val clip = ClipData.newPlainText("Addon link", link)
    // The name of ClipDescription.EXTRA_IS_SENSITIVE, which Android 12 doesn't have yet.
    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    // Newer versions of Android say so themselves.
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
}

/** The box for an addon's link, and the ones that are already here. */
@Composable
fun AddonSettings() {
    val context = LocalContext.current
    val container = LocalAppContainer.current
    val installed by container.addons.installed.collectAsStateWithLifecycle()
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
        Text("Music from other places, together with yours in Search and on Home. Paste an addon's manifest.json link.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        installed.forEach { a ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(a.name, style = MaterialTheme.typography.bodyLarge, color = if (a.on) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (a.on) a.host else "Off", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box {
                    var menu by remember { mutableStateOf(false) }
                    IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "More for ${a.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                    DropdownMenu(menu, { menu = false }, shape = MaterialTheme.shapes.large) {
                        DropdownMenuItem({ Text("Copy link") }, { menu = false; copyPrivately(context, a.manifest) }, leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) })
                        DropdownMenuItem({ Text("Remove") }, { menu = false; removing = a }, leadingIcon = { Icon(Icons.Rounded.Delete, null) })
                    }
                }
                Switch(a.on, { on -> container.scope.launch { container.addons.turn(a.key, on) } }, Modifier.padding(start = 4.dp).semantics { contentDescription = "Use ${a.name}" })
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
        Text("Addons are made by other people, and see what you search for and which artists Home looks for. Only use ones whose music you have the right to play.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    removing?.let { a ->
        AlertDialog(
            { removing = null }, title = { Text("Remove ${a.name}?") }, text = { Text("You'll need its link to add it again.") },
            confirmButton = { TextButton({ removing = null; container.scope.launch { container.addons.remove(a.key) } }) { Text("Remove") } },
            dismissButton = { TextButton({ removing = null }) { Text("Cancel") } },
        )
    }
}
