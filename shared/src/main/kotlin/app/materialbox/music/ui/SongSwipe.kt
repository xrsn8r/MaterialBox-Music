package app.materialbox.music.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import app.materialbox.music.data.Song
import app.materialbox.music.player.MusicPlayer
import app.materialbox.music.player.NowPlaying
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Pulling the current song aside for the next one, or the one before. The other song follows right behind it, and
 * once it's in the middle it stays exactly as it is, so nothing has to load or fade again.
 */
@Stable
internal class SongSwipe(private val scope: CoroutineScope, private val player: MusicPlayer, private val haptics: HapticFeedback, private val flick: Float, private val current: () -> Song) {
    /** A song on screen, [shift] places beside the middle. The [key] stays with it when it gets there. */
    class Place(val key: Any, val song: Song, val shift: Int)
    private class Pull(val from: Song, val next: Place?, val before: Place?) { fun side(x: Float) = if (x < 0) next else if (x > 0) before else null }

    /** From one song to the one beside it, in pixels. */
    var width by mutableFloatStateOf(1f)
    private var x by mutableFloatStateOf(0f)
    private var here by mutableStateOf(Any())
    private var pull by mutableStateOf<Pull?>(null)
    private val side by derivedStateOf { pull?.side(x) }
    private var settling: Job? = null
    /** Where it's going once it was let go. Null when it goes back. */
    private var goal: Place? = null

    val places: List<Place> get() = pull.let { p -> if (p == null) listOf(Place(here, current(), 0)) else listOfNotNull(Place(here, p.from, 0), side) }

    /** How far [place] is from the middle, in pixels. */
    fun offset(place: Place) = x + place.shift * width
    /** 1 in the middle, 0 once it's gone. */
    fun near(place: Place) = 1f - (abs(offset(place)) / width).coerceIn(0f, 1f)

    fun start(now: NowPlaying, song: (String) -> Song?) {
        settling?.cancel()
        goal?.let(::land)
        fun beside(by: Int) = now.beside(by)?.let { song(now.queue[it]) }?.let { Place(Any(), it, by) }
        pull = Pull(current(), beside(1), beside(-1))
    }

    fun drag(by: Float) {
        val p = pull ?: return
        val before = x
        // Without a song on that side it only gives a little.
        x = (x + if (p.side(x + by) == null) by * 0.25f else by).coerceIn(-width, width)
        if (p.side(x) != null && abs(x) >= width * ENOUGH && abs(before) < width * ENOUGH) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
    }

    /** Let go at this [speed], in pixels per second. */
    fun stop(speed: Float) {
        val p = pull ?: return
        val to = p.side(x)?.takeIf { if (abs(speed) > flick) speed * x > 0 else abs(x) >= width * ENOUGH }?.takeIf { player.now.value.songId == p.from.id }
        goal = to
        if (to != null) if (to.shift > 0) player.next() else { player.seekTo(0); player.previous() }
        settling = scope.launch {
            animate(x, if (to == null) 0f else -to.shift * width, speed, spring(stiffness = Spring.StiffnessMediumLow)) { v, _ -> x = v.coerceIn(-width, width) }
            // Another device may need a moment to answer.
            if (to != null) { withTimeoutOrNull(2_000) { snapshotFlow { current().id }.first { it == to.song.id } }; land(to) } else pull = null
        }
    }

    private fun land(at: Place) { here = at.key; pull = null; goal = null; x = 0f }

    private companion object { const val ENOUGH = 0.35f }
}

@Composable
internal fun rememberSongSwipe(song: Song): SongSwipe {
    val scope = rememberCoroutineScope(); val player = LocalAppContainer.current.player; val haptics = LocalHapticFeedback.current
    val flick = with(LocalDensity.current) { 600.dp.toPx() }
    val current by rememberUpdatedState(song)
    return remember(player) { SongSwipe(scope, player, haptics, flick) { current } }
}

/** Swiping here changes the song. */
@Composable
internal fun Modifier.changesSongs(swipe: SongSwipe, now: NowPlaying, enabled: Boolean = true): Modifier {
    val find = rememberSongs()
    return draggable(rememberDraggableState(swipe::drag), Orientation.Horizontal, enabled, onDragStarted = { swipe.start(now, find) }, onDragStopped = { swipe.stop(it) })
}
