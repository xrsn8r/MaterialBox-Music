package app.materialbox.music.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.materialbox.music.data.CoverSearch
import app.materialbox.music.data.Lyrics
import app.materialbox.music.data.LyricsHit
import app.materialbox.music.data.Song
import app.materialbox.music.data.attempt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FindLyricsSheet(song: Song, durationMs: Long, onDismiss: () -> Unit) =
    GlassSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { FindLyrics(song, durationMs, onDismiss) }

/** Lyrics to choose from by hand. What's chosen stays with the song. */
@Composable
internal fun FindLyrics(song: Song, durationMs: Long, onDone: () -> Unit) {
    val container = LocalAppContainer.current
    val focus = LocalFocusManager.current
    val library by container.library.state.collectAsStateWithLifecycle()
    val artist = song.artist ?: library.album(song.albumId)?.artist.orEmpty()
    var query by remember(song.id) { mutableStateOf("$artist ${CoverSearch.core(song.title)}".trim()) }
    var answer by remember(song.id) { mutableStateOf<Result<List<LyricsHit>>?>(null) }
    LaunchedEffect(song.id, query.trim()) {
        val words = query.trim()
        answer = if (words.isEmpty()) Result.success(emptyList()) else { answer = null; delay(500); attempt { container.lyrics.search(words, durationMs) } }
    }
    fun take(lyrics: Lyrics?) { focus.clearFocus(); container.scope.launch { container.lyrics.choose(artist, song.title, song.album, lyrics) }; onDone() }
    LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(0.86f), contentPadding = PaddingValues(bottom = 24.dp)) {
        item("search") {
            Column(Modifier.padding(horizontal = 24.dp)) {
                Text("Search lyrics", style = MaterialTheme.typography.headlineSmall)
                Text(listOfNotNull(song.title, durationMs.takeIf { it > 0 }?.let(::time)).joinToString("  ·  "), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                TextField(
                    query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, shape = CircleShape,
                    placeholder = { Text("Artist and title") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Rounded.Close, "Clear") } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    colors = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f).let { TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, unfocusedContainerColor = it, focusedContainerColor = it) },
                )
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.End) { TextButton({ take(null) }) { Text("Show no lyrics") } }
            }
        }
        val got = answer; val hits = got?.getOrNull()
        when {
            got == null -> item("asking") { Busy() }
            hits == null -> item("trouble") { Note("Couldn't reach the lyrics service. Check your connection.") }
            hits.isEmpty() -> item("none") { Note("Nothing found. Try fewer words, or only the title.") }
            else -> items(hits) { Hit(it) { take(it.lyrics) } }
        }
    }
}

@Composable
private fun Note(text: String) = Text(text, Modifier.fillMaxWidth().padding(24.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)

@Composable
private fun Hit(hit: LyricsHit, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClickLabel = "Use these lyrics", onClick = onClick).padding(horizontal = 24.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.weight(1f)) {
        Text(hit.start, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(listOf(hit.title, hit.artist, hit.album).filter { it.isNotEmpty() }.joinToString("  ·  "), style = MaterialTheme.typography.bodyMedium, color = soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(listOfNotNull(if (hit.lyrics.byWord) "Follows every word" else if (hit.lyrics.timed) "Follows the song" else "Words only", hit.lyrics.source).joinToString("  ·  "), style = MaterialTheme.typography.bodySmall, color = if (hit.lyrics.timed) MaterialTheme.colorScheme.primary else soft)
    }
    if (hit.durationMs > 0) Text(time(hit.durationMs), style = MaterialTheme.typography.bodyMedium, color = soft)
}
