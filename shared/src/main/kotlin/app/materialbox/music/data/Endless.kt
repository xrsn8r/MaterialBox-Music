package app.materialbox.music.data

import app.materialbox.common.attempt
import app.materialbox.music.player.NowPlaying
import app.materialbox.music.player.Repeat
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
import kotlinx.coroutines.launch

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
    /** What a model would play next. Null when it isn't to be asked. */
    private val ideas: suspend (Taste) -> List<TopSong>? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    enum class State { IDLE, LOOKING, NOTHING }

    /** A station: the queue with this [number] goes on with songs that go with [song], even when queues otherwise end. */
    data class Radio(val song: String, val number: Int)
    val radio = MutableStateFlow<Radio?>(null)

    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state

    /** Songs that were looked for already, so none is searched for twice. */
    private val tried = HashSet<String>()

    /** Songs that were left within seconds, the last one first. They say what doesn't fit right now. */
    private val skipped = ArrayDeque<Song>()

    suspend fun run(): Unit = coroutineScope { launch { watch() }; fillUp() }

    private suspend fun watch() {
        var song: String? = null; var number = 0; var since = 0L; var place = 0; var played = false
        now.collect { n ->
            val at = n.order?.indexOf(n.index) ?: n.index
            if (n.songId == song && n.number == number) { if (n.playing && !played) { played = true; since = clock() }; return@collect }
            if (played && n.number == number && at > place && clock() - since < SKIPPED_MS) song?.let(known)?.let { s -> skipped.removeAll { it.id == s.id }; skipped.addFirst(s); while (skipped.size > MOST_SKIPPED) skipped.removeLast() }
            song = n.songId; number = n.number; place = at; played = n.playing; since = clock()
        }
    }

    private suspend fun fillUp() = combine(now, on, radio) { n, on, r ->
        val station = r?.takeIf { it.number == n.number }
        (n.number to station).takeIf { (on || station != null) && n.wanted && n.repeat == Repeat.OFF && n.songId != null }
    }.distinctUntilChanged().collectLatest { which ->
        _state.value = State.IDLE
        val (queue, station) = which ?: return@collectLatest
        var inVain = 0
        while (inVain < 5) {
            now.first { it.left < LOW }
            _state.value = State.LOOKING
            if (think(queue, station) > 0 || fill(queue, station) > 0) { inVain = 0; _state.value = State.IDLE } else { _state.value = State.NOTHING; inVain++; delay(pauseMs * inVain) }
        }
    }

    /** What the model thought of but wasn't needed yet, and the queue it's for. */
    private val waiting = ArrayDeque<TopSong>()
    private var waitingFor: Pair<Int, Radio?>? = null

    private fun chosen(n: NowPlaying, station: Radio?) = (station?.let { known(it.song) }?.let(::listOf) ?: n.queue.filter { it !in n.added }.ifEmpty { n.queue }.mapNotNull(known))
        .let { all -> all.filter { it.id == n.songId } + all.filter { it.id != n.songId } }

    /** Adds what the model chose, in its order. Returns how many, which is none when it isn't asked or can't be reached. */
    private suspend fun think(queue: Int, station: Radio?): Int {
        if (waitingFor != queue to station) { waiting.clear(); waitingFor = queue to station }
        val n = now.value; val library = library()
        val inQueue = n.queue.mapNotNull(known)
        val had = inQueue.mapTo(HashSet()) { key(it.title, library.artistOf(it)) }
        val mine = library.songs.values.groupBy { artistKey(library.artistOf(it).orEmpty()) }
        val find = search()
        var got = 0; var askedModel = false
        while (got < BATCH) {
            if (waiting.isEmpty()) {
                if (askedModel) break
                askedModel = true
                waiting += attempt { ideas(Taste(chosen(n, station), inQueue.takeLast(5), inQueue, skipped.toList())) }.getOrNull() ?: return got
                if (waiting.isEmpty()) break
            }
            val t = waiting.removeFirst(); val key = key(t.title, t.artist)
            if (key in had) continue
            val song = Matching.judge(t.title, listOf(t.artist), 0, reachable(mine[artistKey(t.artist)].orEmpty()), easy = true).sure
                ?: (if (find != null && tried.add(key)) attempt { find(t) }.getOrNull() else null) ?: continue
            if (!had.add(key(song.title, library.artistOf(song)))) continue
            had += key; add(song, queue); got++
        }
        return got
    }

    /** Adds each song as soon as it's found, since the last one may be ending. Returns how many. */
    private suspend fun fill(queue: Int, station: Radio?): Int {
        val n = now.value; val library = library()
        val chosen = chosen(n, station)
        fun by(song: Song) = library.artistOf(song)
        // An artist with many songs in the queue is likelier to be picked.
        val seeds = (listOfNotNull(chosen.firstOrNull { it.id == n.songId }) + chosen.shuffled()).mapNotNull(::by).distinctBy(CoverSearch::plain).take(SEEDS)
        // Skipped twice, unless you chose them yourself.
        val unwanted = skipped.groupingBy { artistKey(by(it).orEmpty()) }.eachCount().filterValues { it > 1 }.keys - seeds.map(::artistKey).toSet()
        val mixes = coroutineScope { seeds.map { async { attempt { related(it) }.getOrDefault(emptyList()).filter { artistKey(it.artist) !in unwanted }.shuffled() } }.awaitAll() }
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
        const val SKIPPED_MS = 30_000L
        const val MOST_SKIPPED = 20
    }
}
