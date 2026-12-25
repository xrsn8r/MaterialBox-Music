package app.materialbox.music.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.materialbox.music.data.Addition
import app.materialbox.music.data.Arriving
import app.materialbox.music.data.Spotify
import app.materialbox.music.data.attempt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Hands TorBox a link or torrent file. [start] is one that was opened or shared from another app. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddMusicSheet(start: Addition?, onPlaylist: (String) -> Unit = {}, onDismiss: () -> Unit) {
    GlassSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { AddMusic(start, onPlaylist, onDismiss) }
}

@Composable
fun AddMusic(start: Addition?, onPlaylist: (String) -> Unit = {}, onAdded: () -> Unit) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(when (start) { is Addition.Magnet -> start.link; is Addition.Web -> start.url; else -> "" }) }
    var file by remember { mutableStateOf(start as? Addition.Torrent) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val spotify = file == null && remember(text) { Spotify.isLink(text) }
    val what = if (spotify) null else file ?: remember(text) { Addition.parse(text) }
    val ready by produceState(false, what) { value = false; if (what != null) value = attempt { container.torbox.isReady(what) }.getOrDefault(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            problem = null
            file = attempt { container.readTorrent(context, uri) }.getOrNull().also { if (it == null) problem = "That isn't a torrent file." }
        }
    }
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Add music", style = MaterialTheme.typography.headlineSmall)
        Text(if (spotify) "The songs of this Spotify playlist are found in your TorBox and addons." else "TorBox fetches it, and it shows up in your library.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val picked = file
        if (picked != null) Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f)) {
            Row(Modifier.padding(start = 16.dp, end = 4.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(picked.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton({ file = null }) { Icon(Icons.Rounded.Close, "Remove file") }
            }
        } else TextField(
            text, { text = it; problem = null }, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, maxLines = 3,
            placeholder = { Text("Magnet, web or Spotify playlist link") },
            trailingIcon = {
                if (text.isEmpty()) IconButton({ scope.launch { clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.let { text = it.toString() } } }) { Icon(Icons.Rounded.ContentPaste, "Paste") }
                else IconButton({ text = ""; problem = null }) { Icon(Icons.Rounded.Close, "Clear") }
            },
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f), unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f),
            ),
        )
        val hint = problem ?: when {
            text.isNotBlank() && what == null && !spotify -> "That doesn't look like a link."
            ready -> "Ready instantly: TorBox already has this."
            else -> null
        }
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodyMedium, color = if (ready && problem == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        if (spotify) Button(
            {
                busy = true; problem = null
                container.scope.launch {
                    attempt { container.playlists.import(text) }.onSuccess { onAdded(); onPlaylist(it) }.onFailure { problem = it.message ?: "Couldn't read this playlist." }
                    busy = false
                }
            },
            Modifier.fillMaxWidth().height(56.dp), enabled = !busy,
        ) { Text(if (busy) "Reading the playlist…" else "Import playlist") }
        else Button(
            {
                busy = true; problem = null
                // Not the sheet's own scope: closing it mustn't stop halfway.
                container.scope.launch {
                    attempt { container.library.add(what!!) }.onSuccess { onAdded() }.onFailure { problem = it.message ?: "TorBox couldn't add this." }
                    busy = false
                }
            },
            Modifier.fillMaxWidth().height(56.dp), enabled = what != null && !busy,
        ) { Text(if (busy) "Adding…" else "Add to TorBox") }
        if (file == null && !spotify) FilledTonalButton({ pick.launch("*/*") }, Modifier.fillMaxWidth().height(56.dp), enabled = !busy) { Text("Choose a torrent file") }
        if (!spotify) Text("Only add music you have the right to use.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Looks again every few seconds while TorBox is fetching something, and only while the app is open. */
@Composable
fun WatchArrivals() {
    val library = LocalAppContainer.current.library
    val state by library.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current
    val waiting = state.arriving.any { it.progress != 1f }
    LaunchedEffect(waiting) { if (waiting) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { delay(8_000); library.refresh(quiet = true) } } }
}

/** What TorBox is still fetching, above the music that's already there. */
@Composable
fun Arrivals(arriving: List<Arriving>, modifier: Modifier = Modifier) {
    val container = LocalAppContainer.current
    if (arriving.isEmpty()) return
    Column(modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        arriving.forEach { a ->
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(a.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            a.problem ?: a.progress?.let { "TorBox is fetching it: ${(it * 100).toInt()}%" } ?: "TorBox is getting started",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (a.problem == null) a.progress?.let { p -> LinearProgressIndicator({ p }, Modifier.fillMaxWidth()) }
                    }
                    IconButton({ container.scope.launch { container.library.dismiss(a.id) } }) { Icon(Icons.Rounded.Close, "Hide ${a.name}") }
                }
            }
        }
    }
}
