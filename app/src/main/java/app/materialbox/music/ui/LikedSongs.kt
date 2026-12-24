package app.materialbox.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import app.materialbox.music.data.Liked.Companion.isIn
import app.materialbox.music.data.Liked.Companion.now
import app.materialbox.music.data.Song

@Composable
fun isLiked(song: Song): Boolean {
    val all by LocalAppContainer.current.liked.songs.collectAsStateWithLifecycle()
    return remember(all, song) { song.isIn(all) }
}

@Composable
private fun LikedCover(size: Dp, shape: Shape) = Box(
    Modifier.size(size).clip(shape).background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.tertiaryContainer))),
    contentAlignment = Alignment.Center,
) { Icon(Icons.Rounded.Star, null, Modifier.size(size / 2), tint = MaterialTheme.colorScheme.onPrimaryContainer) }

/** The playlist's place in the library. It appears with the first star. */
@Composable
fun LikedRow(count: Int, inset: Dp, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().then(Modifier.clickableRow(onClick)).padding(horizontal = inset, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    LikedCover(56.dp, MaterialTheme.shapes.small)
    Column {
        Text("Liked Songs", style = MaterialTheme.typography.bodyLarge)
        Text(songCount(count), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun LikedScreen(padding: PaddingValues, actions: Actions, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val addons by container.addons.installed.collectAsStateWithLifecycle()
    val liked by container.liked.songs.collectAsStateWithLifecycle()
    val saved by container.offline.songs.collectAsStateWithLifecycle()
    val songs = remember(liked, state.songs, addons, saved) { liked.now(state.songs, addons, saved.filterValues { it.done }.keys) }
    val playable = songs.filter { it.second }.map { it.first }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = padding) {
        item("title") { ScreenTitle("Liked Songs", Modifier.padding(horizontal = 16.dp), onBack) }
        if (songs.isEmpty()) item("none") { Message("No liked songs yet", "Tap the star on the player, and the song goes here.") }
        if (playable.isNotEmpty()) item("play") {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(songCount(songs.size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                PlayButtons(playable, actions)
                Spacer(Modifier.height(12.dp))
            }
        }
        items(songs, key = { it.first.id }) { (song, there) ->
            val album = state.album(song.albumId)
            SongRow(
                song, { if (there) actions.play(playable, playable.indexOf(song), false) }, Modifier.alpha(if (there) 1f else 0.5f),
                subtitle = if (there) song.artist else if (song.fromAddon) "Its addon is off or removed" else "Not in your TorBox any more",
                onAlbum = album?.let { { actions.album(it) } }, playable = there,
            ) { Cover(album, Modifier.size(48.dp), MaterialTheme.shapes.small, song) }
        }
    }
}
