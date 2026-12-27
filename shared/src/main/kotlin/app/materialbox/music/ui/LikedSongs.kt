package app.materialbox.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.Album
import app.materialbox.music.data.Liked.Companion.isIn
import app.materialbox.music.data.Liked.Companion.now
import app.materialbox.music.data.Song

@Composable
fun isLiked(song: Song): Boolean {
    val all by LocalAppContainer.current.liked.songs.collectAsStateWithLifecycle()
    return remember(all, song) { song.isIn(all) }
}

@Composable
internal fun LikedCover(size: Dp, shape: Shape) = LikedCover(Modifier.size(size), shape, size / 2)

@Composable
private fun LikedCover(modifier: Modifier, shape: Shape, star: Dp) = Box(
    modifier.clip(shape).background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.tertiaryContainer))),
    contentAlignment = Alignment.Center,
) { Icon(Icons.Rounded.Star, null, Modifier.size(star), tint = MaterialTheme.colorScheme.onPrimaryContainer) }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LikedScreen(padding: PaddingValues, actions: Actions, onBack: () -> Unit) {
    val actions = remember(actions) { actions.from(Pick.LIKED) }
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val addons by container.addons.installed.collectAsStateWithLifecycle()
    val liked by container.liked.songs.collectAsStateWithLifecycle()
    val saved by container.offline.songs.collectAsStateWithLifecycle()
    val songs = remember(liked, state.songs, addons, saved) { liked.now(state.songs, addons, saved.filterValues { it.done }.keys) }
    val playable = songs.filter { it.second }.map { it.first }
    val covers = rememberCoversOf(remember(songs) { songs.map { it.first } }, state)
    CoverPage(
        covers, padding, onBack, 0.56f, { HeadHaze(covers, if (isPhone) 480.dp else 372.dp) },
        art = { m, shape -> if (covers.isEmpty()) LikedCover(m.aspectRatio(1f), shape, 104.dp) else MixCard(covers, m.aspectRatio(1f), shape) { Badge(Icons.Rounded.Star, MaterialShapes.Cookie9Sided.toShape(), 104.dp, Modifier.align(Alignment.Center)) } },
        buttons = {},
        head = { align ->
            PageTitle("Liked Songs", align)
            if (songs.isEmpty()) Message("No liked songs yet", "Tap the star on the player, and the song goes here.")
            else Text(songsAndLength(songs.map { it.first }), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            if (playable.isNotEmpty()) PageButtons(playable, actions)
        },
    ) {
        itemsIndexed(songs, key = { _, s -> s.first.id }) { i, (song, there) -> KeptSongRow(song, there, state.album(song.albumId), playable, actions, Modifier.cardPart(i, songs.size)) }
    }
}

/** A song from a list that was kept, which may be gone by now. [there] says whether it can be played. */
@Composable
internal fun KeptSongRow(song: Song, there: Boolean, album: Album?, playable: List<Song>, actions: Actions, modifier: Modifier = Modifier, more: @Composable (close: () -> Unit) -> Unit = {}) = SongRow(
    song, { if (there) actions.play(playable, playable.indexOf(song), false) }, modifier.alpha(if (there) 1f else 0.5f),
    subtitle = if (there) song.artist else if (song.fromAddon) "Its addon is off or removed" else "Not in your TorBox any more",
    onAlbum = album?.let { { actions.album(it) } }, inset = 12.dp, playable = there, more = more,
) { Cover(album, Modifier.size(48.dp), MaterialTheme.shapes.small, song) }
