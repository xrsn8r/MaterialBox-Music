package app.materialbox.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import app.materialbox.music.data.Song
import coil3.compose.AsyncImage
import com.materialkolor.hct.Hct

/** The title at the top of every screen, with a back button on pages you went into. */
@Composable
fun ScreenTitle(text: String, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, action: @Composable () -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 72.dp).padding(top = 16.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (onBack != null) BackButton(onBack)
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        action()
    }
}

@Composable
fun BackButton(onBack: () -> Unit) = FilledTonalIconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LoadingBox(modifier: Modifier = Modifier) = Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator(Modifier.size(56.dp)) }

/** A centred message for a page with nothing on it. */
@Composable
fun Message(title: String, body: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    Column(modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        action()
    }
}

/** The saved cover's path once there is one. Looks for it (in TorBox, then inside the songs) the first time. */
@Composable
fun rememberCover(album: Album?): String? {
    val library = LocalAppContainer.current.library
    val saved by library.covers.collectAsStateWithLifecycle()
    val path by produceState(album?.let { library.coverFile(it.id) }?.takeIf { it.exists() }?.path, album?.id, saved) {
        value = album?.let { library.cover(it, deep = true)?.path }
    }
    return path
}

@Composable
fun Cover(album: Album?, modifier: Modifier = Modifier, shape: Shape = MaterialTheme.shapes.large) {
    val path = rememberCover(album)
    Box(modifier.aspectRatio(1f).clip(shape).background(standIn(album?.title.orEmpty())), contentAlignment = Alignment.Center) {
        if (path != null) AsyncImage(path, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Rounded.MusicNote, null, Modifier.fillMaxSize(0.34f), tint = Color.White.copy(alpha = 0.35f))
    }
}

/** A dark, soft gradient for albums without a cover; always the same one for the same title. */
@Composable
private fun standIn(title: String): Brush = remember(title) {
    val hue = (title.hashCode().mod(360)).toDouble()
    fun tone(h: Double, t: Double) = Color(Hct.from(h % 360, 28.0, t).toInt())
    Brush.linearGradient(listOf(tone(hue, 34.0), tone(hue + 40, 16.0)))
}

@Composable
fun AlbumCard(album: Album, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.clip(MaterialTheme.shapes.large).clickable(onClick = onClick)) {
        Cover(album, Modifier.fillMaxWidth())
        Text(album.title, Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            album.artist ?: songCount(album.songs.size), Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** One song in a list. [leading] is its track number or cover. */
@Composable
fun SongRow(
    song: Song, onClick: () -> Unit, modifier: Modifier = Modifier, subtitle: String? = song.artist,
    onAlbum: (() -> Unit)? = null, inset: Dp = 16.dp, leading: @Composable (current: Boolean) -> Unit,
) {
    val player = LocalAppContainer.current.player
    val now by player.now.collectAsStateWithLifecycle()
    val current = now.songId == song.id
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = inset, end = (inset - 12.dp).coerceAtLeast(0.dp)).heightIn(min = 64.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        leading(current)
        Column(Modifier.weight(1f)) {
            Text(song.title, style = MaterialTheme.typography.bodyLarge, color = if (current) MaterialTheme.colorScheme.primary else Color.Unspecified, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrEmpty()) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (song.durationMs > 0) Text(time(song.durationMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Options for ${song.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            DropdownMenu(menu, { menu = false }, shape = MaterialTheme.shapes.large) {
                DropdownMenuItem({ Text("Play next") }, { menu = false; player.playNext(listOf(song.id)) }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistPlay, null) })
                DropdownMenuItem({ Text("Add to queue") }, { menu = false; player.addToQueue(listOf(song.id)) }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null) })
                if (onAlbum != null) DropdownMenuItem({ Text("Go to album") }, { menu = false; onAlbum() }, leadingIcon = { Icon(Icons.Rounded.Album, null) })
            }
        }
    }
}

@Composable
fun TrackNumber(song: Song, current: Boolean) = Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
    if (current) Icon(Icons.Rounded.GraphicEq, null, Modifier.size(20.dp).semantics { contentDescription = "Now playing" }, tint = MaterialTheme.colorScheme.primary)
    else Text(song.track?.toString() ?: "–", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The cover, blurred into a haze that fades into the page. */
@Composable
fun CoverHaze(path: String?, height: Dp, modifier: Modifier = Modifier, strength: Float = if (LocalDarkTheme.current) 0.55f else 0.4f) {
    val art = rememberSoftArt(path) ?: return
    val page = MaterialTheme.colorScheme.background
    Box(modifier.fillMaxWidth().height(height)) {
        androidx.compose.foundation.Image(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = strength)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to page.copy(alpha = 0.1f), 0.6f to page.copy(alpha = 0.6f), 1f to page)))
    }
}

/** Keeps the status bar icons readable over whatever scrolls behind them. */
@Composable
fun StatusBarScrim(modifier: Modifier = Modifier) {
    val page = MaterialTheme.colorScheme.background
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
