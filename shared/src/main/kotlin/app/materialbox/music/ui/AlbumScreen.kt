package app.materialbox.music.ui

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledTonalButton
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.Addons
import app.materialbox.music.data.Album
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.filledFrom
import app.materialbox.music.data.isSameAs
import app.materialbox.music.data.looksPartial

@Composable
fun AlbumScreen(id: String, padding: PaddingValues, actions: Actions, onBack: () -> Unit) {
    val state by LocalAppContainer.current.library.state.collectAsStateWithLifecycle()
    val added = rememberDownloadedFromAddons()
    val album = state.album(id) ?: added.firstOrNull { it.id == id }
    if (album == null && id.startsWith(Addons.PREFIX)) { Column(Modifier.belowStatusBar().besides(padding).padding(horizontal = 16.dp)) { ScreenTitle("Album", onBack = onBack); Message("Nothing downloaded here any more", "You can still find it in its addon.") }; return }
    if (album == null) { Column(Modifier.belowStatusBar().besides(padding).padding(horizontal = 16.dp)) { ScreenTitle("Album", onBack = onBack); if (state.loaded) Message("Not in your TorBox any more", "It may have expired or been removed there.") }; return }
    val addons = LocalAppContainer.current.addons
    val installed by addons.installed.collectAsStateWithLifecycle()
    val partial = album.looksPartial && album.artist != null
    // What was downloaded shows right away and without a connection; the addons may know the rest.
    val whole by produceState<Album?>(null, album, installed) { value = if (partial) addons.whole(album) else null }
    val filled = remember(album, whole, added) { if (!partial) null else (whole ?: added.firstOrNull { album.isSameAs(it.title, it.artist) })?.let { album.filledFrom(it) } }
    AlbumPage(filled ?: album, padding, actions, onBack = onBack)
}

@Composable
internal fun AlbumPage(album: Album, padding: PaddingValues, actions: Actions, /** Its songs are still on their way. */ waiting: Boolean = false, onBack: () -> Unit) {
    val cover = rememberCover(album)
    val discs = remember(album) { album.songs.groupBy { it.disc ?: 1 } }
    val library by LocalAppContainer.current.library.state.collectAsStateWithLifecycle()
    val others = remember(library, album) { if (album.artist == null) emptyList() else library.albums.filter { it.id != album.id && it.artist == album.artist && !album.isSameAs(it.title, it.artist) }.take(OTHERS) }
    var part by rememberSaveable(album.id) { mutableIntStateOf(0) }
    val parts = listOfNotNull(0 to "Songs", 1 to "About", (2 to "More by ${album.artist}").takeIf { others.isNotEmpty() })
    CoverPage(
        listOfNotNull(cover), padding, onBack,
        art = { m -> MovingCover(album, m.onPlaced(LocalPageCover.current), RectangleShape) },
        buttons = if (waiting) null else ({ ShareAlbumButton(album); EditAlbumButton(album); AddToPlaylistButton(album.songs) }),
        head = { AlbumHead(album, actions, waiting) },
    ) {
        if (waiting) { item("waiting") { Busy() }; return@CoverPage }
        item("parts") { Pills(parts, part, Modifier.padding(bottom = 8.dp), 20.dp) { part = it } }
        when (part) {
            1 -> item("about") { About(album) }
            2 -> item("others") {
                LazyRow(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { each(others, key = { it.id }) { a -> AlbumCard(a, { actions.album(a) }, Modifier.width(148.dp)) } }
            }
            else -> discs.forEach { (disc, songs) ->
                if (discs.size > 1) item("disc$disc") { Text("Disc $disc", Modifier.padding(start = 20.dp, top = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                eachIndexed(songs, key = { s -> s.id }) { _, song ->
                    val (title, guests) = remember(song.title) { withoutGuests(song.title) }
                    SongRow(
                        song, { actions.play(album.songs, album.songs.indexOf(song), false) },
                        subtitle = guests ?: song.artist?.takeIf { it != album.artist }, title = title,
                    ) { if (album.id == MusicParser.LOOSE || Addons.isMixed(album.id)) Cover(album, Modifier.size(48.dp), MaterialTheme.shapes.small, song) else TrackNumber(song.track, it) }
                }
            }
        }
    }
}

private val GUESTS = Regex("""\s*[(\[]\s*((?:feat|ft|featuring)\b\.?\s+[^)\]]+)[)\]]""", RegexOption.IGNORE_CASE)
/** Pure: a title without its guests, and those guests for the line below it. */
internal fun withoutGuests(title: String): Pair<String, String?> {
    val m = GUESTS.find(title) ?: return title to null
    val rest = title.removeRange(m.range).trim().ifEmpty { return title to null }
    return rest to "feat. " + m.groupValues[1].substringAfter(' ').trim()
}

/** Its name, who made it, and the buttons. */
@Composable
private fun ColumnScope.AlbumHead(album: Album, actions: Actions, waiting: Boolean) {
    val container = LocalAppContainer.current
    PageTitle(album.title)
    Row(Modifier.padding(top = 2.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        album.artist?.let { a ->
            Text(a, Modifier.weight(1f, fill = false).offset(x = (-8).dp).clickableRow { actions.artist(a) }.padding(horizontal = 8.dp, vertical = 6.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val facts = listOfNotNull(album.year?.toString(), songCount(album.songs.size).takeIf { !waiting }, album.formats).joinToString("  ·  ")
        Text(facts, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
    // Their room is kept, so nothing jumps once the songs are here.
    if (waiting) Spacer(Modifier.height(ButtonHeight)) else PageButtons(album.songs, actions)
    val film = remember(album.title) { container.filmOf(album.title) }
    val watch = film?.let { rememberFilm(it) }
    if (watch != null) FilledTonalButton(watch, Modifier.padding(top = 10.dp)) {
        Icon(Icons.Rounded.Movie, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
        Text("${film.title} in MaterialBox", maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private val Album.formats get() = songs.map { it.format }.distinct().singleOrNull()?.ifEmpty { null }

/** How many songs, how long, and where they're from. */
@Composable
private fun About(album: Album) = Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    val lent = if (album.fromAddon) 0 else album.songs.count { it.fromAddon }
    listOfNotNull(
        "Length" to songsAndLength(album.songs), album.year?.let { "Released" to "$it" }, album.formats?.let { "Files" to it },
        "From" to if (lent > 0) "${album.songs.size - lent} from your TorBox, $lent from your addons" else if (album.fromAddon) "Your addons" else "Your TorBox",
    ).forEach { (what, value) -> Column {
        Text(what, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    } }
}

private const val OTHERS = 10
