package app.materialbox.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.LibraryState
import app.materialbox.music.data.Smart
import app.materialbox.music.data.SmartSong
import app.materialbox.music.data.Song
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val Smart.icon: ImageVector get() = when (this) {
    Smart.REPEAT -> Icons.Rounded.Repeat; Smart.MOST -> Icons.Rounded.EmojiEvents; Smart.NEW -> Icons.Rounded.NewReleases
    Smart.FORGOTTEN -> Icons.Rounded.History; Smart.UNPLAYED -> Icons.Rounded.Explore
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Smart.shape(): Shape = when (this) {
    Smart.REPEAT -> MaterialShapes.Cookie9Sided; Smart.MOST -> MaterialShapes.Sunny; Smart.NEW -> MaterialShapes.Clover4Leaf
    Smart.FORGOTTEN -> MaterialShapes.Cookie6Sided; Smart.UNPLAYED -> MaterialShapes.Flower
}.toShape()

/** The covers of the first few albums among [songs]. */
@Composable
internal fun rememberCoversOf(songs: List<Song>, state: LibraryState, most: Int = 4): List<String> =
    remember(songs) { songs.distinctBy { it.albumId }.take(most) }.map { rememberCover(state.album(it.albumId), it) }.filterNotNull().distinct()

/** An icon in one of Material's shapes. */
@Composable
internal fun Badge(icon: ImageVector, shape: Shape, size: Dp, modifier: Modifier = Modifier) = Box(modifier.size(size).clip(shape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
    Icon(icon, null, Modifier.size(size * 0.46f))
}

/** A card in the colours of [covers]. */
@Composable
internal fun MixCard(covers: List<String>, modifier: Modifier = Modifier, shape: Shape = MaterialTheme.shapes.large, columns: Int = 2, content: @Composable BoxScope.() -> Unit) = Box(modifier.clip(shape)) {
    Haze(rememberMix(covers, columns, 2), Modifier.matchParentSize(), strength = 1.25f)
    content()
}

@Composable
private fun SmartCover(smart: Smart, songs: List<SmartSong>, state: LibraryState, modifier: Modifier, shape: Shape = MaterialTheme.shapes.large, badge: Dp, titled: Boolean) =
    // Each starts with another cover, as they often hold the same music.
    MixCard(rememberCoversOf(songs.map { it.song }, state).let { all -> List(all.size) { all[(it + smart.ordinal) % all.size] } }, modifier, shape) {
        if (titled) CardText(smart.icon, smart.shape(), smart.title, null, badge)
        else Badge(smart.icon, smart.shape(), badge, Modifier.align(Alignment.Center))
    }

@Composable
private fun CardText(icon: ImageVector, shape: Shape, title: String, line: String?, badge: Dp = 44.dp) = Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
    Badge(icon, shape, badge)
    Column {
        Text(title, style = MaterialTheme.typography.titleMedium.copy(fontFamily = HeaderFont), maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (line != null) Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The playlists that fill themselves, on Home. In December and January your year comes first. */
@Composable
internal fun ForYou(actions: Actions) {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val made by container.made.collectAsStateWithLifecycle()
    val lists = made?.lists.orEmpty().filterValues { it.isNotEmpty() }
    val year = made?.year
    if (lists.isEmpty() && year == null) return
    Column(Modifier.padding(bottom = 16.dp)) {
        RowTitle("For you")
        SideRow {
            if (year != null) item { YearCard(year, rememberCoversOf(lists[Smart.MOST].orEmpty().map { it.song }, state), Modifier.size(152.dp)) { actions.recap(year) } }
            // Without keys: the row would stay with the card it began with when others arrive before it.
            items(lists.entries.toList()) { (smart, songs) ->
                SmartCover(smart, songs, state, Modifier.size(152.dp).clip(MaterialTheme.shapes.large).clickable { actions.smart(smart) }, badge = 44.dp, titled = true)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun YearCard(year: Int, covers: List<String>, modifier: Modifier, columns: Int = 2, onClick: () -> Unit) = MixCard(covers, modifier.clip(MaterialTheme.shapes.large).clickable(onClick = onClick), columns = columns) {
    CardText(Icons.Rounded.AutoAwesome, MaterialShapes.SoftBurst.toShape(), "Your $year", if (year == LocalDate.now().year) "in music, so far" else "in music")
}

/** In the library, where an empty one says when it fills up. */
@Composable
internal fun SmartRow(smart: Smart, songs: List<SmartSong>, state: LibraryState, inset: Dp, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).clickable(onClick = onClick).padding(horizontal = inset, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    SmartCover(smart, songs, state, Modifier.size(56.dp), MaterialTheme.shapes.small, 32.dp, titled = false)
    Column(Modifier.weight(1f)) {
        Text(smart.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (songs.isEmpty()) smart.later else songCount(songs.size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The colours of [covers] at the top of a page, fading into it. */
@Composable
internal fun HeadHaze(covers: List<String>, height: Dp) {
    val page = MaterialTheme.colorScheme.background
    Box(Modifier.fillMaxWidth().height(height)) {
        Haze(rememberMix(covers, 2, 2), Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to page.copy(alpha = 0f), 0.5f to page.copy(alpha = 0.5f), 1f to page)))
        if (!isPhone) Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to page, 0.3f to page.copy(alpha = 0f))))
    }
}

@Composable
internal fun SmartScreen(smart: Smart, padding: PaddingValues, actions: Actions, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val made by container.made.collectAsStateWithLifecycle()
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val all = made?.lists?.get(smart) ?: return
    val songs = remember(all) { all.map { it.song } }
    val covers = rememberCoversOf(songs, state)
    CoverPage(
        covers, padding, onBack, 0.56f, { HeadHaze(covers, if (isPhone) 480.dp else 372.dp) },
        art = { m, shape -> SmartCover(smart, all, state, m.aspectRatio(1f), shape, 104.dp, titled = false) },
        buttons = { if (songs.isNotEmpty()) AddToPlaylistButton(songs) },
        head = { align ->
            PageTitle(smart.title, align)
            Text(smart.about, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = align)
            if (songs.isNotEmpty()) Text(songsAndLength(songs), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else Message("Nothing here yet", if (prefs?.history == false && smart != Smart.NEW) "It needs the listening history, which is off. Turn it on under Settings → Playback." else smart.later)
            Spacer(Modifier.height(16.dp))
            if (songs.isNotEmpty()) PageButtons(songs, actions)
        },
    ) {
        itemsIndexed(all, key = { _, s -> s.song.id }) { i, s ->
            val album = state.album(s.song.albumId)
            SongRow(
                s.song, { actions.play(songs, songs.indexOf(s.song), false) }, Modifier.animateItem().cardPart(i, all.size), subtitle = listOfNotNull(s.song.artist, s.line(smart)).joinToString("  ·  "),
                onAlbum = album?.let { { actions.album(it) } }, inset = 12.dp,
            ) { Cover(album, Modifier.size(48.dp), MaterialTheme.shapes.small, s.song) }
        }
    }
}

private fun SmartSong.line(smart: Smart): String? = when (smart) {
    Smart.REPEAT, Smart.MOST -> plays(plays)
    Smart.FORGOTTEN -> "last in " + Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault()).let { it.format(DateTimeFormatter.ofPattern(if (it.year == LocalDate.now().year) "LLLL" else "LLLL yyyy")) }
    else -> null
}
