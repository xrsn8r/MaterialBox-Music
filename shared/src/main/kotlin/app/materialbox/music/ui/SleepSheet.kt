package app.materialbox.music.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BedtimeOff
import androidx.compose.material.icons.rounded.MoreTime
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.player.SleepTimer
import kotlinx.coroutines.delay

private const val MINUTE = 60_000L

/** "Stops in 23 min", or null while the timer is off. Changes once a minute. */
@Composable
internal fun rememberSleep(): String? {
    val at by LocalAppContainer.current.connect.sleep.collectAsStateWithLifecycle()
    val text by produceState(sleepText(at), at) {
        value = sleepText(at)
        val end = at?.takeIf { it != SleepTimer.END_OF_SONG } ?: return@produceState
        while (true) { val left = end - System.currentTimeMillis(); if (left <= 0) break; delay(left % MINUTE + 1); value = sleepText(at) }
    }
    return text
}

private fun sleepText(at: Long?): String? = when (at) {
    null -> null
    SleepTimer.END_OF_SONG -> "Stops after this song"
    else -> ((at - System.currentTimeMillis() + MINUTE - 1) / MINUTE).let { if (it <= 1) "Stops in a minute" else "Stops in $it min" }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SleepSheet(onDismiss: () -> Unit) = GlassSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { SleepChoices(onDismiss) }

@Composable
internal fun SleepChoices(onDone: () -> Unit) {
    val connect = LocalAppContainer.current.connect
    val at by connect.sleep.collectAsStateWithLifecycle()
    val now = rememberSleep()
    fun set(to: Long?) { connect.setSleep(to); onDone() }
    fun after(minutes: Int) = System.currentTimeMillis() + minutes * MINUTE
    Column(Modifier.padding(bottom = 24.dp)) {
        Text("Sleep timer", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.headlineSmall)
        Text(now ?: "The music fades out and pauses.", Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (at != null) Choice("Turn off", Icons.Rounded.BedtimeOff) { set(null) }
        at?.takeIf { it != SleepTimer.END_OF_SONG }?.let { t -> Choice("15 minutes more", Icons.Rounded.MoreTime) { set(t + 15 * MINUTE) } }
        if (at != SleepTimer.END_OF_SONG) Choice("End of this song", Icons.Rounded.MusicNote) { set(SleepTimer.END_OF_SONG) }
        listOf(15 to "15 minutes", 30 to "30 minutes", 45 to "45 minutes", 60 to "1 hour", 120 to "2 hours").forEach { (m, name) -> Choice(name, Icons.Rounded.Timer) { set(after(m)) } }
    }
}

@Composable
private fun Choice(name: String, icon: ImageVector, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(name, Modifier.padding(start = 20.dp), style = MaterialTheme.typography.bodyLarge)
}
