package app.materialbox.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.connect.ConnectDevice
import app.materialbox.music.connect.ConnectState
import app.materialbox.music.player.NowPlaying

/** The other device that plays, if one does. */
@Composable
internal fun rememberElsewhere(): ConnectDevice? = LocalAppContainer.current.connect.state.collectAsStateWithLifecycle().value.elsewhere

/** In place of the artist, so it's clear why it's quiet here. */
@Composable
internal fun PlayingOn(device: ConnectDevice, modifier: Modifier = Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
    Icon(Icons.Rounded.Devices, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
    Text(device.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Every device that has the app open. Choosing one moves the music there. */
@Composable
internal fun ConnectView(now: NowPlaying) {
    val container = LocalAppContainer.current
    val state by container.connect.state.collectAsStateWithLifecycle()
    val sync by container.sync.state.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 20.dp)) {
        // This one first, so it's easy to find.
        items(state.devices.sortedByDescending { it.self }, key = { it.id }) { d -> Device(d, state, now) { container.connect.moveTo(d.id) } }
        item("about") {
            Text(
                when {
                    state.status == ConnectState.Status.OFF && (!sync.signedIn || sync.profile == null || sync.key == null) -> "Sign in under Settings → Sync on every device you listen on. They'll share one queue, and you can move the music between them here."
                    state.status == ConnectState.Status.OLD_SERVER -> "Your sync server is too old for Connect. Update it first."
                    state.status == ConnectState.Status.ONLINE -> if (state.devices.size > 1) "All your devices share one queue." else "Open MB Music on another device and it shows up here."
                    state.status == ConnectState.Status.OFFLINE -> "Can't reach your sync server right now."
                    else -> "Looking for your devices…"
                },
                Modifier.padding(horizontal = 28.dp, vertical = 16.dp), style = MaterialTheme.typography.bodyMedium, color = Soft,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Device(device: ConnectDevice, state: ConnectState, now: NowPlaying, onChoose: () -> Unit) {
    val chosen = device.id == state.elsewhere?.id || device.self && state.elsewhere == null
    val moving = device.id == state.moving
    Row(
        Modifier.fillMaxWidth().background(if (chosen) Color.White.copy(alpha = 0.1f) else Color.Transparent).clickable(enabled = !chosen && !moving, onClickLabel = "Play here", role = Role.Button, onClick = onChoose)
            .semantics { selected = chosen }.padding(horizontal = 28.dp).height(72.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(46.dp).background(if (chosen) accent() else Color.White.copy(alpha = 0.08f), CircleShape), contentAlignment = Alignment.Center) {
            if (moving) LoadingIndicator(Modifier.size(34.dp), color = Color.White)
            else Icon(if (device.phone) Icons.Rounded.Smartphone else Icons.Rounded.Computer, null, Modifier.size(24.dp), tint = if (chosen) MaterialTheme.colorScheme.surfaceContainerLowest else Color.White)
        }
        Column(Modifier.weight(1f)) {
            Text(device.name, style = MaterialTheme.typography.bodyLarge, fontWeight = if (chosen) FontWeight.SemiBold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when {
                    moving -> "Moving the music…"
                    chosen -> (if (now.playing || now.loading) "Playing" else "Paused") + if (device.self) " · This $thisDevice" else ""
                    device.id == state.apart?.id -> "Playing something else"
                    device.self -> "This $thisDevice"
                    else -> "Play here"
                },
                style = MaterialTheme.typography.bodyMedium, color = if (chosen) accent() else Soft, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
