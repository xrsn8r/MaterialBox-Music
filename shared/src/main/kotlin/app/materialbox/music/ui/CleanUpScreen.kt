package app.materialbox.music.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.Album
import app.materialbox.music.data.CleanUp
import app.materialbox.music.data.Copies
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.attempt
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Albums that are here twice, miss songs or lack details. */
@Composable
internal fun CleanUpScreen(padding: PaddingValues, actions: Actions, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val editor = LocalDetailsEditor.current
    val library by container.library.state.collectAsStateWithLifecycle()
    val covers by container.library.covers.collectAsStateWithLifecycle()
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val state by container.cleanUp.state.collectAsStateWithLifecycle()
    LaunchedEffect(library.albums, prefs?.findCovers) { container.scope.launch { container.lookForGaps() } }
    val copies by produceState<List<Copies>?>(null, library.albums) { value = withContext(Dispatchers.Default) { CleanUp.copies(library.albums) } }
    val bare by produceState(emptyList<Album>(), library.albums, covers) { value = withContext(Dispatchers.IO) { library.albums.filter { it.id != MusicParser.LOOSE && (it.artist == null || container.library.hasNoCover(it)) } } }
    val twice = copies.orEmpty().filter { it.key !in state.hidden }
    val gaps = state.gaps.mapNotNull { g -> library.album(g.album.id)?.let { g.copy(album = it) } }.filter { it.key !in state.hidden }
    val plain = bare.filter { "bare ${it.id}" !in state.hidden }
    fun hide(key: String) { container.scope.launch { container.cleanUp.hide(key) } }
    var removing by remember { mutableStateOf<Pair<Album, Album>?>(null) }
    LazyColumn(Modifier.fillMaxSize().belowStatusBar(), contentPadding = padding) {
        item("title") { ScreenTitle("Clean up", Modifier.padding(horizontal = 16.dp), onBack) }
        if (twice.isNotEmpty()) {
            item("twice") { Heading("Albums you have twice", "Removing a copy deletes it from your TorBox. Your stars and playlists go on with the one you keep.") }
            items(twice, key = { it.key }) { c ->
                Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.padding(vertical = 8.dp)) {
                        c.albums.forEachIndexed { i, a -> Line(a, listOfNotNull("Best copy".takeIf { i == 0 }, about(a)).joinToString("  ·  "), "Remove", { actions.album(a) }) { removing = a to c.albums.first { it.id != a.id } } }
                        TextButton({ hide(c.key) }, Modifier.align(Alignment.End).padding(end = 8.dp)) { Text(if (c.albums.size == 2) "Keep both" else "Keep all") }
                    }
                }
            }
        }
        if (gaps.isNotEmpty()) {
            item("gaps") { Heading("Albums with missing songs", "Compared with Deezer's list. Open one to play the missing songs from your addons, if they have them.") }
            items(gaps, key = { it.key }) { g -> Line(g.album, "${g.total - g.missing.size} of ${g.total} songs  ·  Missing: ${g.missing.joinToString()}", "Hide", { actions.album(g.album) }) { hide(g.key) } }
        }
        if (plain.isNotEmpty()) {
            item("bare") { Heading("Albums without all their details", "Tap one to fill in the artist or choose a cover.") }
            items(plain, key = { "bare ${it.id}" }) { a -> Line(a, if (a.artist == null) "No artist" else "No cover", "Hide", { editor?.edit(a) }) { hide("bare ${a.id}") } }
        }
        val quiet = when {
            prefs?.findCovers == false -> "To find missing songs too, turn on “Look up covers and names” in Settings."
            state.left > 0 -> "Checking for missing songs, ${state.left} albums to go…"
            state.problem -> "Not every album could be checked for missing songs. It's tried again next time."
            else -> null
        }
        if (copies != null && twice.isEmpty() && gaps.isEmpty() && plain.isEmpty() && state.left == 0) item("none") { Message(if (quiet == null) "All tidy" else "Nothing to tidy so far", "Albums you have twice, or that miss songs or details, show up here.") }
        if (quiet != null) item("quiet") { Text(quiet, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    removing?.let { (album, keep) -> RemoveDialog(album, keep) { removing = null } }
}

@Composable
private fun Heading(title: String, about: String) = Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp)) {
    Text(title, style = MaterialTheme.typography.titleLarge)
    Text(about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy")
private fun about(a: Album) = listOfNotNull(
    songCount(a.songs.size), a.songs.map { it.format }.distinct().singleOrNull()?.ifEmpty { null }, a.songs.sumOf { it.size }.takeIf { it > 0 }?.let(::fileSize),
    // The start of TorBox's date and time.
    runCatching { LocalDate.parse(a.addedAt.take(10)).format(DAY) }.getOrNull()?.let { "added $it" },
).joinToString("  ·  ")

@Composable
private fun Line(album: Album, about: String, action: String, onClick: () -> Unit, onAction: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 80.dp).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Cover(album, Modifier.size(56.dp), MaterialTheme.shapes.medium)
    Column(Modifier.weight(1f)) {
        Text(album.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        album.artist?.let { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    TextButton(onAction) { Text(action) }
}

@Composable
private fun RemoveDialog(album: Album, keep: Album, onDone: () -> Unit) {
    val container = LocalAppContainer.current; val toast = rememberToast()
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    fun remove() {
        busy = true
        // Goes on when the page is closed, so stars and playlists are never left behind.
        container.scope.launch {
            attempt { container.removeCopy(album, keep) }.onSuccess { why -> if (why == null) { toast("Copy removed"); onDone() } else problem = why }
                .onFailure { problem = it.message ?: "TorBox couldn't be reached. Try again later." }
            busy = false
        }
    }
    AlertDialog(
        { if (!busy) onDone() }, title = { Text(if (problem == null) "Remove this copy?" else "It wasn't removed") },
        text = { Text(problem ?: "“${album.title}” (${about(album)}) is deleted from your TorBox for good. You keep the other copy (${about(keep)}).") },
        confirmButton = {
            if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            else if (problem == null) TextButton(::remove) { Text("Remove from TorBox", color = MaterialTheme.colorScheme.error) } else TextButton(onDone) { Text("OK") }
        },
        dismissButton = { if (!busy && problem == null) TextButton(onDone) { Text("Cancel") } },
    )
}
