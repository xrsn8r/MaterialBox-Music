package app.materialbox.music.data

import app.materialbox.common.attempt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Deletes music from the TorBox account, only what was chosen, one download after the other. */
class StartFresh(private val scope: CoroutineScope, private val torbox: TorBox, private val gone: suspend (Set<Pair<String, Long>>) -> Unit, private val pauseMs: Long = 300) {
    /** [left] is null unless it's at work. */
    data class State(val left: Int? = null, val deleted: Int = 0, val kept: Int = 0, val problem: String? = null)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var job: Job? = null

    fun delete(what: List<Download>) {
        if (_state.value.left != null || what.isEmpty()) return
        _state.value = State(left = what.size)
        job = scope.launch {
            val done = HashSet<Pair<String, Long>>()
            try {
                for (d in what) {
                    val error = attempt { remove(d) }.exceptionOrNull()?.let { it as? TorBoxException ?: TorBoxException("TorBox isn't answering properly.", 0) }
                    when {
                        error == null -> { done += d.type to d.id; _state.update { it.copy(deleted = it.deleted + 1) } }
                        // Without a connection or a sign-in the rest would fail as well.
                        error.status == 0 || error.status == 401 || error.status == 403 && error.error in SIGNED_OUT || error.status == 429 -> { _state.update { it.copy(problem = error.message) }; return@launch }
                        else -> _state.update { it.copy(kept = it.kept + 1, problem = error.message) }
                    }
                    _state.update { it.copy(left = it.left!! - 1) }
                    if (done.size == 20) { gone(done.toSet()); done.clear() }
                    delay(pauseMs)
                }
            } finally {
                withContext(NonCancellable) { if (done.isNotEmpty()) attempt { gone(done) } }
                _state.update { it.copy(left = null) }
            }
        }
    }

    private suspend fun remove(d: Download) = try { torbox.delete(d.type, d.id) } catch (e: TorBoxException) {
        when {
            e.error in GONE || e.status == 404 -> Unit
            // In case TorBox holds on to what's in the Airlock.
            d.airlocked && e.status in 400..499 && e.status != 401 && e.status != 429 -> { torbox.airlock(d, out = true); torbox.delete(d.type, d.id) }
            else -> throw e
        }
    }

    /** After the one it's at. */
    fun stop() { job?.cancel() }
    /** For the next time the page is opened. */
    fun seen() { if (_state.value.left == null) _state.value = State() }

    /** What's music, and what is made of sound but looks like something else. Films and series are in neither. */
    data class Sorted(val music: List<Download>, val unsure: List<Download>)

    companion object {
        private val GONE = setOf("NOT_OWNER", "ITEM_NOT_FOUND")
        private val SIGNED_OUT = setOf("BAD_TOKEN", "NO_AUTH", "AUTH_ERROR")
        private val BOOK = Regex("""audio\s?book|unabridged|abridged|narrat(ed|or)|\bread by\b|\bm4b\b|audible|podcast|lectures?\b""", RegexOption.IGNORE_CASE)
        private val CHAPTER = Regex("""\bch(apter|ap)?\W{0,2}\d""", RegexOption.IGNORE_CASE)
        private val LOSSLESS = setOf("flac", "wav")
        private const val LONG = 30L * 1024 * 1024

        /** Pure. */
        fun sort(all: List<Download>): Sorted = all.filter(Airlock::isMusic).sortedBy { it.name.lowercase() }.partition { !looksSpoken(it) }.let { (a, b) -> Sorted(a, b) }

        /** An audiobook, most likely: it says so, its files are chapters, or they're much longer than songs. */
        fun looksSpoken(d: Download): Boolean {
            fun ext(f: RemoteFile) = f.path.substringAfterLast('.', "").lowercase()
            val songs = d.files.filter { ext(it) in MusicParser.AUDIO }; val name = "${d.name} ${d.files.joinToString(" ") { it.path }}".replace('_', ' ').replace('.', ' ')
            if (BOOK.containsMatchIn(name) || d.files.any { ext(it) == "m4b" }) return true
            if (songs.count { CHAPTER.containsMatchIn(it.path.substringAfterLast('/').replace('_', ' ')) } * 2 > songs.size) return true
            val small = songs.filter { ext(it) !in LOSSLESS }
            return small.isNotEmpty() && small.sumOf { it.size } / small.size > LONG
        }
    }
}
