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
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(horizontal = 16.dp).padding(padding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle("Settings")
        Card("TorBox") {
            Note(if (state.refreshing) "Looking for new music…" else state.error ?: "${songCount(state.songs.size)} in ${state.albums.size} albums")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ container.scope.launch { container.library.refresh() } }, enabled = !state.refreshing) { Text("Refresh") }
                TextButton({ signOut = true }) { Text("Sign out") }
            }
        }
        Card("Look") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { m ->
                    FilterChip(prefs?.theme == m, { container.scope.launch { container.settings.setTheme(m) } }, { Text(m.name.lowercase().replaceFirstChar(Char::uppercase)) }, shape = CircleShape)
                }
            }
            val black = prefs?.pureBlack == true
            Row(
                Modifier.fillMaxWidth().toggleable(black, role = Role.Switch) { on -> container.scope.launch { container.settings.setPureBlack(on) } }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) { Text("Pure black", style = MaterialTheme.typography.bodyLarge); Note("In dark mode") }
                Switch(black, null)
            }
        }
        Card("Storage") {
            Note("Songs you've played are kept for a while, so playing them again uses no data. Using ${android.text.format.Formatter.formatShortFileSize(context, cached)} of up to 2 GB.")
            FilledTonalButton({ container.scope.launch { withContext(Dispatchers.IO) { container.clearCache() }; cleared++ } }, enabled = cached > 0) { Text("Clear") }
        }
        Card("Updates") {
            val update by container.updates.state.collectAsStateWithLifecycle()
            UpdateDetails(update, container.updates)
        }
    }
    if (signOut) AlertDialog(
        { signOut = false }, title = { Text("Sign out of TorBox?") },
        text = { Text("Your music stays in TorBox. This phone forgets your library and the songs it kept.") },
        confirmButton = { TextButton({ signOut = false; container.scope.launch { container.signOut() } }) { Text("Sign out") } },
        dismissButton = { TextButton({ signOut = false }) { Text("Cancel") } },
    )
}

@Composable
fun UpdateDetails(state: UpdateState, updates: Updates) {
    Note(when (state) {
        UpdateState.Checking -> "Checking…"
        UpdateState.UpToDate -> "You're up to date (${BuildConfig.VERSION_NAME})"
        is UpdateState.Available -> "Version ${state.update.version} is available"
        is UpdateState.NeedsPermission -> "Allow MaterialBox Music to install apps, then come back here."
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
