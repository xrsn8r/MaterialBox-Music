package app.materialbox.music.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.ListenBrainz
import app.materialbox.music.data.attempt
import kotlinx.coroutines.launch

/** Connects your ListenBrainz account, or shows how things stand with it. */
@Composable
internal fun ListenBrainzSettings() {
    val container = LocalAppContainer.current
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val state by container.brainz.state.collectAsStateWithLifecycle()
    val pages by container.history.pages.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope(); val links = LocalUriHandler.current; val say = rememberToast()
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    var checking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val field = rememberTextFieldState()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (prefs?.brainzToken == null) {
            Text("ListenBrainz is a free, open service that keeps a record of what you listen to, with charts and recommendations.", style = MaterialTheme.typography.bodyMedium, color = quiet)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedSecureTextField(field, Modifier.weight(1f), label = { Text("User token") }, isError = problem != null)
                Button({
                    checking = true; problem = null
                    val token = field.text.toString().trim()
                    scope.launch { attempt { container.settings.setBrainz(token to container.brainz.check(token)) }.onSuccess { field.clearText() }.onFailure { problem = it.message ?: "Couldn't check this token." }; checking = false }
                }, enabled = field.text.isNotBlank() && !checking) { Text(if (checking) "Checking…" else "Connect") }
            }
            problem?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("It's on the settings page of your account.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = quiet)
                TextButton({ links.openUri(ListenBrainz.TOKEN_URL) }) { Text("Get your token") }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("What you play is sent there", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                TextButton({ container.scope.launch { container.settings.setBrainz(null) } }) { Text("Remove") }
            }
            state.problem?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            if (state.waiting > 0) Text("${plays(state.waiting)} still to be sent. That happens by itself.", style = MaterialTheme.typography.bodyMedium, color = quiet)
            if (pages.isNotEmpty()) FilledTonalButton({ say("Sending ${plays(container.brainz.add(pages.flatMap { it.plays }))}") }) { Text("Send my earlier listening") }
        }
        Text("It gets the title, artist, album and time of what you play, once you've heard half of it. ListenBrainz profiles are public, so anyone can see it there.", style = MaterialTheme.typography.bodySmall, color = quiet)
    }
}
