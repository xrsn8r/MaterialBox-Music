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
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.common.attempt
import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.Film
import app.materialbox.music.data.Release
import app.materialbox.music.data.Soundtrack
import kotlinx.coroutines.flow.first

/** The albums with a film's or show's music. When there's only one, it opens by itself. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SoundtrackScreen(film: Film, padding: PaddingValues, actions: Actions, onAddonAlbum: (AddonAlbum) -> Unit, onSearch: (String) -> Unit, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    var tries by remember { mutableIntStateOf(0) }
    val answer by produceState<Result<List<Soundtrack>>?>(null, film, tries) {
        value = null
        // The app may have been opened for this: your own albums count too.
        container.library.state.first { it.loaded || it.error != null }
        value = attempt { container.soundtracks(film) }
    }
    val opening = rememberOpening(actions, onAddonAlbum)
    val mine by container.library.state.collectAsStateWithLifecycle()
    fun open(s: Soundtrack) = s.mine?.let(actions.album) ?: s.addon?.let(onAddonAlbum) ?: opening.open(s.asRelease())
    var opened by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(answer) { val only = answer?.getOrNull()?.singleOrNull(); if (only != null && !opened) { opened = true; open(only) } }
    LazyColumn(Modifier.fillMaxSize().belowStatusBar(), contentPadding = padding) {
        item("title") {
            ScreenTitle(film.title, Modifier.padding(horizontal = 16.dp), onBack)
            Text("Soundtracks", Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val found = answer
        when {
            found == null -> item("busy") { Busy() }
            found.isFailure -> item("problem") { Message("That didn't work", found.exceptionOrNull()?.message ?: "Try again in a moment.") { Button({ tries++ }) { Text("Try again") } } }
            found.getOrThrow().isEmpty() -> item("none") { Message("No soundtrack found", "It may go by another name.") { Button({ onSearch("${film.title} soundtrack") }) { Text("Search for it") } } }
            else -> items(found.getOrThrow(), key = { "${it.artist} ${it.title}" }) { s ->
                val shown = remember(s, mine) { s.mine ?: s.addon?.shown() ?: s.asRelease().shown("") }
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { open(s) }.heightIn(min = 88.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Cover(shown, Modifier.size(72.dp), MaterialTheme.shapes.medium)
                    Column(Modifier.weight(1f)) {
                        Text(s.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(s.artist.ifBlank { null }, s.year?.toString(), "In your library".takeIf { s.mine != null }).joinToString("  \u00b7  "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (opening.looking == s.asRelease()) LoadingIndicator(Modifier.size(32.dp))
                }
            }
        }
    }
}

private fun Soundtrack.asRelease() = Release(title, artist, true, year, coverUrl)
