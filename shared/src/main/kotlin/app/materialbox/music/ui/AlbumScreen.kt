package app.materialbox.music.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.style.TextAlign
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
    if (album == null && id.startsWith(Addons.PREFIX)) { Column(Modifier.belowStatusBar().padding(start = padding.side).padding(horizontal = 16.dp)) { ScreenTitle("Album", onBack = onBack); Message("Nothing downloaded here any more", "You can still find it in its addon.") }; return }
    if (album == null) { Column(Modifier.belowStatusBar().padding(start = padding.side).padding(horizontal = 16.dp)) { ScreenTitle("Album", onBack = onBack); if (state.loaded) Message("Not in your TorBox any more", "It may have expired or been removed there.") }; return }
    val addons = LocalAppContainer.current.addons
    val installed by addons.installed.collectAsStateWithLifecycle()
    val partial = album.looksPartial && album.artist != null
    // What was downloaded shows right away and without a connection; the addons may know the rest.
    val whole by produceState<Album?>(null, album, installed) { value = if (partial) addons.whole(album) else null }
    val filled = remember(album, whole, added) { if (!partial) null else (whole ?: added.firstOrNull { album.isSameAs(it.title, it.artist) })?.let { album.filledFrom(it) } }
    AlbumPage(filled ?: album, padding, actions, onBack)
}

@Composable
internal fun AlbumPage(album: Album, padding: PaddingValues, actions: Actions, onBack: () -> Unit) {
    val cover = rememberCover(album)
    val discs = remember(album) { album.songs.groupBy { it.disc ?: 1 } }
    val library by LocalAppContainer.current.library.state.collectAsStateWithLifecycle()
    val others = remember(library, album) { if (album.artist == null) emptyList() else library.albums.filter { it.id != album.id && it.artist == album.artist && !album.isSameAs(it.title, it.artist) }.take(OTHERS) }
    CoverPage(
        listOfNotNull(cover), padding, onBack, 0.68f, { CoverHaze(cover, 560.dp) },
        art = { m, shape -> MovingCover(album, m.onPlaced(LocalPageCover.current), shape) },
        buttons = { ShareAlbumButton(album); EditAlbumButton(album); AddToPlaylistButton(album.songs) },
        head = { AlbumHead(album, actions, it) },
    ) {
        discs.forEach { (disc, songs) ->
            if (discs.size > 1) item("disc$disc") { Text("Disc $disc", Modifier.padding(start = 20.dp, top = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            itemsIndexed(songs, key = { _, s -> s.id }) { i, song ->
                val (title, guests) = remember(song.title) { withoutGuests(song.title) }
                SongRow(
                    song, { actions.play(album.songs, album.songs.indexOf(song), false) }, Modifier.cardPart(i, songs.size),
                    subtitle = guests ?: song.artist?.takeIf { it != album.artist }, inset = 12.dp, title = title,
                ) { if (album.id == MusicParser.LOOSE || Addons.isMixed(album.id)) Cover(album, Modifier.size(48.dp), MaterialTheme.shapes.small, song) else TrackNumber(song, it) }
            }
        }
        item("about") { About(album) }
        if (others.isNotEmpty()) item("others") {
            Text("More by ${album.artist}", Modifier.padding(start = 20.dp, top = 28.dp, end = 20.dp, bottom = 12.dp), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { items(others, key = { it.id }) { a -> AlbumCard(a, { actions.album(a) }, Modifier.width(148.dp)) } }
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
private fun ColumnScope.AlbumHead(album: Album, actions: Actions, align: TextAlign) {
    PageTitle(album.title, align)
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        album.artist?.let { a ->
            Text(a, Modifier.weight(1f, fill = false).offset(x = if (align == TextAlign.Start) (-8).dp else 0.dp).clickableRow { actions.artist(a) }.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val facts = listOfNotNull(album.year?.toString(), album.songs.map { it.format }.distinct().singleOrNull()?.ifEmpty { null }).joinToString("  ·  ")
        if (facts.isNotEmpty()) Text(facts, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
    Spacer(Modifier.height(16.dp))
    PageButtons(album.songs, actions)
}

/** Below the songs: how many, how long, and where they're from. */
@Composable
private fun About(album: Album) = Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)) {
    val lent = if (album.fromAddon) 0 else album.songs.count { it.fromAddon }
    val style = MaterialTheme.typography.bodyMedium; val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Text(songsAndLength(album.songs), style = style, color = ink)
    if (lent > 0) Text("${album.songs.size - lent} from your TorBox, $lent from your addons", Modifier.padding(top = 2.dp), style = style, color = ink)
}

private const val OTHERS = 10
