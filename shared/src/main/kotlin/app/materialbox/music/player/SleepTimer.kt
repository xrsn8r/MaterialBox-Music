package app.materialbox.music.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/** Pauses the music on this device by itself. All calls are on the main thread. */
class SleepTimer(private val player: OwnPlayer, private val scope: CoroutineScope, private val clock: () -> Long = System::currentTimeMillis) {
    private val _at = MutableStateFlow<Long?>(null)
    /** When the music stops: a time, or [END_OF_SONG]. Null when it's off. */
    val at: StateFlow<Long?> = _at
    private var job: Job? = null

    fun set(to: Long?) {
        if (to == _at.value) return
        _at.value = to
        val before = job
        job = scope.launch {
            before?.cancelAndJoin()
            when (to) { null -> return@launch; END_OF_SONG -> endOfSong(); else -> until(to) }
            _at.value = null
        }
    }

    private suspend fun until(time: Long) {
        // Asked for again after waking up: a clock that was set in the meantime changes how long it takes.
        while (true) { val left = time - clock() - FADE_MS; if (left <= 0) break; delay(left) }
        try {
            while (player.now.value.wanted) { val left = time - clock(); if (left <= 0) break; player.fade(left.toFloat() / FADE_MS); delay(STEP_MS) }
            stop()
        } finally { player.fade(1f) }
    }

    /** Waits for the last moment of the song. One you choose yourself in the meantime is played to its end instead. */
    private suspend fun endOfSong() {
        val over = MutableStateFlow(false)
        var due = Long.MAX_VALUE; var song = player.now.value.songId
        val watching = scope.launch {
            player.now.map { listOf(it.songId, it.index, it.jumps, it.playing, it.durationMs) }.distinctUntilChanged().collectLatest {
                val n = player.now.value
                if (n.songId != song) { if (abs(clock() - due) < LATE_MS) { over.value = true; return@collectLatest }; song = n.songId; due = Long.MAX_VALUE }
                if (!n.playing || n.durationMs <= 0) return@collectLatest
                while (true) {
                    val left = n.durationMs - player.positionMs - EARLY_MS
                    due = clock() + left
                    if (left <= 0) break
                    delay(left)
                }
                over.value = true
            }
        }
        try { over.first { it }; stop() } finally { watching.cancel() }
    }

    private suspend fun stop() {
        player.pause()
        // Not loud again before it's really quiet.
        withTimeoutOrNull(2_000) { player.now.first { !it.playing && !it.loading } }
    }

    companion object {
        const val END_OF_SONG = 0L
        private const val FADE_MS = 20_000L
        private const val STEP_MS = 100L
        /** Pausing takes a moment, and the next song mustn't be heard. */
        private const val EARLY_MS = 350L
        private const val LATE_MS = 1_500L
    }
}
