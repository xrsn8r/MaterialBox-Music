package app.materialbox.music.data

import app.materialbox.common.attempt
import app.materialbox.common.writeWhole
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** An artist to look out for. [owned] are the albums you have by them, to tell artists with the same name apart. */
data class Followed(val name: String, val owned: List<String> = emptyList())

/** What the artists you play put out lately. Each of them is asked about once a day, a few at a time. */
class NewReleases(
    private val file: File, private val artists: Artists,
    private val now: () -> Long = System::currentTimeMillis, private val today: () -> LocalDate = LocalDate::now, private val pauseMs: Long = 400,
) {
    @Serializable
    private data class Looked(/** In Deezer's catalogue. Null when there's nobody by that name. */ val artist: Artists.Known?, val at: Long, val lately: List<Release>)
    private val json = Json { ignoreUnknownKeys = true }
    private var looked = emptyMap<String, Looked>()
    private val _found = MutableStateFlow<List<Release>>(emptyList())
    /** The newest first. */
    val found: StateFlow<List<Release>> = _found
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    private val oneAtATime = Mutex()

    suspend fun load() = withContext(Dispatchers.IO) {
        if (file.exists()) runCatching { json.decodeFromString<Map<String, Looked>>(file.readText()) }.onSuccess { looked = it; show() }
    }

    suspend fun clear() = oneAtATime.withLock { looked = emptyMap(); show(); withContext(Dispatchers.IO) { file.delete() }; Unit }

    /** Artists that aren't among [who] any more are forgotten. */
    suspend fun refresh(who: List<Followed>, goodForMs: Long = GOOD_FOR_MS) = oneAtATime.withLock {
        val all = who.associateBy { CoverSearch.plain(it.name) }.filterKeys { it.isNotEmpty() }
        val due = all.filter { (key, _) -> looked[key].let { it == null || now() - it.at !in 0 until goodForMs } }
        // It may be another day by now.
        if (due.isEmpty() && looked.keys == all.keys) return@withLock show()
        looked = looked.filterKeys { it in all }
        _busy.value = due.isNotEmpty()
        try {
            var failures = 0
            for ((key, a) in due) {
                attempt { artists.releasesOf(a.name, a.owned, looked[key]?.artist) }
                    .onSuccess { (artist, all) -> failures = 0; looked = looked + (key to Looked(artist, now(), all.filter { it.day?.let(::recent) == true })); show() }
                    // It's tried again next time.
                    .onFailure { failures++ }
                if (failures == 3) break
                delay(pauseMs)
            }
        } finally {
            _busy.value = false; show()
            withContext(Dispatchers.IO) { runCatching { file.writeWhole(json.encodeToString(looked).toByteArray()) } }
        }
    }

    /** What's announced but not out yet is kept, and shows up on its day. */
    private fun recent(day: LocalDate) = day > today().minusDays(DAYS)

    private fun show() {
        _found.value = looked.values.flatMap { it.lately }.filter { r -> r.day?.let { recent(it) && it <= today() } == true }
            // Something two of them made together is listed for both.
            .distinctBy { it.coverUrl ?: nameKey(it.title, it.artist) }.sortedByDescending { it.date }
    }

    companion object {
        const val DAYS = 90L
        /** More would keep asking for a long time. */
        const val MOST = 60
        private const val GOOD_FOR_MS = 20 * 60 * 60_000L
    }
}
