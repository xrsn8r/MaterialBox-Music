package app.materialbox.music.data

import app.materialbox.common.attempt
import app.materialbox.music.player.Repeat
import app.materialbox.music.player.NowPlaying
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first

/**
 * Keeps the music going: when the queue is almost over, songs that go with it are added at the end.
 * What goes with it is decided by the songs you chose yourself, so it doesn't drift away from them.
 */
class Endless(
    private val now: StateFlow<NowPlaying>,
    private val on: Flow<Boolean>,
    private val library: () -> LibraryState,
    /** A song in the queue, from the library or an addon. */
    private val known: (String) -> Song?,
    /** Songs by an artist and by others like them. */
    private val related: suspend (artist: String) -> List<TopSong>,
    /** The same recording in an addon. Null when addons aren't to be used. */
    private val search: () -> (suspend (TopSong) -> Song?)?,
    /** Those that can play right now. */
    private val reachable: (List<Song>) -> List<Song>,
    private val add: (Song, queue: Int) -> Unit,
    private val pauseMs: Long = 30_000,
) {
    enum class State { IDLE, LOOKING, NOTHING }

    /** A station: the queue with this [number] goes on with songs that go with [song], even when queues otherwise end. */
    data class Radio(val song: String, val number: Int)
    val radio = MutableStateFlow<Radio?>(null)

    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state

    /** Songs that were looked for already, so none is searched for twice. */
    private val tried = HashSet<String>()

    suspend fun run() = combine(now, on, radio) { n, on, r ->
        val station = r?.takeIf { it.number == n.number }
        (n.number to station).takeIf { (on || station != null) && n.wanted && n.repeat == Repeat.OFF && n.songId != null }
    }.distinctUntilChanged().collectLatest { which ->
        _state.value = State.IDLE
        val (queue, station) = which ?: return@collectLatest
        var inVain = 0
        while (inVain < 5) {
            now.first { it.left < LOW }
            _state.value = State.LOOKING
            if (fill(queue, station) > 0) { inVain = 0; _state.value = State.IDLE } else { _state.value = State.NOTHING; inVain++; delay(pauseMs * inVain) }
        }
    }

    /** Adds each song as soon as it's found, since the last one may be ending. Returns how many. */
    private suspend fun fill(queue: Int, station: Radio?): Int {
        val n = now.value; val library = library()
        val chosen = station?.let { known(it.song) }?.let(::listOf) ?: n.queue.filter { it !in n.added }.ifEmpty { n.queue }.mapNotNull(known)
        fun by(song: Song) = library.artistOf(song)
        // An artist with many songs in the queue is likelier to be picked.
        val seeds = (listOfNotNull(chosen.firstOrNull { it.id == n.songId }) + chosen.shuffled()).mapNotNull(::by).distinctBy(CoverSearch::plain).take(SEEDS)
        val mixes = coroutineScope { seeds.map { async { attempt { related(it) }.getOrDefault(emptyList()).shuffled() } }.awaitAll() }
        val pool = (0 until (mixes.maxOfOrNull { it.size } ?: 0)).flatMap { i -> mixes.mapNotNull { it.getOrNull(i) } }

        val had = n.queue.mapNotNull(known).mapTo(HashSet()) { key(it.title, by(it)) }
        val artists = (seeds + pool.map { it.artist }).mapTo(HashSet()) { artistKey(it) }
        val near = library.songs.values.filter { s -> by(s)?.let { artistKey(it) in artists } == true && key(s.title, by(s)) !in had }
        val fitting = pool.mapNotNull { t -> Matching.judge(t.title, listOf(t.artist), t.durationMs, near, easy = true).sure }
        val mine = ArrayDeque(reachable((fitting + near.shuffled()).distinctBy { it.id }))
        val find = search()
        val online = ArrayDeque(if (find == null) emptyList() else pool.filter { key(it.title, it.artist).let { k -> k !in had && k !in tried } })

        val perArtist = HashMap<String, Int>()
        var got = 0; var asked = 0
        while (got < BATCH) {
            val song = when {
                mine.isNotEmpty() && (got % 2 == 0 || online.isEmpty() || asked >= MOST_SEARCHES) -> mine.removeFirst()
                find != null && online.isNotEmpty() && asked < MOST_SEARCHES -> {
                    val t = online.removeFirst()
                    if ((perArtist[artistKey(t.artist)] ?: 0) >= PER_ARTIST || !tried.add(key(t.title, t.artist))) continue
                    asked++
                    attempt { find(t) }.getOrNull() ?: continue
                }
                else -> break
            }
            val artist = by(song).orEmpty()
            // One artist alone is fine when that's all there is.
            if (pool.isNotEmpty() && (perArtist[artistKey(artist)] ?: 0) >= PER_ARTIST || !had.add(key(song.title, artist))) continue
            perArtist.merge(artistKey(artist), 1, Int::plus)
            add(song, queue)
            got++
        }
        return got
    }

    private fun artistKey(artist: String) = CoverSearch.plain(mainArtist(artist)).removePrefix("the")
    private fun key(title: String, artist: String?) = "${Matching.key(title)} ${artistKey(artist.orEmpty())}"

    private companion object {
        /** With fewer songs than this to come, it's time to look. */
        const val LOW = 3
        const val BATCH = 5
        const val SEEDS = 3
        const val PER_ARTIST = 2
        const val MOST_SEARCHES = 12
    }
}
