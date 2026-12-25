package app.materialbox.music.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Swiping a song right adds it to the queue, and left plays it next. It then slides back into its place. */
@Composable
internal fun SwipeToQueue(enabled: Boolean, onQueue: () -> Unit, onNext: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (!enabled) { Box(modifier) { content() }; return }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val enough = with(LocalDensity.current) { 88.dp.toPx() }
    val away = remember { Animatable(0f) }
    var done by remember { mutableStateOf(false) }
    val far by remember(enough) { derivedStateOf { abs(away.value) >= enough } }
    val side by remember { derivedStateOf { away.value.compareTo(0f) } }
    val lit = far || done
    val fill = if (lit) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val ink = if (lit) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier.fillMaxWidth().clipToBounds()
            // Only the part the song has left is coloured, as rows have no background of their own.
            .drawBehind { away.value.let { x -> if (x > 0) drawRect(fill, size = Size(x, size.height)) else if (x < 0) drawRect(fill, Offset(size.width + x, 0f), Size(-x, size.height)) } }
            .draggable(
                rememberDraggableState { by ->
                    val before = abs(away.value) >= enough
                    // It gets heavier once it has gone far enough.
                    val to = away.value + if (before && by * away.value > 0) by * 0.25f else by
                    if (abs(to) >= enough && !before) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                    scope.launch { away.snapTo(to) }
                },
                Orientation.Horizontal, onDragStarted = { done = false },
                onDragStopped = {
                    if (abs(away.value) >= enough) { done = true; if (away.value > 0) onQueue() else onNext() }
                    scope.launch { away.animateTo(0f, spring(stiffness = if (done) Spring.StiffnessLow else Spring.StiffnessMediumLow)); done = false }
                },
            ),
    ) {
        if (side != 0) Row(
            Modifier.align(if (side > 0) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(if (done) Icons.Rounded.Check else if (side > 0) Icons.AutoMirrored.Rounded.PlaylistAdd else Icons.AutoMirrored.Rounded.PlaylistPlay, if (side > 0) "Add to queue" else "Play next", tint = ink)
        }
        Box(Modifier.offset { IntOffset(away.value.roundToInt(), 0) }) { content() }
    }
}
