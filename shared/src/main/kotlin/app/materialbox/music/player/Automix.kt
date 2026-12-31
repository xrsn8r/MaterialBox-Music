package app.materialbox.music.player

import app.materialbox.common.attempt
import app.materialbox.music.data.Prefs
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A piece of a song, as [Rhythm] wants it: from [fromMs] for at most [seconds], or up to its end. */
class Piece(val song: String, val fromMs: Long, val seconds: Int)

/**
 * Listens ahead to the end of the song that plays and to the beginning of the next, and says how to mix them. All of it
 * happens on this device. Until it knows, or when it can't tell, songs blend as they do without it.
 */
class Automix(private val prefs: StateFlow<Prefs?>, private val scope: CoroutineScope, private val waitMs: Long = 6_000, private val hear: suspend (Piece) -> FloatArray?) {
    val on get() = prefs.value?.beatMix == true
    /** Counts what it found out, so whoever asked can ask again. */
    val news = MutableStateFlow(0)

    private class Known(val rhythm: Rhythm?, val fromMs: Long)
    private val ends = ConcurrentHashMap<String, Known>(); private val starts = ConcurrentHashMap<String, Known>()
    private var work: Job? = null
    private var pair: Pair<String, String>? = null

    /** How [song] turns into [next], or null as long as that isn't known. [usualMs] is how long they'd blend otherwise. */
    fun between(song: String, lengthMs: Long, next: String, nextMs: Long?, usualMs: Long): Mix? {
        // There's not enough of a short song for a long mix.
        val shorter = minOf(lengthMs, nextMs ?: Long.MAX_VALUE)
        if (!on || shorter < SHORT_MS) return null
        val end = ends[song]; val start = starts[next]
        if (end != null && start != null) return if (end.rhythm == null || start.rhythm == null) null else Mix.of(end.rhythm, start.rhythm, usualMs, minOf(Mix.MOST_MS, shorter / 4)).let { it.copy(atMs = end.fromMs + (end.rhythm.lengthMs - it.holdMs).toLong()) }
        if (pair != song to next || work?.isActive != true) {
            pair = song to next; work?.cancel()
            work = scope.launch {
                // Not for every song that's only passed by.
                delay(waitMs)
                if (!ends.containsKey(song)) ends[song] = listen(Piece(song, maxOf(0, lengthMs - END_S * 1000L), END_S + 5))
                if (!starts.containsKey(next)) starts[next] = listen(Piece(next, 0, START_S))
                for (m in listOf(ends, starts)) if (m.size > 200) m.keys.filter { it != song && it != next }.take(100).forEach(m::remove)
                news.value++
            }
        }
        return null
    }

    private suspend fun listen(piece: Piece) = Known(attempt { withTimeoutOrNull(45_000) { hear(piece)?.let { withContext(Dispatchers.Default) { Rhythm.listen(it) } } } }.getOrNull()?.takeIf { it.endsMs > it.startsMs }, piece.fromMs)

    companion object { const val END_S = 40; const val START_S = 25; const val SHORT_MS = 60_000L }
}
