package app.materialbox.music.data

import app.materialbox.common.attempt
import app.materialbox.common.writeWhole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class DiscoverRow(val title: String, val albums: List<AddonAlbum>)

/** What Home suggests, and which addons it came from. */
@Serializable
data class Discovered(val at: Long = 0, val from: Set<String> = emptySet(), val rows: List<DiscoverRow> = emptyList(), val songs: List<Song> = emptyList()) {
    val isEmpty get() = rows.isEmpty() && songs.isEmpty()

    /** Without what you already have, and without addons that were turned off or removed since. */
    fun toShow(owned: Owned, on: Collection<Addon>): Discovered {
        val keys = on.map { it.key }.toSet()
        return copy(
            rows = rows.mapNotNull { r -> r.copy(albums = r.albums.filter { it.addon in keys && it !in owned }).takeIf { it.albums.isNotEmpty() } },
            songs = songs.filter { s -> keys.any { s.id.startsWith("${Addons.PREFIX}$it:") } && s !in owned },
        )
    }
}

/** The music in your library by name, to leave it out of what the addons offer. One song of an album isn't the album. */
class Owned(albums: List<Album>) {
    private val titles = albums.filterNot { it.looksPartial }.mapTo(HashSet()) { nameKey(it.title, it.artist) }
    private val songs = albums.flatMapTo(HashSet()) { a -> a.songs.map { nameKey(it.title, it.artist) } }
    operator fun contains(a: AddonAlbum) = a.kind == "album" && nameKey(a.title, a.artist) in titles
    operator fun contains(r: Release) = nameKey(r.title, r.artist).let { it in titles || !r.full && it in songs }
    operator fun contains(s: Song) = nameKey(s.title, s.artist) in songs
}

/** The answers of several addons as one: they take turns, and the same album or song is only listed once, from the first addon that has it. */
fun List<AddonPage>.merged(owned: Owned? = null): AddonPage = AddonPage(
    takingTurns({ it.songs }) { nameKey(it.title, it.artist) }.filter { owned == null || it !in owned },
    takingTurns({ it.albums }) { if (it.kind == "album") nameKey(it.title, it.artist) else "${it.addon}:${it.id}" }.filter { owned == null || it !in owned },
)

private fun <T> List<AddonPage>.takingTurns(of: (AddonPage) -> List<T>, key: (T) -> String): List<T> {
    val lists = map(of)
    val best = HashMap<String, T>()
    lists.forEach { l -> l.forEach { best.putIfAbsent(key(it), it) } }
    return (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }.map(key).distinct().map(best::getValue)
}

/** Finds albums you don't have yet in the addons that are on, starting from the artists you play. */
class Discovery(private val file: File, private val addons: Addons, private val similar: suspend (String) -> List<String>, private val now: () -> Long = System::currentTimeMillis) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _found = MutableStateFlow(Discovered())
    val found: StateFlow<Discovered> = _found
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    private val oneAtATime = Mutex()

    suspend fun load() = withContext(Dispatchers.IO) {
        if (file.exists()) runCatching { json.decodeFromString(Discovered.serializer(), file.readText()) }.onSuccess { _found.value = it }
    }

    suspend fun clear() = oneAtATime.withLock { _found.value = Discovered(); withContext(Dispatchers.IO) { file.delete() }; Unit }

    /** Asks again after half a day, when the addons or their order changed, or when you ask for it. */
    suspend fun refresh(library: List<Album>, taste: List<String>, force: Boolean = false) = oneAtATime.withLock {
        val on = addons.installed.value.filter { it.on }
        val keys = on.map { it.key }.toSet(); val before = _found.value
        if (!force && before.from.toList() == keys.toList() && now() - before.at in 0 until GOOD_FOR_MS) return@withLock
        if (on.isEmpty()) return@withLock
        _busy.value = true
        try {
            val owned = Owned(library)
            val rows = mutableListOf<DiscoverRow>(); var songs = emptyList<Song>()
            val shown = HashSet<String>(); val failures = HashMap<String, Int>()
            fun add(title: String, albums: List<AddonAlbum>) {
                val new = albums.filter { it !in owned && shown.add(nameKey(it.title, it.artist)) }.take(PER_ROW)
                // Addons name their own lists, so a title can come up twice.
                if (new.isNotEmpty()) rows += DiscoverRow(generateSequence(1) { it + 1 }.map { n -> if (n == 1) title else "$title ($n)" }.first { t -> rows.none { it.title == t } }, new)
                // Nothing on the page yet: show each row as it comes. Otherwise the page changes once, at the end.
                if (before.isEmpty) _found.value = Discovered(0, keys, rows.toList(), songs)
            }
            // One question at a time for each addon, and none any more for one that keeps failing.
            suspend fun ask(question: suspend (Addon) -> AddonPage): List<AddonPage> = coroutineScope {
                on.filter { (failures[it.key] ?: 0) < 2 }.map { a -> async { a to attempt { question(a) } } }.awaitAll()
                    .mapNotNull { (a, answer) -> answer.onFailure { failures.merge(a.key, 1, Int::plus) }.getOrNull() }
            }
            suspend fun by(artist: String) = ask { addons.search(it, artist) }.merged(owned).albums.filter { it.kind == "album" && it.artist != null && CoverSearch.same(it.artist, artist) }

            val answers = ask { addons.browse(it) }; val offered = answers.merged(owned)
            songs = offered.songs.take(SONGS)
            add("Discover", offered.albums)
            // Lists that have a name of their own.
            answers.flatMap { it.rows }.take(NAMED).forEach { r -> add(r.title, r.albums) }
            var more = 0
            for (artist in taste.take(4)) { val n = rows.size; add("More from $artist", by(artist)); if (rows.size > n && ++more == 2) break }
            // Another of your artists each day.
            val seed = taste.take(6).let { if (it.isEmpty()) null else it[((now() / DAY_MS) % it.size).toInt()] }
            if (seed != null) {
                val known = library.mapNotNull { a -> a.artist?.let(CoverSearch::plain) }.toSet()
                val names = attempt { similar(seed) }.getOrDefault(emptyList()).filter { CoverSearch.plain(it) !in known }.take(6)
                val each = names.map { AddonPage(albums = by(it).take(3)) }
                add("Because you like $seed", each.merged().albums)
            }
            // Nobody answered: what was there stays, and it's tried again next time.
            if (rows.isEmpty() && songs.isEmpty() && failures.isNotEmpty()) return@withLock
            val result = Discovered(now(), keys, rows, songs)
            _found.value = result
            withContext(Dispatchers.IO) { runCatching { file.writeWhole(json.encodeToString(Discovered.serializer(), result).toByteArray()) } }
        } finally { _busy.value = false }
    }

    private companion object {
        const val GOOD_FOR_MS = 12 * 60 * 60_000L
        const val DAY_MS = 24 * 60 * 60_000L
        const val PER_ROW = 20
        const val SONGS = 8
        const val NAMED = 12
    }
}
