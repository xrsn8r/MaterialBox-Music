package app.materialbox.music.data

import app.materialbox.common.attempt
import app.materialbox.common.writeWhole
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** An album that's here more than once. The most complete and best sounding one comes first. */
data class Copies(val albums: List<Album>) {
    val key get() = "copies ${albums.map { it.id }.sorted()}"
}

/** An album some songs of are [missing], out of [total]. */
data class Gap(val album: Album, val missing: List<String>, val total: Int) {
    val key get() = "gap ${album.id}"
}

/** Finds what could be tidied up in the library. It only looks; removing something is up to you. */
class CleanUp(private val file: File, private val covers: CoverSearch, private val now: () -> Long = System::currentTimeMillis, private val pauseMs: Long = 250) {
    /** What a look-up said about an album with exactly these songs. */
    @Serializable private data class Checked(val songs: Int, val at: Long, val missing: List<String> = emptyList(), val total: Int = 0)
    @Serializable private data class Kept(val checked: Map<String, Checked> = emptyMap(), val hidden: Set<String> = emptySet())

    /** [left] albums are still to be checked. */
    data class State(val gaps: List<Gap> = emptyList(), val hidden: Set<String> = emptySet(), val left: Int = 0, val problem: Boolean = false)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val json = Json { ignoreUnknownKeys = true }
    private var kept: Kept? = null
    private val oneAtATime = Mutex()

    private suspend fun kept() = kept ?: withContext(Dispatchers.IO) { runCatching { json.decodeFromString<Kept>(file.readText()) }.getOrDefault(Kept()) }.also { kept = it }
    private suspend fun keep(what: Kept) { kept = what; withContext(Dispatchers.IO) { runCatching { file.writeWhole(json.encodeToString(what).toByteArray()) } } }

    suspend fun hide(key: String) { keep(kept().let { it.copy(hidden = it.hidden + key) }); _state.value = _state.value.copy(hidden = kept().hidden) }
    suspend fun clear() = oneAtATime.withLock { kept = Kept(); _state.value = State(); withContext(Dispatchers.IO) { file.delete() }; Unit }

    /** Compares your albums with Deezer's lists of songs. What was checked lately isn't asked about again. */
    suspend fun look(albums: List<Album>) = oneAtATime.withLock {
        val known = kept().checked.toMutableMap()
        val mine = albums.filter { it.id != MusicParser.LOOSE && !it.fromAddon && it.artist != null && !it.artist.startsWith("Various", ignoreCase = true) }.associateBy(::name)
        known.keys.retainAll(mine.keys)
        val due = mine.filter { (n, a) -> known[n].let { it == null || it.songs != songsOf(a) || now() - it.at !in 0 until GOOD_FOR_MS } }
        var left = due.size
        fun show(problem: Boolean = false) { _state.value = State(mine.mapNotNull { (n, a) -> known[n]?.takeIf { it.songs == songsOf(a) && it.missing.isNotEmpty() }?.let { Gap(a, it.missing, it.total) } }, kept!!.hidden, left, problem) }
        show()
        var failures = 0
        try {
            for ((n, a) in due) {
                attempt { compare(a) }.onSuccess { failures = 0; known[n] = it }.onFailure { failures++ }
                left--
                if (failures == 3) break
                show(); delay(pauseMs)
            }
        } finally {
            left = 0; show(problem = failures > 0)
            if (due.isNotEmpty()) keep(kept().copy(checked = known.toMap()))
        }
    }

    private fun name(a: Album) = "${a.id}\n${nameKey(a.title, a.artist)}"
    private fun songsOf(a: Album) = a.songs.map { nameKey(it.title, null) }.sorted().hashCode()

    private suspend fun compare(a: Album): Checked {
        val whole = Checked(songsOf(a), now())
        // With a few songs it may as well be the single, which is complete with those.
        val editions = covers.editions(a.artist!!, a.title).filter { it.songs > 3 || a.songs.size <= 3 }
        // Bonus songs aren't missing, so the shortest edition counts.
        val short = editions.minByOrNull { it.songs } ?: return whole
        if (a.songs.size >= short.songs) return whole
        val all = covers.songsOf(short.id)
        val missing = all.filter { t -> a.songs.none { sameTitle(it.title, t) } }
        // Most of yours have to be on it, or it's another album or in another spelling.
        val matched = a.songs.count { s -> all.any { sameTitle(it, s.title) } }
        return if (matched * 2 < a.songs.size || matched == 0) whole else whole.copy(missing = missing, total = all.size)
    }

    companion object {
        private const val GOOD_FOR_MS = 30L * 24 * 60 * 60_000
        private val LOSSLESS = setOf("FLAC", "WAV", "ALAC", "AIFF")

        /** Albums that are here twice: the same name, about as many songs, and mostly the same ones. A single isn't a copy of its album. */
        fun copies(albums: List<Album>): List<Copies> = albums.filter { it.id != MusicParser.LOOSE && !it.fromAddon && it.artist != null }
            .groupBy { nameKey(it.title, it.artist) }.values.filter { it.size > 1 }.mapNotNull { same ->
                val best = same.sortedWith(compareByDescending<Album> { it.songs.size }.thenByDescending { a -> a.songs.all { it.format in LOSSLESS } }.thenByDescending { a -> a.songs.sumOf { it.size } }.thenBy { it.addedAt }).toMutableList()
                val first = best.removeAt(0)
                val too = best.filter { b -> b.songs.size * 2 >= first.songs.size && b.songs.count { s -> first.songs.any { sameTitle(it.title, s.title) } } * 2 >= b.songs.size }
                if (too.isEmpty()) null else Copies(listOf(first) + too)
            }

        private val VIDEO = setOf("mkv", "mp4", "avi", "mov", "m4v", "webm", "ts", "wmv", "m2ts", "vob")
        fun downloadsOf(album: Album): List<Pair<String, Long>> = album.songs.mapNotNull { s -> FileRef.parse(s.id)?.let { it.type to it.download } }.distinct()

        /** Why an album's downloads can't be removed without losing something else, or null when they can. [inTorBox] is what's in them right now. */
        fun inTheWay(album: Album, albums: List<Album>, inTorBox: List<Download>): String? {
            val its = downloadsOf(album).toSet()
            val others = albums.filter { it.id != album.id }.filter { o -> o.songs.any { s -> FileRef.parse(s.id)?.let { it.type to it.download } in its } }
            return when {
                others.isNotEmpty() -> "It's one download together with “${others[0].title}”${if (others.size > 1) " and ${others.size - 1} more" else ""}, so removing it would remove that too."
                inTorBox.any { d -> (d.type to d.id) in its && d.files.any { it.path.substringAfterLast('.', "").lowercase() in VIDEO } } -> "Its download has videos in it too, so it's left alone."
                else -> null
            }
        }
    }
}
