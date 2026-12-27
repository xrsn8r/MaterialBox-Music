package app.materialbox.music.ui

import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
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
    if (album == null && id.startsWith(Addons.PREFIX)) { Column(Modifier.belowStatusBar().padding(horizontal = 16.dp)) { ScreenTitle("Album", onBack = onBack); Message("Nothing downloaded here any more", "You can still find it in its addon.") }; return }
    if (album == null) { Column(Modifier.belowStatusBar().padding(horizontal = 16.dp)) { ScreenTitle("Album", onBack = onBack); if (state.loaded) Message("Not in your TorBox any more", "It may have expired or been removed there.") }; return }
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
    val seed = rememberArtworkSeed(cover)
    val window = LocalWindowInfo.current.containerSize
    // Edge to edge on a phone held upright. Elsewhere it would push everything else off the screen.
    val wide = isPhone && window.width < window.height
    val tone = rememberPageTone(cover.takeIf { wide })
    val list = rememberLazyListState()
    // Until the part of the cover that melts away gets there.
    val clear by remember(window) { derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < window.width * 0.5f } }
    val page: @Composable () -> Unit = { AlbumList(album, cover, wide, list, padding, actions, onBack) }
    if (tone != null) PageToneTheme(tone, seed, clear, page) else ArtworkTheme(seed, page)
}

@Composable
private fun AlbumList(album: Album, cover: String?, wide: Boolean, list: LazyListState, padding: PaddingValues, actions: Actions, onBack: () -> Unit) {
    val discs = remember(album) { album.songs.groupBy { it.disc ?: 1 } }
    val library by LocalAppContainer.current.library.state.collectAsStateWithLifecycle()
    val others = remember(library, album) { if (album.artist == null) emptyList() else library.albums.filter { it.id != album.id && it.artist == album.artist && !album.isSameAs(it.title, it.artist) }.take(OTHERS) }
    val page = MaterialTheme.colorScheme.background; val window = LocalWindowInfo.current.containerSize
    LazyColumn(Modifier.fillMaxSize().drawBehind { drawRect(page) }, list, contentPadding = padding) {
        item {
            if (wide) Box {
                // The page is the colour of the cover's edge, so it goes on where the cover ends.
                MovingCover(album, Modifier.fillMaxWidth().melt(0.58f, 0.98f).onPlaced(LocalPageCover.current), RectangleShape)
                TopButtons(album, onBack)
                Column(Modifier.fillMaxWidth().padding(top = with(LocalDensity.current) { window.width.toDp() } - 44.dp, start = 20.dp, end = 20.dp, bottom = 20.dp)) { AlbumHead(album, actions, TextAlign.Start) }
            } else Box {
                // The album's own page colour, so the haze fades into it without an edge.
                CoverHaze(cover, 560.dp)
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    TopButtons(album, onBack)
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        PageHead(0.68f, { MovingCover(album, it.onPlaced(LocalPageCover.current), MaterialTheme.shapes.extraLarge) }) { align -> AlbumHead(album, actions, align) }
                    }
                }
            }
        }
        discs.forEach { (disc, songs) ->
            if (discs.size > 1) item("disc$disc") { Text("Disc $disc", Modifier.padding(start = 20.dp, top = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            itemsIndexed(songs, key = { _, s -> s.id }) { i, song ->
                val (title, guests) = remember(song.title) { withoutGuests(song.title) }
                SongRow(
                    song, { actions.play(album.songs, album.songs.indexOf(song), false) },
                    Modifier.padding(horizontal = 12.dp).padding(bottom = 2.dp).clip(part(i, songs.size)).background(MaterialTheme.colorScheme.surfaceContainer),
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

/** The songs are one card in parts: round on the outside, and nearly straight where they meet. */
private fun part(i: Int, of: Int): Shape { val top = if (i == 0) 24.dp else 6.dp; val bottom = if (i == of - 1) 24.dp else 6.dp; return RoundedCornerShape(top, top, bottom, bottom) }

private val GUESTS = Regex("""\s*[(\[]\s*((?:feat|ft|featuring)\b\.?\s+[^)\]]+)[)\]]""", RegexOption.IGNORE_CASE)
/** Pure: a title without its guests, and those guests for the line below it. */
internal fun withoutGuests(title: String): Pair<String, String?> {
    val m = GUESTS.find(title) ?: return title to null
    val rest = title.removeRange(m.range).trim().ifEmpty { return title to null }
    return rest to "feat. " + m.groupValues[1].substringAfter(' ').trim()
}

@Composable
private fun TopButtons(album: Album, onBack: () -> Unit) = Box(Modifier.belowStatusBar().padding(start = 16.dp, top = 16.dp, end = 16.dp)) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { BackButton(onBack); Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { ShareAlbumButton(album); EditAlbumButton(album); AddToPlaylistButton(album.songs) } }
}

/** Its name, who made it, and the buttons. */
@Composable
private fun ColumnScope.AlbumHead(album: Album, actions: Actions, align: TextAlign) {
    val name = MaterialTheme.typography.displaySmall
    Text(album.title, style = if (album.title.length > 22) name.copy(fontSize = 28.sp, lineHeight = 34.sp) else name, textAlign = align, maxLines = 3, overflow = TextOverflow.Ellipsis)
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        album.artist?.let { a ->
            Text(a, Modifier.weight(1f, fill = false).offset(x = if (align == TextAlign.Start) (-8).dp else 0.dp).clickableRow { actions.artist(a) }.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val facts = listOfNotNull(album.year?.toString(), album.songs.map { it.format }.distinct().singleOrNull()?.ifEmpty { null }).joinToString("  ·  ")
        if (facts.isNotEmpty()) Text(facts, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
    Spacer(Modifier.height(16.dp))
    Row(Modifier.widthIn(max = 440.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ actions.play(album.songs, 0, false) }, Modifier.weight(1f).height(60.dp), shape = MaterialTheme.shapes.extraLarge) { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(28.dp)); Spacer(Modifier.width(8.dp)); Text("Play", style = MaterialTheme.typography.titleMedium) }
        FilledTonalIconButton({ actions.play(album.songs, 0, true) }, Modifier.size(68.dp, 60.dp), shape = MaterialTheme.shapes.large) { Icon(Icons.Rounded.Shuffle, "Shuffle") }
        DownloadButton(album.songs, Modifier.size(68.dp, 60.dp), MaterialTheme.shapes.large)
    }
}

/** Below the songs: how many, how long, and where they're from. */
@Composable
private fun About(album: Album) = Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)) {
    val long = album.songs.sumOf { it.durationMs }.takeIf { album.songs.all { s -> s.durationMs > 0 } }
    val lent = if (album.fromAddon) 0 else album.songs.count { it.fromAddon }
    val style = MaterialTheme.typography.bodyMedium; val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Text(listOfNotNull(songCount(album.songs.size), long?.let(::roughly)).joinToString("  ·  "), style = style, color = ink)
    if (lent > 0) Text("${album.songs.size - lent} from your TorBox, $lent from your addons", Modifier.padding(top = 2.dp), style = style, color = ink)
}

private fun roughly(ms: Long): String { val m = ((ms + 30_000) / 60_000).coerceAtLeast(1); return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min" }

private const val OTHERS = 10
