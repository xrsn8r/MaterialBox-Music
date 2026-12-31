package app.materialbox.music.ui

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.material.icons.rounded.Person
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.Album
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.Song
import app.materialbox.music.player.Saved
import coil3.compose.AsyncImage
import com.materialkolor.hct.Hct

/** The title at the top of every screen, with a back button on pages you went into. */
@Composable
fun ScreenTitle(text: String, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, action: (@Composable () -> Unit)? = null) {
    LocalGlassTop.current?.let { return GlassTitle(it, text, modifier, onBack, action) }
    Row(
        modifier.fillMaxWidth().heightIn(min = 72.dp).padding(top = 16.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (onBack != null) BackButton(onBack)
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (action != null) HeadButtons(action)
    }
}

@Composable
fun BackButton(onBack: () -> Unit) = if (LocalLiquidGlass.current) Box(Modifier.size(48.dp).clearGlass().clickable(role = Role.Button, onClick = onBack), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.ArrowBackIosNew, "Back", Modifier.size(20.dp)) }
else FilledTonalIconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LoadingBox(modifier: Modifier = Modifier) = Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { if (LocalLiquidGlass.current) CircularProgressIndicator(Modifier.size(32.dp), MaterialTheme.colorScheme.onSurfaceVariant, strokeWidth = 3.dp) else LoadingIndicator(Modifier.size(56.dp)) }

