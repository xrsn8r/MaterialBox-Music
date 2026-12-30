package app.materialbox.music.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.common.attempt
import app.materialbox.music.data.Download
import app.materialbox.music.data.StartFresh

private val Download.key get() = "$type:$id"
private val Download.bytes get() = files.sumOf { it.size }
private fun downloads(n: Int) = if (n == 1) "1 download" else "$n downloads"

/** Everything in TorBox that's music, to delete all of it or what you leave ticked. */
@Composable
internal fun StartFreshScreen(padding: PaddingValues, onBack: () -> Unit) {
    val container = LocalAppContainer.current; val state by container.fresh.state.collectAsStateWithLifecycle()
    var there by remember { mutableStateOf<StartFresh.Sorted?>(null) }; var problem by remember { mutableStateOf<String?>(null) }; var tries by remember { mutableIntStateOf(0) }
    var chosen by remember { mutableStateOf(emptySet<String>()) }; var asking by remember { mutableStateOf(false) }
    val busy = state.left != null
    LaunchedEffect(Unit) { container.fresh.seen() }
    // What's in the account right now, and again once it's done.
    LaunchedEffect(tries, busy) {
        if (busy) return@LaunchedEffect
        problem = null
        attempt { container.library.inTorBox() }.onSuccess { all -> StartFresh.sort(all).let { s -> there = s; chosen = s.music.mapTo(HashSet()) { it.key } } }.onFailure { problem = it.message ?: "TorBox couldn't be reached" }
    }
    val all = there?.let { it.music + it.unsure }.orEmpty(); val picked = all.filter { it.key in chosen }
    fun LazyListScope.part(title: String, about: String, list: List<Download>) {
        if (list.isEmpty()) return
        item(title) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 20.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge); Text(about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                val keys = list.mapTo(HashSet()) { it.key }; val every = chosen.containsAll(keys)
                TextButton({ chosen = if (every) chosen - keys else chosen + keys }, enabled = !busy) { Text(if (every) "Untick all" else "Tick all") }
            }
        }
        items(list, key = { it.key }) { d ->
            Row(Modifier.fillMaxWidth().toggleable(d.key in chosen, enabled = !busy, role = Role.Checkbox) { chosen = if (it) chosen + d.key else chosen - d.key }.heightIn(min = 60.dp).padding(start = 8.dp, end = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Checkbox(d.key in chosen, null, Modifier.padding(12.dp), enabled = !busy)
                Column(Modifier.weight(1f)) {
                    Text(d.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(if (d.files.size == 1) "1 file" else "${d.files.size} files", fileSize(d.bytes), "In the Airlock".takeIf { d.airlocked }).joinToString("  ·  "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize().belowStatusBar(), contentPadding = padding) {
        item("title") { ScreenTitle("Start fresh", Modifier.padding(horizontal = 16.dp), onBack) }
        item("about") {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Delete the music in your TorBox account, also what's in the Airlock. Films and series aren't touched, and neither are songs saved on this $thisDevice, your stars or your playlists. Those find their songs again once you add the music back.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                when {
                    busy -> {
                        Text("Deleting: ${state.left} to go. Keep the app open.", style = MaterialTheme.typography.titleMedium)
                        val done = state.deleted + state.kept; val total = done + (state.left ?: 0); LinearProgressIndicator({ done.toFloat() / total.coerceAtLeast(1) }, Modifier.fillMaxWidth())
                        TextButton(container.fresh::stop) { Text("Stop") }
                    }
                    problem != null -> { Text(problem!!, color = MaterialTheme.colorScheme.error); TextButton({ tries++ }) { Text("Try again") } }
                    there == null -> CircularProgressIndicator()
                    else -> {
                        if (state.deleted > 0 || state.problem != null) Text(listOfNotNull("${downloads(state.deleted)} deleted.", "${downloads(state.kept)} couldn't be deleted.".takeIf { state.kept > 0 }, state.problem).joinToString(" "), style = MaterialTheme.typography.titleMedium)
                        if (all.isEmpty()) Message("No music in TorBox", "Whatever you add from now on is a fresh start.")
                        else Button({ asking = true }, enabled = picked.isNotEmpty(), colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)) { Text(if (picked.isEmpty()) "Nothing ticked" else "Delete ${downloads(picked.size)}  ·  ${fileSize(picked.sumOf { it.bytes })}") }
                    }
                }
            }
        }
        part("Music", "Untick what you want to keep", there?.music.orEmpty())
        part("Maybe not music", "These look like audiobooks or other long recordings, so they stay unless you tick them", there?.unsure.orEmpty())
    }
    if (asking) AlertDialog(
        { asking = false }, title = { Text("Delete ${downloads(picked.size)}?") },
        text = { Text("${fileSize(picked.sumOf { it.bytes })} of music is deleted from your TorBox account for good, on all your devices. This can't be undone.") },
        confirmButton = { TextButton({ asking = false; container.fresh.delete(picked) }) { Text("Delete for good", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ asking = false }) { Text("Cancel") } },
    )
}
