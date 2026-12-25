package app.materialbox.music.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.BuildConfig
import app.materialbox.music.data.ThemeMode
import app.materialbox.music.update.UpdateState
import app.materialbox.music.update.Updates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(padding: PaddingValues) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val state by container.library.state.collectAsStateWithLifecycle()
    var signOut by remember { mutableStateOf(false) }
    var cleared by remember { mutableIntStateOf(0) }
    val cached by produceState(0L, cleared) { value = withContext(Dispatchers.IO) { container.cachedBytes } }
    val saved by container.offline.songs.collectAsStateWithLifecycle()
    val downloaded by produceState(0L, saved.values.count { it.done }) { value = withContext(Dispatchers.IO) { container.offline.bytes } }
    var removeAll by remember { mutableStateOf(false) }
    fun size(bytes: Long) = android.text.format.Formatter.formatShortFileSize(context, bytes)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(horizontal = 16.dp).padding(padding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle("Settings")
        Card("TorBox") {
            Note(if (state.refreshing) "Looking for new music…" else state.error ?: "${songCount(state.songs.size)} in ${state.albums.size} albums")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ container.scope.launch { container.library.refresh(thorough = true) } }, enabled = !state.refreshing) { Text("Refresh") }
                TextButton({ signOut = true }) { Text("Sign out") }
            }
        }
        Card("Airlock") {
            val airlock by container.airlock.state.collectAsStateWithLifecycle()
            Setting("Keep my music in Airlock", "TorBox deletes music nobody played for 30 days, except what's in your Airlock. How much fits depends on your plan", prefs?.airlock == true) { container.keepInAirlock(it) }
            if (prefs?.airlock == true || airlock.problem != null) Note(when {
                airlock.problem != null -> "${airlock.problem} ${airlock.kept} of ${airlock.total} music downloads are in it."
                airlock.moving -> "Moving your music: ${airlock.kept} of ${airlock.total}"
                airlock.total == 0 -> "Your music is put there as soon as it's in TorBox."
                else -> "${airlock.kept} of ${airlock.total} music downloads are in it. New ones follow by themselves."
            })
        }
        Card("Addons") { AddonSettings() }
        Card("Sync") { SyncSettings() }
        Card("AI playlists") { AiSetup() }
        Card("Endless queue") {
            Setting("Keep the music going", "Adds related songs when the queue is almost over. Deezer is asked which artists go together", prefs?.endless == true) { container.settings.setEndless(it) }
            if (prefs?.endless == true) Setting("Use songs from addons", "Turn this off to only hear your own music. If an addon saves what you play to TorBox, the songs it adds end up there too", prefs?.endlessAddons == true) { container.settings.setEndlessAddons(it) }
            if (prefs?.endless == true && prefs?.findCovers == false) Note("Looking things up is turned off below, so it only knows your own songs by the same artists.")
        }
        Card("Look") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { m ->
                    FilterChip(prefs?.theme == m, { container.scope.launch { container.settings.setTheme(m) } }, { Text(m.name.lowercase().replaceFirstChar(Char::uppercase)) }, shape = CircleShape)
                }
            }
            Setting("Pure black", "In dark mode", prefs?.pureBlack == true) { container.settings.setPureBlack(it) }
            Setting("Look up missing covers and names", "Asks Deezer about artists and titles. It also finds similar artists, and the photos and songs for artist pages", prefs?.findCovers == true) { container.settings.setFindCovers(it); if (it) container.library.forgetMissingCovers() }
        }
        Card("Artist pages") {
            Setting("Signatures", "Asks artistsignature.velixir.run about artists whose page you open. They're collected by volunteers and not checked", prefs?.signatures == true) { container.settings.setSignatures(it) }
        }
        Card("Lyrics") {
            Note("Looked up when you open them in the player. Everything that's on is asked at once, and lyrics only show when they fit the song.")
            listOf("LRCLIB" to "The largest collection. Follows the song line by line", "Unison" to "Smaller, and often follows every word").forEach { (name, about) ->
                Setting(name, about, name !in prefs?.lyricsOff.orEmpty()) { container.settings.setLyricsFrom(name, it) }
            }
        }
        Card("Downloads") {
            val done = saved.values.count { it.done }
            Note(if (done == 0) "Nothing downloaded yet." else "${songCount(done)} on this phone, using ${size(downloaded)}.")
            Setting("Only on Wi-Fi", "Downloads wait until you're on Wi-Fi", prefs?.wifiOnly == true) { container.settings.setWifiOnly(it) }
            if (saved.isNotEmpty()) FilledTonalButton({ removeAll = true }) { Text("Remove all") }
        }
        Card("Storage") {
            Note("Songs you've played are kept for a while, so playing them again uses no data. Using ${size(cached)} of up to 2 GB.")
            FilledTonalButton({ container.scope.launch { withContext(Dispatchers.IO) { container.clearCache() }; cleared++ } }, enabled = cached > 0) { Text("Clear") }
        }
        Card("Updates") {
            val update by container.updates.state.collectAsStateWithLifecycle()
            UpdateDetails(update, container.updates)
        }
    }
    if (removeAll) AlertDialog(
        { removeAll = false }, title = { Text("Remove all downloads?") },
        text = { Text("They stay in TorBox, except songs that are no longer there.") },
        confirmButton = { TextButton({ removeAll = false; container.offline.removeAll() }) { Text("Remove all") } },
        dismissButton = { TextButton({ removeAll = false }) { Text("Cancel") } },
    )
    if (signOut) AlertDialog(
        { signOut = false }, title = { Text("Sign out of TorBox?") },
        text = { Text("Your music stays in TorBox. This phone forgets your library and removes your downloads.") },
        confirmButton = { TextButton({ signOut = false; container.scope.launch { container.signOut() } }) { Text("Sign out") } },
        dismissButton = { TextButton({ signOut = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Setting(title: String, note: String, on: Boolean, change: suspend (Boolean) -> Unit) {
    val scope = LocalAppContainer.current.scope
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch) { scope.launch { change(it) } }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.bodyLarge); Note(note) }
        Switch(on, null)
    }
}

@Composable
fun UpdateDetails(state: UpdateState, updates: Updates) {
    Note(when (state) {
        UpdateState.Checking -> "Checking…"
        UpdateState.UpToDate -> "You're up to date (${BuildConfig.VERSION_NAME})"
        is UpdateState.Available -> "Version ${state.update.version} is available"
        is UpdateState.NeedsPermission -> "Allow MB Music to install apps, then come back here."
        is UpdateState.Downloading -> "Downloading ${state.update.version}… ${(state.progress * 100).toInt()}%"
        is UpdateState.Installing -> "Installing ${state.update.version}…"
        is UpdateState.Failed -> state.message
        UpdateState.Idle -> "Version ${BuildConfig.VERSION_NAME}"
    })
    val ready = (state as? UpdateState.Available)?.update ?: (state as? UpdateState.NeedsPermission)?.update
    if (state is UpdateState.Available && state.update.notes.isNotEmpty()) Text(state.update.notes, style = MaterialTheme.typography.bodyMedium)
    if (ready != null) Button({ updates.install(ready) }) { Text("Update") }
    else if (state !is UpdateState.Downloading && state !is UpdateState.Installing) FilledTonalButton({ updates.check() }, enabled = state !is UpdateState.Checking) { Text("Check for updates") }
}

@Composable
private fun Card(title: String, content: @Composable ColumnScope.() -> Unit) = Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(title, style = MaterialTheme.typography.titleLarge); content() }
}

@Composable
private fun Note(text: String, modifier: Modifier = Modifier) = Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