/** A centred message for a page with nothing on it. */
@Composable
fun Message(title: String, body: String, modifier: Modifier = Modifier, /** Only in the glass style, above the words. */ icon: ImageVector? = null, action: @Composable () -> Unit = {}) {
    Column(modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (icon != null && LocalLiquidGlass.current) Icon(icon, null, Modifier.padding(bottom = 8.dp).size(44.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        action()
    }
}

/** The saved cover's path once there is one. Looks for it (in TorBox, then inside the songs) the first time. */
@Composable
fun rememberCover(album: Album?, song: Song? = null): String? {
    if (song?.fromAddon == true) return song.coverUrl ?: rememberFound(song)
    if (album?.fromAddon == true) return album.coverUrl ?: if (album.id.split(':').getOrNull(2) == "album") rememberFound(null, album) else null
    val library = LocalAppContainer.current.library
    val saved by library.covers.collectAsStateWithLifecycle()
    // Singles don't share a cover: each has its own.
    val single = song?.takeIf { it.albumId == MusicParser.LOOSE } ?: album?.takeIf { it.id == MusicParser.LOOSE }?.songs?.firstOrNull()
    val key = single?.let(library::keyOf) ?: album?.let(library::keyOf)
    val path by produceState(key?.let(library::coverFile)?.takeIf { it.exists() }?.path, key, single?.id ?: album?.id, saved) {
        value = (if (single != null) library.cover(single) else album?.let { library.cover(it) })?.path
    }
    return path
}

/** A cover from a file or an address. It fills its place. */
@Composable
internal fun CoverImage(from: Any?, modifier: Modifier = Modifier, onError: () -> Unit = {}) =
    AsyncImage(from, null, modifier, contentScale = ContentScale.Crop, onError = { onError() })

/** The cover for something from an addon that came without one. */
@Composable
private fun rememberFound(song: Song?, album: Album? = null): String? {
    val library = LocalAppContainer.current.library
    val saved by library.covers.collectAsStateWithLifecycle()
    val key = song?.let(library::keyOf) ?: album?.let(library::keyOf) ?: return null
    return produceState(library.coverFile(key).takeIf { it.exists() }?.path, key, saved) { value = (if (song != null) library.cover(song) else library.cover(album!!))?.path }.value
}

@Composable
fun Cover(album: Album?, modifier: Modifier = Modifier, shape: Shape = MaterialTheme.shapes.large, song: Song? = null) {
    val given = rememberCover(album, song)
    var broken by remember(given) { mutableStateOf(false) }
    val path = if (broken) (if (song?.fromAddon == true) rememberFound(song) else album?.takeIf { it.fromAddon }?.let { rememberFound(null, it) }) else given
    Box(modifier.aspectRatio(1f).clip(shape).background(standIn(song?.takeIf { it.fromAddon || it.albumId == MusicParser.LOOSE }?.title ?: album?.title.orEmpty())), contentAlignment = Alignment.Center) {
        if (path != null) CoverImage(path, Modifier.fillMaxSize()) { broken = true }
        else Icon(Icons.Rounded.MusicNote, null, Modifier.fillMaxSize(0.34f), tint = Color.White.copy(alpha = 0.35f))
    }
}

private fun standInHue(title: String) = title.hashCode().mod(360).toDouble()
/** The colour that goes with [standIn]. */
internal fun standInSeed(title: String) = Hct.from(standInHue(title), 36.0, 40.0).toInt()

/** A dark, soft gradient for albums without a cover; always the same one for the same title. */
@Composable
private fun standIn(title: String): Brush = remember(title) {
    val hue = standInHue(title)
    fun tone(h: Double, t: Double) = Color(Hct.from(h % 360, 28.0, t).toInt())
    Brush.linearGradient(listOf(tone(hue, 34.0), tone(hue + 40, 16.0)))
}

@Composable
fun AlbumCard(album: Album, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val source = rememberCoverSource(album)
    Column(modifier.clip(MaterialTheme.shapes.large).clickable { source.tap(); onClick() }) {
        Cover(album, Modifier.fillMaxWidth().opensFrom(source))
        if (LocalLiquidGlass.current) return@Column CardText(album.title, album.artist ?: songCount(album.songs.size))
        Text(album.title, Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            album.artist ?: songCount(album.songs.size), Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Opens the page of an artist from the menu of any song. Null where that makes no sense. */
val LocalOpenArtist = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** One song in a list. [leading] is its track number or cover. */
@Composable
fun SongRow(
    song: Song, onClick: () -> Unit, modifier: Modifier = Modifier, subtitle: String? = song.artist,
    onAlbum: (() -> Unit)? = null, inset: Dp = 16.dp, playable: Boolean = true, title: String = song.title, /** Off in rows that move sideways themselves. */ swipes: Boolean = true, more: @Composable (close: () -> Unit) -> Unit = {}, leading: @Composable (current: Boolean) -> Unit,
) {
    val addons = LocalAppContainer.current.addons
    val player = LocalAppContainer.current.player
    val now by player.now.collectAsStateWithLifecycle()
    val current = now.songId == song.id
    val container = LocalAppContainer.current
    val offline = container.offline
    val stars = LocalAppContainer.current.liked
    val saved = offline.songs.collectAsStateWithLifecycle().value[song.id]
    var menu by remember { mutableStateOf(false) }
    val glass = LocalLiquidGlass.current
    fun next() { addons.remember(listOf(song)); player.playNext(listOf(song.id)) }
    fun queue() { addons.remember(listOf(song)); player.addToQueue(listOf(song.id)) }
    SwipeToQueue(playable && swipes, ::queue, ::next, modifier) { Row(
        Modifier.fillMaxWidth().onMenuClick { menu = true }.clickable(onClick = onClick).padding(start = inset, end = (inset - 12.dp).coerceAtLeast(0.dp)).heightIn(min = 58.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        leading(current)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = if (current && !glass) FontWeight.Bold else null, color = if (current && glass) MaterialTheme.colorScheme.primary else Color.Unspecified, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                if (current && glass) Icon(if (now.playing) Icons.Rounded.GraphicEq else Icons.Rounded.Pause, null, Modifier.padding(end = 6.dp).size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        saved?.let { SavedMark(it) }
        if (song.durationMs > 0 && !glass) Text(time(song.durationMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Options for ${song.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            GlassMenu(menu, { menu = false }) {
                val liked = isLiked(song)
                DropdownMenuItem({ Text(if (liked) "Remove star" else "Add star") }, { menu = false; stars.toggle(song) }, leadingIcon = { Icon(if (liked) Icons.Rounded.Star else Icons.Rounded.StarBorder, null) })
                AddToPlaylistItem(song) { menu = false }
                more { menu = false }
                EditDetailsItem(song) { menu = false }
                ShareSongItem(song) { menu = false }
                val openArtist = LocalOpenArtist.current
                val by = remember(song) { container.library.state.value.artistOf(song) }
                val toArtist: @Composable () -> Unit = { if (openArtist != null && by != null) DropdownMenuItem({ Text("Go to artist") }, { menu = false; openArtist(by) }, leadingIcon = { Icon(Icons.Rounded.Person, null) }) }
                if (!playable) { toArtist(); return@GlassMenu }
                DropdownMenuItem({ Text("Play next") }, { menu = false; next() }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistPlay, null) })
                DropdownMenuItem({ Text("Add to queue") }, { menu = false; queue() }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null) })
                if (by != null) StartRadioItem(song) { menu = false }
                if (saved == null || saved.failed) DropdownMenuItem({ Text(if (saved == null) "Download" else "Try download again") }, { menu = false; container.download(listOf(song)) }, leadingIcon = { Icon(Icons.Rounded.Download, null) })
                else DropdownMenuItem({ Text(if (saved.done) "Remove download" else "Cancel download") }, { menu = false; offline.remove(listOf(song.id)) }, leadingIcon = { Icon(Icons.Rounded.Delete, null) })
                if (onAlbum != null) DropdownMenuItem({ Text("Go to album") }, { menu = false; onAlbum() }, leadingIcon = { Icon(Icons.Rounded.Album, null) })
                toArtist()
            }
        }
    } }
}

/** Small sign that a song is on the phone, or on its way there. */
@Composable
private fun SavedMark(saved: Saved) = when {
    saved.done -> Icon(Icons.Rounded.DownloadDone, "Downloaded", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
    saved.failed -> Icon(Icons.Rounded.ErrorOutline, "Download failed", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
    saved.progress > 0f -> CircularProgressIndicator({ saved.progress }, Modifier.size(18.dp).semantics { contentDescription = "Downloading" }, strokeWidth = 2.dp)
    else -> Icon(Icons.Rounded.Schedule, "Waiting to download", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Downloads a whole album; while that runs it shows how far along it is, and afterwards removes it again. */
@Composable
fun DownloadButton(songs: List<Song>, modifier: Modifier = Modifier) {
    val container = LocalAppContainer.current
    val offline = container.offline
    val all by offline.songs.collectAsStateWithLifecycle()
    var ask by remember { mutableStateOf(false) }
    val mine = songs.mapNotNull { all[it.id] }
    val running = mine.any { !it.done && !it.failed }
    val done = songs.isNotEmpty() && mine.size == songs.size && mine.all { it.done }
    val ids = songs.map { it.id }
    val label = if (running) "Downloading album" else if (done) "Downloaded" else "Download album"
    Box(modifier.size(ButtonHeight).then(if (LocalLiquidGlass.current) Modifier.clearGlass() else Modifier.clip(CircleShape).background(roundFill())).clickable(role = Role.Button) { if (running || done) ask = true else container.download(songs) }.semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        when {
            running -> CircularProgressIndicator({ mine.sumOf { (if (it.done) 1f else it.progress).toDouble() }.toFloat() / songs.size }, Modifier.size(28.dp), strokeWidth = 3.dp)
            done -> Icon(Icons.Rounded.DownloadDone, null)
            else -> Icon(Icons.Rounded.Download, null)
        }
    }
    if (ask) AlertDialog(
        { ask = false }, title = { Text(if (done) "Remove these downloads?" else "Stop downloading?") },
        text = { Text("${songCount(songs.size)} will stream again, as long as ${if (songs.first().fromAddon) "the addon" else "your TorBox"} still has them.") },
        confirmButton = { TextButton({ ask = false; offline.remove(ids) }) { Text(if (done) "Remove" else "Stop") } },
        dismissButton = { TextButton({ ask = false }) { Text(if (done) "Keep" else "Carry on") } },
    )
}

@Composable
fun TrackNumber(number: Int?, current: Boolean) = Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
    if (current) Icon(Icons.Rounded.GraphicEq, null, Modifier.size(22.dp).semantics { contentDescription = "Now playing" })
    else Text(number?.toString() ?: "–", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Keeps the status bar icons readable over whatever scrolls behind them. */
@Composable
fun StatusBarScrim(modifier: Modifier = Modifier, page: Color = MaterialTheme.colorScheme.background) {
    val bar = with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp() }
    Box(modifier.fillMaxWidth().height(bar + 28.dp).background(Brush.verticalGradient(0f to page.copy(alpha = 0.85f), 0.5f to page.copy(alpha = 0.55f), 1f to Color.Transparent)))
}

@Composable
fun Modifier.clickableRow(onClick: () -> Unit): Modifier = clip(MaterialTheme.shapes.large).clickable(onClick = onClick)

fun songCount(n: Int) = if (n == 1) "1 song" else "$n songs"

fun time(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
