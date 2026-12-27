package app.materialbox.music.ui

import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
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
    ArtworkTheme(seed, coloured = wide) {
        val discs = remember(album) { album.songs.groupBy { it.disc ?: 1 } }
        val page = MaterialTheme.colorScheme.background
        val dark = LocalDarkTheme.current;
        // A black page stays black, but for the light from the cover at its top.
        val top by animateColorAsState(if (wide && seed != null) remember(seed, dark) { Look.of(seed, dark, black = false).top } else page, tween(600), label = "top")
        LazyColumn(Modifier.fillMaxSize().drawBehind { drawRect(Brush.verticalGradient(0f to top, 0.8f to page)) }, contentPadding = padding) {
            item {
                if (wide) Box {
                    MovingCover(album, Modifier.fillMaxWidth().melt(0.42f, 0.86f).onPlaced(LocalPageCover.current), RectangleShape)
                    TopButtons(album, onBack)
                    Column(Modifier.fillMaxWidth().padding(top = with(LocalDensity.current) { window.width.toDp() } - 88.dp, start = 16.dp, end = 16.dp, bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        AlbumHead(album, actions, TextAlign.Center)
                    }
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
                if (discs.size > 1) item("disc$disc") { Text("Disc $disc", Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(songs, key = { it.id }) { song ->
                    SongRow(song, { actions.play(album.songs, album.songs.indexOf(song), false) }, subtitle = song.artist?.takeIf { it != album.artist }) { if (album.id == MusicParser.LOOSE || Addons.isMixed(album.id)) Cover(album, Modifier.size(48.dp), MaterialTheme.shapes.small, song) else TrackNumber(song, it) }
                }
            }
        }
    }
}

@Composable
private fun TopButtons(album: Album, onBack: () -> Unit) = Box(Modifier.belowStatusBar().padding(start = 16.dp, top = 16.dp, end = 16.dp)) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { BackButton(onBack); Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { EditAlbumButton(album); AddToPlaylistButton(album.songs) } }
}

/** Its name, who made it, and the buttons. */
@Composable
private fun ColumnScope.AlbumHead(album: Album, actions: Actions, align: TextAlign) {
    Text(album.title, style = MaterialTheme.typography.headlineMedium, textAlign = align, maxLines = 3, overflow = TextOverflow.Ellipsis)
    album.artist?.let { a ->
        Text(a, Modifier.padding(vertical = 4.dp).offset(x = if (align == TextAlign.Start) (-8).dp else 0.dp).clickableRow { actions.artist(a) }.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, textAlign = align)
    }
    Text(
        listOfNotNull(album.year?.toString(), songCount(album.songs.size), album.songs.map { it.format }.distinct().singleOrNull()?.ifEmpty { null }).joinToString("  ·  "),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val lent = if (album.fromAddon) 0 else album.songs.count { it.fromAddon }
    if (lent > 0) Text("${album.songs.size - lent} from your TorBox, $lent from your addons", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(20.dp))
    Row(Modifier.widthIn(max = 440.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { PlayButtons(album.songs, actions, Modifier.weight(1f)); DownloadButton(album.songs, Modifier.size(56.dp)) }
}
