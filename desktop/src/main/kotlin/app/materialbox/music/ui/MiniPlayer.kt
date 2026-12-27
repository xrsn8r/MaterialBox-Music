package app.materialbox.music.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Rectangle
import java.awt.Window

internal const val MINI_WIDTH = 360
internal const val MINI_HEIGHT = 96

/** Where it was last time, or the bottom right corner when that isn't on any screen now. */
internal fun miniPlace(x: Int?, y: Int?, screens: List<Rectangle>, main: Rectangle): Point {
    if (x != null && y != null && screens.any { it.contains(Rectangle(x, y, MINI_WIDTH, MINI_HEIGHT)) }) return Point(x, y)
    return Point(main.x + main.width - MINI_WIDTH - 16, main.y + main.height - MINI_HEIGHT - 16)
}
internal fun screens(): List<Rectangle> = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.defaultConfiguration.bounds }

/** What's playing in a small window that stays on top. Drag it anywhere; double-click it for the whole app. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MiniPlayer(window: Window?, onOpen: () -> Unit, onClose: () -> Unit) {
    val container = LocalAppContainer.current; val player = container.player
    val now by player.now.collectAsStateWithLifecycle()
    val library by container.library.state.collectAsStateWithLifecycle()
    val error by container.connect.problem.collectAsStateWithLifecycle()
    val song = now.songId?.let(rememberSongs()); val album = library.album(song?.albumId ?: "")
    val elsewhere = rememberElsewhere()
    val hover = remember { MutableInteractionSource() }; val over by hover.collectIsHoveredAsState()
    val buttons by animateFloatAsState(if (over) 1f else 0f)
    ArtworkTheme(rememberArtworkSeed(rememberCover(album, song))) {
        val colors = MaterialTheme.colorScheme; val shape = RoundedCornerShape(20.dp)
        Surface(Modifier.fillMaxSize().clip(shape).border(1.dp, colors.onSurface.copy(alpha = 0.12f), shape).hoverable(hover).moves(window, onOpen), shape, colors.surfaceContainer) {
            Box(Modifier.background(Brush.horizontalGradient(listOf(colors.primaryContainer.copy(alpha = 0.7f), Color.Transparent)))) {
                Row(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Cover(album, Modifier.size(72.dp).clip(RoundedCornerShape(14.dp)).clickable(onClickLabel = "Open MB Music", role = Role.Button, onClick = onOpen), RoundedCornerShape(14.dp), song)
                    Column(Modifier.weight(1f)) {
                        Text(song?.title ?: "Nothing playing", Modifier.padding(end = 52.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val problem = error
                        if (problem != null) Text(problem, style = MaterialTheme.typography.bodySmall, color = colors.error, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        else if (elsewhere != null) PlayingOn(elsewhere)
                        else song?.artist?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        if (song != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            IconButton({ player.previous() }, Modifier.size(36.dp)) { Icon(Icons.Rounded.SkipPrevious, "Previous", Modifier.size(24.dp)) }
                            FilledIconButton({ player.toggle() }, Modifier.size(width = 48.dp, height = 36.dp), shape = CircleShape) {
                                if (now.loading) LoadingIndicator(Modifier.size(24.dp), color = colors.onPrimary)
                                else Icon(if (now.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (now.playing) "Pause" else "Play", Modifier.size(22.dp))
                            }
                            IconButton({ player.next() }, Modifier.size(36.dp)) { Icon(Icons.Rounded.SkipNext, "Next", Modifier.size(24.dp)) }
                        }
                    }
                }
                // Only there with the mouse over it, but always there for a screen reader.
                Row(Modifier.align(Alignment.TopEnd).padding(6.dp).alpha(buttons)) {
                    Corner(Icons.Rounded.OpenInFull, "Open MB Music", onOpen)
                    Corner(Icons.Rounded.Close, "Close", onClose)
                }
                if (song != null) {
                    val length = now.durationMs.takeIf { it > 0 } ?: song.durationMs
                    if (length > 0) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(colors.onSurface.copy(alpha = 0.08f))) {
                        val at = rememberGlide(now, length)
                        Spacer(Modifier.fillMaxSize().drawBehind { drawRect(colors.primary, size = Size(size.width * at.value, size.height)) })
                    }
                }
            }
        }
    }
}

@Composable
private fun Corner(icon: ImageVector, label: String, onClick: () -> Unit) = Box(Modifier.size(28.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
    Icon(icon, label, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun Modifier.moves(window: Window?, onOpen: () -> Unit) = if (window == null) this else this
    .pointerInput(window) { detectTapGestures(onDoubleTap = { onOpen() }) }
    .pointerInput(window) {
        var grab = Point(); var start = Point()
        detectDragGestures(onDragStart = { grab = MouseInfo.getPointerInfo().location; start = window.location }) { change, _ ->
            change.consume()
            val m = MouseInfo.getPointerInfo().location
            window.setLocation(start.x + m.x - grab.x, start.y + m.y - grab.y)
        }
    }
