package app.materialbox.music.ui

import app.materialbox.common.rememberReorder
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.Playlist
import app.materialbox.music.data.Song

/** Opens what's needed to make a playlist or add to one, from any page and the player. */
@Stable
class PlaylistTools {
    internal var adding by mutableStateOf<List<Song>?>(null)
    internal var making by mutableStateOf<((String) -> Unit)?>(null)
    fun add(songs: List<Song>) { adding = songs }
    /** Asks for a name, and calls [then] with the new playlist's id. */
    fun make(then: (String) -> Unit) { making = then }
}

val LocalPlaylistTools = staticCompositionLocalOf<PlaylistTools?> { null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WithPlaylistTools(content: @Composable () -> Unit) {
    val tools = remember { PlaylistTools() }
    val playlists = LocalAppContainer.current.playlists
    CompositionLocalProvider(LocalPlaylistTools provides tools) { WithDetailsEditor(content) }
    tools.adding?.let { songs ->
        GlassSheet({ tools.adding = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { AddToPlaylist(songs) { tools.adding = null } }
    }
    tools.making?.let { then -> NameDialog("New playlist", "", "Create", { tools.making = null }) { then(playlists.make(it)) } }
}

/** For the menu of a song. */
@Composable
internal fun AddToPlaylistItem(song: Song, close: () -> Unit) {
    val tools = LocalPlaylistTools.current ?: return
    DropdownMenuItem({ Text("Add to playlist") }, { close(); tools.add(listOf(song)) }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null) })
}

@Composable
internal fun AddToPlaylistButton(songs: List<Song>) {
    val tools = LocalPlaylistTools.current ?: return
    FilledTonalIconButton({ tools.add(songs) }) { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to playlist") }
}

@Composable
internal fun AddToPlaylist(songs: List<Song>, onDone: () -> Unit) {
    val container = LocalAppContainer.current
    val playlists by container.playlists.all.collectAsStateWithLifecycle()
    val toast = rememberToast()
    var naming by remember { mutableStateOf(false) }
    fun added(n: Int, to: String) { toast(if (n == 1) "Added to $to" else "${songCount(n)} added to $to"); onDone() }
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item("title") {
            Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp)) {
                Text("Add to playlist", style = MaterialTheme.typography.headlineSmall)
                Text(songs.singleOrNull()?.title ?: songCount(songs.size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        item("new") {
            Line("New playlist", null, { naming = true }) {
                Surface(Modifier.size(56.dp), shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primaryContainer) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Add, null) } }
            }
        }
        items(playlists, key = { it.id }) { p ->
            val new = remember(p.entries, songs) { p.without(songs) }
            Line(
                p.name, if (new.isNotEmpty()) songCount(p.entries.size) else if (songs.size == 1) "Already in it" else "All of them are in it",
                { container.playlists.add(p.id, new); added(new.size, p.name) }, enabled = new.isNotEmpty(),
            ) { PlaylistCover(p, Modifier.size(56.dp), MaterialTheme.shapes.small) }
        }
    }
    if (naming) NameDialog("New playlist", "", "Create", { naming = false }) { container.playlists.make(it, songs); added(songs.size, it) }
}

@Composable
private fun Line(name: String, about: String?, onClick: () -> Unit, enabled: Boolean = true, cover: @Composable () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(enabled, onClick = onClick).padding(horizontal = 24.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    cover()
    Column(Modifier.weight(1f).alpha(if (enabled) 1f else 0.6f)) {
        Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (about != null) Text(about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (!enabled) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
}

@Composable
internal fun NameDialog(title: String, before: String, confirm: String, onDone: () -> Unit, onName: (String) -> Unit) {
    var name by remember { mutableStateOf(TextFieldValue(before, TextRange(0, before.length))) }
    val focus = remember { FocusRequester() }
    val given = name.text.trim()
    fun done() { if (given.isNotEmpty()) { onDone(); onName(given) } }
    AlertDialog(
        onDone, title = { Text(title) },
        text = {
            TextField(
                name, { name = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, placeholder = { Text("Name") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { done() }),
            )
            // Any earlier, and the keyboard stays away.
            val ready = LocalWindowInfo.current.isWindowFocused
            LaunchedEffect(ready) { if (ready) focus.requestFocus() }
        },
        confirmButton = { TextButton(::done, enabled = given.isNotEmpty()) { Text(confirm) } },
        dismissButton = { TextButton(onDone) { Text("Cancel") } },
    )
}

/** Puts the songs in another order, or takes some out. */
@Composable
internal fun EditSongs(p: Playlist, padding: PaddingValues, onDone: () -> Unit) {
    val container = LocalAppContainer.current
    val playlists = container.playlists
    val state by container.library.state.collectAsStateWithLifecycle()
    val entries = remember(p.entries) { p.entries.associateBy { it.track } }
    val list = rememberLazyListState()
    val rows = rememberReorder(list, remember(p.entries) { p.entries.map { it.track } }) { track, to -> playlists.move(p.id, track, to) }
    OnBack(true, onDone)
    LazyColumn(Modifier.fillMaxSize().belowStatusBar(), list, contentPadding = padding) {
        item("title") { ScreenTitle("Edit songs", Modifier.padding(horizontal = 16.dp)) { Button(onDone) { Text("Done") } } }
        items(rows.order, key = { it }) { track ->
            val e = entries[track] ?: return@items
            val at = rows.order.indexOf(track)
            fun shift(by: Int): Boolean { if (at + by !in rows.order.indices) return false; playlists.move(p.id, track, at + by); return true }
            Row(
                rows.row(this, track).fillMaxWidth().semantics { customActions = listOf(CustomAccessibilityAction("Move up") { shift(-1) }, CustomAccessibilityAction("Move down") { shift(1) }) }
                    .padding(start = 16.dp, end = 4.dp).heightIn(min = 64.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(state.album(e.song?.albumId), Modifier.size(48.dp), MaterialTheme.shapes.small, e.song)
                Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                    Text(e.song?.title ?: e.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(e.song?.artist ?: e.artist, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton({ playlists.remove(p.id, track) }) { Icon(Icons.Rounded.Close, "Remove ${e.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                Box(rows.handle(track).size(width = 48.dp, height = 64.dp), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.DragHandle, "Drag ${e.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}
