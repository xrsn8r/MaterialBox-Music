package app.materialbox.music.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.materialbox.music.data.Album
import app.materialbox.music.data.AlbumFix
import app.materialbox.music.data.CoverSearch
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.Song
import app.materialbox.music.data.SongFix
import app.materialbox.music.data.attempt
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Opens the page to correct a song or an album, from anywhere. */
@Stable
class DetailsEditor {
    internal var song by mutableStateOf<Song?>(null)
    internal var album by mutableStateOf<Album?>(null)
    fun edit(what: Song) { song = what }
    fun edit(what: Album) { album = what }
}

val LocalDetailsEditor = staticCompositionLocalOf<DetailsEditor?> { null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WithDetailsEditor(content: @Composable () -> Unit) {
    val editor = remember { DetailsEditor() }
    CompositionLocalProvider(LocalDetailsEditor provides editor, content)
    editor.song?.let { s -> GlassSheet({ editor.song = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { EditSong(s) { editor.song = null } } }
    editor.album?.let { a -> GlassSheet({ editor.album = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { EditAlbum(a) { editor.album = null } } }
}

/** For the menu of a song. Only your own music can be corrected. */
@Composable
internal fun EditDetailsItem(song: Song, close: () -> Unit) {
    val editor = LocalDetailsEditor.current ?: return
    val library = LocalAppContainer.current.library
    // The queue may hold an older copy of it.
    val mine = library.state.value.songs[song.id] ?: return
    DropdownMenuItem({ Text("Edit details") }, { close(); editor.edit(mine) }, leadingIcon = { Icon(Icons.Rounded.Edit, null) })
}

@Composable
internal fun EditAlbumButton(album: Album) {
    val editor = LocalDetailsEditor.current ?: return
    val mine = LocalAppContainer.current.library.state.value.album(album.id)?.takeIf { it.id != MusicParser.LOOSE } ?: return
    FilledTonalIconButton({ editor.edit(mine) }) { Icon(Icons.Rounded.Edit, "Edit details") }
}

/** What to keep: nothing new if it's untouched, and as it was if it's emptied. */
private fun kept(typed: String, shown: String, before: String?) = if (typed.trim() == shown) before else typed.trim().ifEmpty { null }
private fun kept(typed: String, shown: Int?, before: Int?) = if (typed == shown?.toString().orEmpty()) before else typed.toIntOrNull()

@Composable
internal fun EditSong(song: Song, onDone: () -> Unit) {
    val container = LocalAppContainer.current
    val before = remember { container.corrections.all.value.songs[song.id] }
    var title by remember { mutableStateOf(song.title) }
    var artist by remember { mutableStateOf(song.artist.orEmpty()) }
    var track by remember { mutableStateOf(song.track?.toString().orEmpty()) }
    var disc by remember { mutableStateOf(song.disc?.toString().orEmpty()) }
    var cover by remember { mutableStateOf(before?.cover) }
    val single = song.albumId == MusicParser.LOOSE
    Form("Edit song", before != null, onReset = { container.corrections.fix(song.id, SongFix()); onDone() }, onSave = {
        container.corrections.fix(song.id, SongFix(kept(title, song.title, before?.title), kept(artist, song.artist.orEmpty(), before?.artist), kept(track, song.track, before?.track), kept(disc, song.disc, before?.disc), cover))
        onDone()
    }) {
        Field("Title", title) { title = it }
        Field("Artist", artist) { artist = it }
        if (single) CoverChoice(artist, title, true, cover, { Cover(null, it, MaterialTheme.shapes.medium, song) }) { cover = it }
        else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Field("Track", track, Modifier.weight(1f), 3) { track = it }
            Field("Disc", disc, Modifier.weight(1f), 2) { disc = it }
        }
    }
}

@Composable
internal fun EditAlbum(album: Album, onDone: () -> Unit) {
    val container = LocalAppContainer.current
    val before = remember { container.corrections.all.value.of(album) }
    val songs = remember { album.songs.map { it.id } }
    var title by remember { mutableStateOf(album.title) }
    var artist by remember { mutableStateOf(album.artist.orEmpty()) }
    var year by remember { mutableStateOf(album.year?.toString().orEmpty()) }
    var cover by remember { mutableStateOf(before?.cover) }
    Form("Edit album", before != null, onReset = { container.corrections.fix(AlbumFix(songs)); onDone() }, onSave = {
        container.corrections.fix(AlbumFix(songs, kept(title, album.title, before?.title), kept(artist, album.artist.orEmpty(), before?.artist), kept(year, album.year, before?.year), cover))
        onDone()
    }) {
        Field("Title", title) { title = it }
        Field("Artist", artist) { artist = it }
        Field("Year", year, digits = 4) { year = it }
        CoverChoice(artist, title, false, cover, { Cover(album, it, MaterialTheme.shapes.medium) }) { cover = it }
    }
}

@Composable
private fun Form(title: String, changed: Boolean, onReset: () -> Unit, onSave: () -> Unit, fields: @Composable () -> Unit) = Column(
    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    Text(title, style = MaterialTheme.typography.headlineSmall)
    Text("This changes how it looks in MB Music. The files in your TorBox stay as they are.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    fields()
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        if (changed) TextButton(onReset) { Text("Use original details") } else Box(Modifier)
        Button(onSave) { Text("Save") }
    }
}

@Composable
private fun Field(label: String, value: String, modifier: Modifier = Modifier, digits: Int = 0, onChange: (String) -> Unit) = OutlinedTextField(
    value, { new -> onChange(if (digits > 0) new.filter { it in '0'..'9' }.take(digits) else new) }, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, shape = MaterialTheme.shapes.medium,
    keyboardOptions = if (digits > 0) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions(capitalization = KeyboardCapitalization.Words),
)

/** The cover it has, others that fit what's typed, and your own pictures. */
@Composable
private fun CoverChoice(artist: String, title: String, single: Boolean, chosen: String?, now: @Composable (Modifier) -> Unit, onChoose: (String?) -> Unit) {
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope(); val toast = rememberToast()
    val start = remember { chosen }
    var found by remember { mutableStateOf<List<CoverSearch.Picture>>(emptyList()) }
    var state by remember { mutableStateOf("") }
    var own by remember { mutableStateOf<String?>(null) }
    val pick = rememberPicturePicker { bytes -> scope.launch { bytes?.let { container.library.keepPicture(it) }?.let { own = it; onChoose(it) } ?: toast("That's not a picture MB Music can use") } }
    LaunchedEffect(artist.trim(), title.trim()) {
        if (title.isBlank()) { found = emptyList(); state = ""; return@LaunchedEffect }
        // Not for every letter.
        delay(500); state = "busy"
        attempt { container.findPictures(artist.trim(), title.trim(), single) }.onSuccess { found = it; state = if (it.isEmpty()) "No other covers found for this title and artist." else "" }.onFailure { found = emptyList(); state = "Couldn't look for covers right now." }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Cover", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        if (state == "busy") CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        FilledTonalButton(pick) { Text("Choose a picture") }
    }
    LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
        item("now") { Option("Cover it has now", chosen == start, { onChoose(start) }) { now(it) } }
        own?.let { o -> item("own") { Option("Your picture", chosen == o, { onChoose(o) }) { AsyncImage(container.library.coverFile(o).path, null, it, contentScale = ContentScale.Crop) } } }
        items(found, key = { it.large }) { p -> Option("${p.title} by ${p.artist}", chosen == p.large, { onChoose(p.large) }) { AsyncImage(p.small, null, it, contentScale = ContentScale.Crop) } }
    }
    val note = if (own != null && chosen == own) "Your own picture stays on this $thisDevice. Other devices show the usual cover." else state.takeIf { it != "busy" }
    if (!note.isNullOrEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Option(label: String, on: Boolean, onClick: () -> Unit, picture: @Composable (Modifier) -> Unit) = Box(
    Modifier.size(96.dp).clip(MaterialTheme.shapes.medium).clickable(role = Role.RadioButton, onClick = onClick).semantics { contentDescription = label; this[androidx.compose.ui.semantics.SemanticsProperties.Selected] = on }
        .then(if (on) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.medium) else Modifier),
) { picture(Modifier.fillMaxSize().padding(if (on) 5.dp else 0.dp).clip(if (on) MaterialTheme.shapes.small else MaterialTheme.shapes.medium)) }
