package app.materialbox.music.data

import app.materialbox.common.writeWhole
import app.materialbox.music.player.NowPlaying
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** A song that was listened to, and when. The song is kept with its names, as it may be gone from TorBox one day. */
@Serializable
data class Play(val at: Long, val song: Song)

/** Plays that are stored and synced together. Only the last page of each device still grows. */
@Serializable
data class HistoryPage(val id: String, val plays: List<Play>)

/**
 * What was listened to on all your devices. Every device writes pages of its own, so two of them never change
 * the same one. A page is a file, so years of music don't have to be written again for every song.
 */
class History(private val dir: File, private val scope: CoroutineScope, private val on: () -> Boolean, private val now: () -> Long = System::currentTimeMillis) {
    private val json = Json { ignoreUnknownKeys = true }
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val _pages = MutableStateFlow<List<HistoryPage>>(emptyList())
    val pages: StateFlow<List<HistoryPage>> = _pages
    /** A page couldn't be read. */
    var unreadable = false; private set
    @Volatile private var loaded = false
    /** The page this device is on. */
    private var mine: String? = null
    private val current get() = File(dir, "current")
    private fun file(page: String) = File(dir, "$page.json")

    suspend fun load() {
        val (kept, last) = withContext(disk) {
            // Most songs are heard more than once, so they're only held once.
            val same = HashMap<Song, Song>()
            val all = dir.listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull { f ->
                runCatching { json.decodeFromString(HistoryPage.serializer(), f.readText()) }.onFailure { e -> unreadable = true; if (e is IllegalArgumentException) f.delete() }.getOrNull()
                    ?.let { p -> p.copy(plays = p.plays.map { it.copy(song = same.getOrPut(it.song) { it.song }) }) }
            }
            all to runCatching { current.readText() }.getOrNull()
        }
        val early = _pages.value
        _pages.update { it + kept }
        if (mine == null) mine = last
        loaded = true
        early.forEach(::save)
    }

    private fun text(page: HistoryPage) = json.encodeToString(HistoryPage.serializer(), page).toByteArray()

    /** Nothing is written before the rest was read. */
    private fun save(page: HistoryPage) {
        if (loaded) scope.launch(disk) { runCatching { dir.mkdirs(); file(page.id).writeWhole(text(page)) } }
    }

    fun played(song: Song, lengthMs: Long = 0) = add(play(song, lengthMs))

    // Where it's stored may change, and links with it.
    private fun play(song: Song, lengthMs: Long) = Play(now(), song.copy(format = "", size = 0, durationMs = lengthMs.takeIf { it > 0 } ?: song.durationMs, streamUrl = null, standIn = null))

    private fun add(play: Play) {
        if (!on()) return
        val page = _pages.value.firstOrNull { it.id == mine && it.plays.size < PAGE && text(it).size < PAGE_BYTES }?.let { it.copy(plays = it.plays + play) } ?: HistoryPage(UUID.randomUUID().toString(), listOf(play))
        if (page.id != mine) { mine = page.id; scope.launch(disk) { runCatching { dir.mkdirs(); current.writeText(page.id) } } }
        _pages.update { all -> all.filter { it.id != page.id } + page }
        save(page)
    }

    /** Takes over the pages of other devices ([new]) and removes those that were cleared there ([gone]). */
    fun merge(new: List<HistoryPage>, gone: Set<String>) {
        // Pages only ever grow, so the longer one is the newer one.
        val here = _pages.value.associateBy { it.id }
        val taken = new.filter { it.plays.size >= (here[it.id]?.plays?.size ?: 0) }; val ids = taken.mapTo(HashSet()) { it.id }
        _pages.update { all -> all.filter { it.id !in ids && it.id !in gone } + taken }
        taken.forEach(::save); delete(gone)
    }

    fun clear() { val all = _pages.value.mapTo(HashSet()) { it.id }; _pages.value = emptyList(); delete(all) }

    private fun delete(pages: Set<String>) {
        if (pages.isEmpty()) return
        // A page that was cleared everywhere mustn't come back.
        if (mine in pages) mine = null
        scope.launch(disk) { pages.forEach { file(it).delete() } }
    }

