package app.materialbox.music.ui

import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.Album
import app.materialbox.music.data.Endless
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.PlayerStyle
import app.materialbox.music.data.Song
import app.materialbox.music.data.sameTitle
import app.materialbox.music.player.NowPlaying
import app.materialbox.music.player.Repeat

@Composable
internal fun SongTitle(now: NowPlaying, song: Song, album: Album?, sheet: PlayerSheet, actions: Actions, large: Boolean, wide: Boolean, heading: Heading?, onFindLyrics: () -> Unit, onSleep: () -> Unit, onEqualizer: () -> Unit, modifier: Modifier) {
    val container = LocalAppContainer.current
    val style = LocalPlayerStyle.current
    val own = style.own
    val error by container.connect.problem.collectAsStateWithLifecycle()
    val artist = song.artist
    val toArtist: (() -> Unit)? = if (artist == null) null else ({ sheet.close(); actions.artist(container.library.state.value.artistOf(song) ?: artist) })
    val star = @Composable {
        val liked = isLiked(song)
        val spot = style == PlayerStyle.SPOTIFY
        Round(if (spot) (if (liked) Icons.Rounded.CheckCircle else Icons.Rounded.AddCircleOutline) else if (liked) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Star", Modifier.semantics { stateDescription = if (liked) "On" else "Off" }, if (spot && liked) Green else null) { container.liked.toggle(song) }
    }
    val menu = @Composable { SongMenu(now, song, album, sheet, actions, onFindLyrics, onSleep, onEqualizer) }
    val problem = @Composable { Text(error.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    val by = @Composable { who: String?, look: TextStyle, color: Color -> if (who != null) Text(who, Modifier.clip(MaterialTheme.shapes.small).clickable { toArtist?.invoke() }, style = look, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    if (heading != null) {
        val title = @Composable { Text(headline(song.title).first, Modifier.fillMaxWidth(), style = heading.style, maxLines = heading.lines, overflow = TextOverflow.Ellipsis) }
        val row = @Composable { Row(Modifier.fillMaxWidth().height(HeadRow), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { if (error != null) problem() else by(credit(song.title, artist), MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), playerInk.copy(alpha = 0.8f)) }
            Row { menu(); star() }
        } }
        return Column(modifier.fillMaxWidth(), if (style == PlayerStyle.PAGE) Arrangement.Top else Arrangement.Bottom) { if (style == PlayerStyle.PAGE) { row(); title() } else { title(); row() } }
    }
    if (large && !wide && style == PlayerStyle.BLOOM) return Row(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        star()
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(song.title, Modifier.basicMarquee(), style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold), maxLines = 1)
            if (error != null) problem() else by(artist, MaterialTheme.typography.bodyLarge, Soft)
        }
        menu()
    }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(song.title, Modifier.basicMarquee(), style = if (large) (if (own) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge).copy(fontWeight = FontWeight.Bold) else MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
            if (error != null) problem()
            else Row(verticalAlignment = Alignment.CenterVertically) {
                if (artist != null) Text(
                    artist, Modifier.clip(MaterialTheme.shapes.small).clickable { toArtist?.invoke() },
                    style = if (large) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium, color = if (large && own) playerInk.copy(alpha = 0.85f) else Soft, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                // Not when it only repeats the title.
                val from = listOfNotNull(song.album.takeIf { album?.id != MusicParser.LOOSE && it.isNotBlank() && !sameTitle(it, song.title) }, album?.year?.toString())
                if (large && (own || wide) && from.isNotEmpty()) Text(
                    (if (artist != null) "  ·  " else "") + from.joinToString(" · ").uppercase(), Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace), color = Soft, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row {
            // That menu is somewhere else already in some styles.
            if (style != PlayerStyle.APPLE && (!style.header || wide)) menu()
            star()
            if (style == PlayerStyle.APPLE) menu()
        }
    }
}

/** A title for where it's the largest thing on the page, and the guests that were in it. */
internal fun headline(title: String): Pair<String, String?> {
    val found = IN_BRACKETS.find(title) ?: AT_END.find(title) ?: return title to null
    val rest = title.removeRange(found.range).trim().ifEmpty { return title to null }
    return rest to found.groupValues[1].trim()
}
private val IN_BRACKETS = Regex("""\s*[(\[]\s*(?:feat|ft|featuring)\b\.?\s*([^)\]]+)[)\]]""", RegexOption.IGNORE_CASE)
private val AT_END = Regex("""\s+(?:feat|ft|featuring)\b\.?\s+([^(\[]+)$""", RegexOption.IGNORE_CASE)

/** Who it's by, with the guests that [headline] left out unless they're named already. */
internal fun credit(title: String, artist: String?): String? {
    val guests = headline(title).second ?: return artist
    val first = guests.split(',', '&').first().trim()
    return if (artist == null) "feat. $guests" else if (artist.contains(first, ignoreCase = true)) artist else "$artist feat. $guests"
}

/** The artist and the buttons beside a large title. */
internal val HeadRow = 48.dp

@Composable
internal fun SongMenu(now: NowPlaying, song: Song, album: Album?, sheet: PlayerSheet, actions: Actions, onFindLyrics: () -> Unit, onSleep: () -> Unit, onEqualizer: () -> Unit) {
    val library = LocalAppContainer.current.library
    val artist = song.artist
    More(now, song, artist?.let { a -> { sheet.close(); actions.artist(library.state.value.artistOf(song) ?: a) } }, album?.let { a -> { sheet.close(); actions.album(a) } }, onFindLyrics, onSleep, onEqualizer)
}

/** The circle is small, but what you can hit isn't. */
@Composable
internal fun Round(icon: ImageVector, label: String, modifier: Modifier = Modifier, tint: Color? = null, onClick: () -> Unit) = IconButton(onClick, modifier.size(width = 44.dp, height = 48.dp)) {
    Box(Modifier.size(34.dp).background(playerInk.copy(alpha = if (LocalPlayerStyle.current.let { it.own && it != PlayerStyle.HAZE }) 0.1f else 0f), CircleShape), contentAlignment = Alignment.Center) { Icon(icon, label, Modifier.size(if (LocalPlayerStyle.current.let { it.own && it != PlayerStyle.HAZE }) 22.dp else 26.dp), tint = tint ?: LocalContentColor.current) }
}

@Composable
private fun More(now: NowPlaying, song: Song, toArtist: (() -> Unit)?, toAlbum: (() -> Unit)?, onFindLyrics: () -> Unit, onSleep: () -> Unit, onEqualizer: () -> Unit) {
    val container = LocalAppContainer.current
    val player = container.player
    val offline = container.offline
    val saved = offline.songs.collectAsStateWithLifecycle().value[song.id]
    var open by remember { mutableStateOf(false) }
    Box {
        Round(Icons.Rounded.MoreHoriz, "More") { open = true }
        GlassMenu(open, { open = false }) {
            // These two stay open, so you can see what you've set.
            DropdownMenuItem({ Text("Shuffle") }, { player.shuffle(!now.shuffle) }, Modifier.semantics { stateDescription = if (now.shuffle) "On" else "Off" }, leadingIcon = { Icon(Icons.Rounded.Shuffle, null) }, trailingIcon = { if (now.shuffle) Icon(Icons.Rounded.Check, null) })
            val repeat = when (now.repeat) { Repeat.ONE -> "Repeat this song"; Repeat.ALL -> "Repeat the queue"; else -> "Repeat" }
            DropdownMenuItem({ Text(repeat) }, { player.repeat(Repeat.next(now.repeat)) }, leadingIcon = { Icon(if (now.repeat == Repeat.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, null) }, trailingIcon = { if (now.repeat != Repeat.OFF) Icon(Icons.Rounded.Check, null) })
            val prefs by container.settings.prefs.collectAsStateWithLifecycle()
            val endless = prefs?.endless == true
            DropdownMenuItem({ Text("Endless queue") }, { setEndless(container, !endless) }, Modifier.semantics { stateDescription = if (endless) "On" else "Off" }, leadingIcon = { Icon(Icons.Rounded.AllInclusive, null) }, trailingIcon = { if (endless) Icon(Icons.Rounded.Check, null) })
            val sleeps = rememberSleep()
            DropdownMenuItem({ Text(sleeps ?: "Sleep timer") }, { open = false; onSleep() }, leadingIcon = { Icon(Icons.Rounded.Bedtime, null) })
            val shaped = container.sound.equalizer.collectAsStateWithLifecycle().value.on
            DropdownMenuItem({ Text("Equalizer") }, { open = false; onEqualizer() }, Modifier.semantics { stateDescription = if (shaped) "On" else "Off" }, leadingIcon = { Icon(Icons.Rounded.GraphicEq, null) }, trailingIcon = { if (shaped) Icon(Icons.Rounded.Check, null) })
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            if (toArtist != null) StartRadioItem(song) { open = false }
            AddToPlaylistItem(song) { open = false }
            EditDetailsItem(song) { open = false }
            ShareSongItem(song) { open = false }
            if (toAlbum != null) DropdownMenuItem({ Text("Go to album") }, { open = false; toAlbum() }, leadingIcon = { Icon(Icons.Rounded.Album, null) })
            if (toArtist != null) DropdownMenuItem({ Text("Go to artist") }, { open = false; toArtist() }, leadingIcon = { Icon(Icons.Rounded.Person, null) })
            DropdownMenuItem({ Text("Search lyrics") }, { open = false; onFindLyrics() }, leadingIcon = { Icon(Icons.Rounded.Lyrics, null) })
            if (saved == null || saved.failed) DropdownMenuItem({ Text("Download") }, { open = false; container.download(listOf(song)) }, leadingIcon = { Icon(Icons.Rounded.Download, null) })
            else DropdownMenuItem({ Text(if (saved.done) "Remove download" else "Cancel download") }, { open = false; offline.remove(listOf(song.id)) }, leadingIcon = { Icon(Icons.Rounded.Delete, null) })
        }
    }
}
