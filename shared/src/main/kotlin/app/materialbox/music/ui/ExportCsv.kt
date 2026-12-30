package app.materialbox.music.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.Csv
import app.materialbox.music.data.Song

/** For the menu of a playlist. */
@Composable
internal fun ExportItem(name: String, rows: List<Csv.Row>, save: ((String, List<Csv.Row>) -> Unit)?, close: () -> Unit) {
    if (save != null && rows.isNotEmpty()) DropdownMenuItem({ Text("Export to CSV") }, { close(); save(name, rows) }, leadingIcon = { Icon(Icons.Rounded.FileDownload, null) })
}

/** For lists that have no other options. */
@Composable
internal fun ExportMenu(name: String, songs: List<Song>) {
    val save = rememberSaveCsv() ?: return
    if (songs.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        FilledTonalIconButton({ open = true }) { Icon(Icons.Rounded.MoreVert, "Playlist options") }
        GlassMenu(open, { open = false }) { ExportItem(name, Csv.of(name, songs), save) { open = false } }
    }
}

/** Every playlist and the liked songs, in one table. */
@Composable
internal fun ExportSetting() {
    val save = rememberSaveCsv() ?: return
    val container = LocalAppContainer.current
    val playlists by container.playlists.all.collectAsStateWithLifecycle(); val liked by container.liked.songs.collectAsStateWithLifecycle()
    val rows = remember(playlists, liked) { Csv.of("Liked Songs", liked) + playlists.flatMap(Csv::of) }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f)) { Text("Export playlists", style = MaterialTheme.typography.bodyLarge); Note("All your playlists and liked songs in one CSV file, for a spreadsheet or another music service") }
        FilledTonalButton({ save("MB Music playlists", rows) }, enabled = rows.isNotEmpty()) { Text("Export") }
    }
}
