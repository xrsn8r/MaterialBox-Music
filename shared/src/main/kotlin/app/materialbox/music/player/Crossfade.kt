package app.materialbox.music.player

import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.Prefs
import app.materialbox.music.data.Song
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf

/** Which songs blend into each other, and for how long. How it's done is up to each player. */
class Crossfade(private val prefs: StateFlow<Prefs?>, private val timer: () -> StateFlow<Long?>, private val song: (String) -> Song?, private val automix: Automix? = null, private val album: (String) -> List<Song>) {
    val on get() = seconds > 0
    private val seconds get() = (prefs.value?.crossfade ?: 0).let { if (it == 0 && automix?.on == true) USUAL else it }
    private val stopsAfterThis get() = timer().value == SleepTimer.END_OF_SONG

    /** Says something whenever the answer of [between] might be another one. */
    val changes: Flow<Any> get() = combine(prefs, timer(), automix?.news ?: flowOf(0)) { p, t, n -> listOf(p?.crossfade, p?.beatMix, t == SleepTimer.END_OF_SONG, n) }.distinctUntilChanged()

    /** How long the end of [id] and the beginning of [next] play together, in milliseconds. 0 when they don't. */
    fun between(id: String?, lengthMs: Long, next: String?): Long {
        if (!on || id == null || next == null || id == next || lengthMs <= 0 || stopsAfterThis) return 0
        val a = song(id); val b = song(next)
        if (a != null && b != null && goesOn(a, b)) return 0
        // Most of a short song should still be heard by itself.
        val shorter = minOf(lengthMs, b?.durationMs?.takeIf { it > 0 } ?: Long.MAX_VALUE)
        return minOf(seconds * 1000L, shorter / 3).takeIf { it >= SHORTEST } ?: 0
    }

    /** How they're mixed, when that's known by now. Only for two that blend at all. */
    fun mix(id: String?, lengthMs: Long, next: String?): Mix? {
        val ms = between(id, lengthMs, next)
        return if (ms == 0L || automix == null) null else automix.between(id!!, lengthMs, next!!, song(next)?.durationMs?.takeIf { it > 0 }, ms)
    }

    /** Whether [b] comes right after [a] on their album. Those often run into each other on purpose. */
    private fun goesOn(a: Song, b: Song): Boolean {
        if (a.albumId != b.albumId || a.albumId == MusicParser.LOOSE) return false
        val songs = album(a.albumId); val at = songs.indexOfFirst { it.id == a.id }
        if (at >= 0) return songs.getOrNull(at + 1)?.id == b.id
        val from = a.track ?: return false; val to = b.track ?: return false
        return if ((a.disc ?: 1) == (b.disc ?: 1)) to == from + 1 else (b.disc ?: 1) == (a.disc ?: 1) + 1 && to == 1
    }

    companion object {
        /** In seconds. */
        const val MOST = 12
        /** With Automix, when nothing else was chosen. */
        const val USUAL = 6
        const val SHORTEST = 500L
    }
}
