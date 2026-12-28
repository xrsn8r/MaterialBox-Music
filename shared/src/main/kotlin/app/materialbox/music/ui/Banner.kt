package app.materialbox.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.materialbox.music.data.Album
import app.materialbox.music.data.Playlist
import com.materialkolor.hct.Hct

/** The colour of a card with this cover on it: strong enough to tell them apart, and text is readable on it. */
@Composable
internal fun rememberShade(cover: String?, title: String): Color {
    val seed = rememberArtworkSeed(cover); val dark = LocalDarkTheme.current
    return remember(seed, title, dark) { shade(seed ?: standInSeed(title), dark) }
}
/** Pure. */
internal fun shade(seed: Int, dark: Boolean): Color = Hct.fromInt(seed).let { Color(Hct.from(it.hue, minOf(it.chroma, if (dark) 46.0 else 30.0), if (dark) 26.0 else 86.0).toInt()) }

/** The full width of the page in the colour of its cover, which melts in from the right. */
@Composable
private fun Banner(title: String, line: String, shade: Color, onClick: () -> Unit, modifier: Modifier, onHold: (() -> Unit)? = null, onPlay: (() -> Unit)? = null, picture: @Composable (Modifier) -> Unit) = Box(
    modifier.fillMaxWidth().height(if (onPlay != null) 124.dp else 112.dp).clip(RoundedCornerShape(28.dp)).background(shade)
        .combinedClickable(onClick = onClick, onLongClickLabel = onHold?.let { "Pin or unpin" }, onLongClick = onHold),
) {
    Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(0.6f).clipToBounds().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent(); drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.25f to Color.Black.copy(alpha = 0.35f), 0.62f to Color.Black), blendMode = BlendMode.DstIn)
    }) { picture(Modifier.wrapContentHeight(unbounded = true).fillMaxWidth()) }
    Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(0.62f).padding(start = 20.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (onPlay != null) FilledIconButton(onPlay, Modifier.align(Alignment.BottomEnd).padding(14.dp).size(48.dp), shape = CircleShape, colors = IconButtonDefaults.filledIconButtonColors(Color.White, Color(0xFF111114))) { Icon(Icons.Rounded.PlayArrow, "Play $title", Modifier.size(28.dp)) }
}

@Composable
internal fun AlbumBanner(album: Album, modifier: Modifier = Modifier, onPlay: (() -> Unit)? = null, onClick: () -> Unit) {
    val spots = LocalCoverSpots.current
    var cover by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val line = listOfNotNull(album.artist, album.year?.toString()).joinToString("  ·  ").ifEmpty { songCount(album.songs.size) }
    Banner(album.title, line, rememberShade(rememberCover(album), album.title), { spots.tap(cover); onClick() }, modifier, onPlay = onPlay) { m -> Cover(album, m.onPlaced { cover = it }, RectangleShape) }
}

@Composable
internal fun PlaylistBanner(p: Playlist, modifier: Modifier = Modifier, onClick: () -> Unit) = Pinnable(p) { hold ->
    Banner(p.name, songCount(p.entries.size), rememberShade(rememberPickCover(remember(p) { Pick.of(p) }), p.name), onClick, modifier, hold) { m -> Box(m) { PlaylistCover(p, Modifier.fillMaxWidth().aspectRatio(1f), RectangleShape) } }
}