    /**
     * Notices when a song counts as listened to: after half of it, or four minutes. Runs as long as the app does,
     * and only wakes up when there's something to count. [heard] is told about them too, even when no history is kept.
     */
    suspend fun listen(playing: Flow<NowPlaying>, song: (String) -> Song?, clock: () -> Long = { System.nanoTime() / 1_000_000 }, heard: (Play) -> Unit = {}) {
        var id: String? = null; var sum = 0L; var counted = false
        playing.map { Triple(it.songId, it.playing, it.durationMs) }.distinctUntilChanged().collectLatest { (now, on, length) ->
            if (now != id) { id = now; sum = 0; counted = false }
            if (now == null || !on) return@collectLatest
            var since = clock()
            fun listened() { val t = clock(); sum += t - since; since = t }
            try {
                while (true) {
                    val until = if (!counted) enough(length) else if (length > 0) maxOf(length, enough(length) + 1) else return@collectLatest
                    if (sum < until) { delay(until - sum); listened(); continue }
                    // A song on repeat counts again once it has played to its end.
                    if (counted) { sum -= length; counted = false } else { counted = true; song(now)?.let { play(it, length) }?.let { add(it); heard(it) } }
                }
            } finally { listened() }
        }
    }

    companion object {
        /** Small enough for the sync server, which takes 64 KB at a time, and that's after encrypting. */
        private const val PAGE = 50
        private const val PAGE_BYTES = 36_000
        private const val LONG_MS = 4 * 60_000L
        fun enough(lengthMs: Long) = if (lengthMs > 0) minOf(lengthMs / 2, LONG_MS) else LONG_MS
    }
}

/** What was played most in some time. */
class Listening(val plays: Int, val ms: Long, val songs: List<Top<Song>>, val artists: List<Top<String>>, val albums: List<Top<Album>>, val latest: List<Play>, /** All of them, not only the ones listed. */ val songCount: Int, val artistCount: Int) {
    /** [last] is the song of it that was heard last. */
    class Top<T>(val what: T, val plays: Int, val last: Song)

    companion object {
        const val MOST = 50
        private const val LATELY_MS = 180 * 86_400_000L

        /** Who was played most in the last half year, for my other apps. Neither songs nor times. */
        fun taste(pages: List<HistoryPage>, library: LibraryState, now: Long): List<String> = since(now - LATELY_MS, pages, library).artists.take(25).map { "Listens to: ${it.what}" }

        /** [plays] since [from]. What's in the [library] is shown as it's known there, with its album. */
        fun since(from: Long, pages: List<HistoryPage>, library: LibraryState, until: Long = Long.MAX_VALUE): Listening {
            val plays = pages.flatMap { it.plays }.filter { it.at in from..<until }.sortedByDescending { it.at }
            // Added to TorBox again, or played from an addon: it's the same song by its name.
            val names = library.songs.values.associateBy { nameKey(it.title, it.artist) }
            val known = HashMap<Song, Song>(); fun now(s: Song) = known.getOrPut(s) { library.songs[s.id] ?: names[nameKey(s.title, s.artist)] ?: s }
            fun <K : Any> by(key: (Song) -> K?): Collection<List<Play>> { val keys = HashMap<Song, K?>(); return plays.groupBy { p -> keys.getOrPut(p.song) { key(now(p.song)) } }.filterKeys { it != null }.values }
            // The one heard last goes first when two were played as often.
            fun <T> Collection<List<Play>>.top(what: (Song) -> T?): List<Top<T>> = sortedByDescending { it.size }.take(MOST).mapNotNull { all -> val last = now(all.first().song); what(last)?.let { Top(it, all.size, last) } }
            val byAlbum = library.albums.associateBy { nameKey(it.title, it.artist) }
            // Finding out whose song it is takes a while, and many songs have the same answer.
            val singers = HashMap<Pair<String?, String>, String?>(); fun whose(s: Song) = singers.getOrPut(s.artist to s.albumId) { library.artistOf(s) }
            fun album(s: Song): Album? = library.album(s.albumId) ?: byAlbum[nameKey(s.album, s.artist)]
            val songs = by { nameKey(it.title, it.artist) }
            val artists = by { s -> whose(s)?.let(CoverSearch::plain)?.ifEmpty { null } }
            return Listening(
                plays.size, plays.sumOf { it.song.durationMs }, songs.top { it }, artists.top(::whose),
                by { s -> s.album.takeIf { it.isNotBlank() && s.albumId != MusicParser.LOOSE }?.let { nameKey(it, album(s)?.artist ?: s.artist) } }.top { s -> album(s) ?: Album(s.albumId, s.album, s.artist, null, listOf(s), coverUrl = s.coverUrl) },
                plays.take(MOST).map { it.copy(song = now(it.song)) }, songs.size, artists.size,
            )
        }
    }
}
