package app.materialbox.music.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.ListenBrainz
import kotlinx.coroutines.launch

/** Connects your ListenBrainz account, or shows how things stand with it. */
@Composable
internal fun ListenBrainzSettings() {
    val container = LocalAppContainer.current
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val state by container.brainz.state.collectAsStateWithLifecycle()
    val pages by container.history.pages.collectAsStateWithLifecycle()
    val say = rememberToast()
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (prefs?.brainzToken == null) {
            Text("ListenBrainz is a free, open service that keeps a record of what you listen to, with charts and recommendations.", style = MaterialTheme.typography.bodyMedium, color = quiet)
            KeyForm("User token", "Connect", "It's on the settings page of your account.", "Get your token", ListenBrainz.TOKEN_URL) { container.settings.setBrainz(it to container.brainz.check(it)) }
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
