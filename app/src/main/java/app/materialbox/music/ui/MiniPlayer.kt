package app.materialbox.music.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.Song
import app.materialbox.music.player.NowPlaying
import dev.chrisbanes.haze.HazeState

/** What's playing, floating above the tabs. */
@Composable
fun MiniPlayer(now: NowPlaying, song: Song, sheet: PlayerSheet, height: Float, haze: HazeState, modifier: Modifier = Modifier) {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val error by container.connect.problem.collectAsStateWithLifecycle()
    val elsewhere = rememberElsewhere()
    val at = rememberPosition(now)
    val swipe = rememberSongSwipe(song)
    val fill = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    Row(
        modifier.height(NavBarControlHeight).graphicsLayer { alpha = (1f - sheet.open.value * 3f).coerceIn(0f, 1f) }
            .frosted(haze)
            .drawBehind { if (now.durationMs > 0) drawRect(fill, size = Size(size.width * (at.toFloat() / now.durationMs).coerceIn(0f, 1f), size.height)) }
            .clickable(onClickLabel = "Open player") { sheet.open() }.dragsSheet(sheet, height).changesSongs(swipe, now).padding(start = 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.weight(1f).fillMaxHeight().onSizeChanged { swipe.width = it.width.toFloat() }.clipToBounds(), contentAlignment = Alignment.CenterStart) {
            swipe.places.forEach { p ->
                key(p.key) {
                    Row(Modifier.graphicsLayer { translationX = swipe.offset(p); alpha = swipe.near(p) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Cover(state.album(p.song.albumId), Modifier.size(48.dp), CircleShape, p.song)
                        Column(Modifier.weight(1f)) {
                            Text(p.song.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val wrong = error.takeIf { p.song.id == song.id }
                            if (wrong == null && elsewhere != null) PlayingOn(elsewhere) else Text(
                                wrong ?: p.song.artist ?: p.song.album, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (wrong != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        PlayPause(now, Modifier.size(48.dp), 28)
    }
}
