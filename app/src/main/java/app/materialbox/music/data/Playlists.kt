package app.materialbox.music.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** One place in a playlist: the song as Spotify named it, and the one that was found for it. */
@Serializable
data class Entry(
    val track: String, val from: String, val title: String, val artists: List<String>, val durationMs: Long,
    val song: Song? = null,
    /** It was looked for. Without a [song], nobody was sure, and [maybe] has the closest ones. */
    val looked: Boolean = false,
    val maybe: List<Song> = emptyList(),
) {
    val unsure get() = song == null && looked
    val artist get() = artists.joinToString(", ")
}

/** A Spotify playlist that songs came from. */
@Serializable
data class Source(val id: String, val shown: Int, val total: Int)

@Serializable
data class Playlist(val id: String, val name: String, val cover: String? = null, val sources: List<Source> = emptyList(), val entries: List<Entry> = emptyList()) {
    val looking get() = entries.count { it.song == null && !it.looked }
    val unsure get() = entries.filter { it.unsure }
    /** Songs Spotify has, but doesn't list. */
    val hidden get() = sources.sumOf { (it.total - it.shown).coerceAtLeast(0) }
}

/** Playlists brought over from Spotify. [search] asks every addon that's on, and [library] is the music in TorBox. */
class Playlists(
    private val file: File,
    private val scope: CoroutineScope,
    private val spotify: Spotify,
    private val library: () -> Map<String, Song>,
    private val pause: Long = 300,
    private val search: suspend (query: String) -> List<Result<List<Song>>>,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val type = ListSerializer(Playlist.serializer())
    private val oneAtATime = Dispatchers.IO.limitedParallelism(1)
    private val _all = MutableStateFlow<List<Playlist>>(emptyList())
    val all: StateFlow<List<Playlist>> = _all
    /** Why it stopped looking for songs, until it's tried again. */
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem
    @Volatile private var loaded = false
    private var job: Job? = null

    suspend fun load() {
        val kept = withContext(oneAtATime) { runCatching { json.decodeFromString(type, file.readText()) }.getOrDefault(emptyList()) }
        _all.update { early -> early + kept }
        loaded = true
        look()
    }

    /** Nothing is written before the saved list was read, or it would be lost. */
    private fun save() {
        if (loaded) scope.launch(oneAtATime) { runCatching { file.writeWhole(json.encodeToString(type, _all.value).toByteArray()) } }
    }

    /**
     * Reads the playlist behind a link and starts looking for its songs. A playlist that's already here is
     * brought up to date, and what was found or chosen before stays. [into] adds the songs to another one.
     */
    suspend fun import(link: String, into: String? = null): String {
        val list = spotify.read(link)
        val old = _all.value.firstOrNull { p -> if (into != null) p.id == into else p.sources.any { it.id == list.id } }
        val id = old?.id ?: UUID.randomUUID().toString()
        val known = old?.entries.orEmpty().associateBy { it.track }
        val new = list.songs.map { known[it.track]?.copy(from = list.id) ?: Entry(it.track, list.id, it.title, it.artists, it.durationMs) }
        val source = Source(list.id, list.songs.size, list.total)
        val sources = old?.sources.orEmpty().let { s -> if (s.any { it.id == list.id }) s.map { if (it.id == list.id) source else it } else s + source }
        val here = new.mapTo(HashSet()) { it.track }
        val entries = sources.flatMap { s -> if (s.id == list.id) new else known.values.filter { it.from == s.id && it.track !in here } }
        val now = Playlist(id, if (into == null) list.name else old?.name ?: list.name, old?.cover?.takeIf { into != null } ?: list.cover, sources, entries)
        _all.update { all -> if (all.any { it.id == id }) all.map { if (it.id == id) now else it } else listOf(now) + all }
        save(); look()
        return id
    }

    suspend fun update(id: String) {
        // One at a time: each changes the same playlist.
        _all.value.firstOrNull { it.id == id }?.sources?.forEach { import("spotify:playlist:${it.id}", id.takeIf { _ -> _all.value.first { p -> p.id == id }.sources.size > 1 }) }
    }

    fun delete(id: String) { _all.update { all -> all.filter { it.id != id } }; save() }
    fun remove(id: String, track: String) { _all.update { all -> all.map { p -> if (p.id == id) p.copy(entries = p.entries.filter { it.track != track }) else p } }; save() }
    fun choose(id: String, track: String, song: Song) { change(id, track) { it.copy(song = song, looked = true, maybe = emptyList()) }; save() }

    /** Another try for the ones nobody was sure about, for instance after adding an addon. */
    fun lookAgain(id: String) {
        _all.update { all -> all.map { p -> if (p.id == id) p.copy(entries = p.entries.map { if (it.unsure) it.copy(looked = false) else it }) else p } }
        save(); look()
    }

    private fun change(id: String, track: String, how: (Entry) -> Entry) =
        _all.update { all -> all.map { p -> if (p.id == id) p.copy(entries = p.entries.map { if (it.track == track) how(it) else it }) else p } }

    /** Goes through every song that wasn't looked for yet, two at a time. Carries on after a restart. */
    fun look() {
        if (!loaded || job?.isActive == true) return
        _problem.value = null
        job = scope.launch {
            var trouble = 0
            while (true) {
                val next = _all.value.flatMap { p -> p.entries.filter { it.song == null && !it.looked }.map { p.id to it } }.take(AT_ONCE).ifEmpty { return@launch }
                val answers = next.map { (id, e) -> async { Triple(id, e, attempt { find(e) }) } }.awaitAll()
                for ((id, e, answer) in answers) answer.onSuccess { v ->
                    // It may have been chosen by hand in the meantime.
                    change(id, e.track) { if (it.song != null) it else it.copy(song = v.sure, looked = true, maybe = if (v.sure != null) emptyList() else v.maybe) }
                }
                save()
                val failure = answers.firstNotNullOfOrNull { it.third.exceptionOrNull() }
                trouble = if (failure == null) 0 else trouble + 1
                if (trouble == GIVE_UP) { _problem.value = failure?.message ?: "Couldn't look for the songs."; return@launch }
                delay(pause * (1 + 5 * trouble))
            }
        }
    }

    private var index: Pair<Map<String, Song>, Map<String, List<Song>>>? = null
    private suspend fun mine(title: String): List<Song> {
        val songs = library()
        val names = index?.takeIf { it.first === songs }?.second
            ?: withContext(Dispatchers.Default) { songs.values.groupBy { Matching.key(it.title) } }.also { index = songs to it }
        return names[Matching.key(title)].orEmpty()
    }

    private suspend fun find(e: Entry): Matching.Verdict {
        val mine = mine(e.title)
        Matching.judge(e.title, e.artists, e.durationMs, mine).let { if (it.sure != null) return it }
        val answers = search(Matching.query(e.title, e.artists))
        val verdict = Matching.judge(e.title, e.artists, e.durationMs, mine + answers.flatMap { it.getOrDefault(emptyList()) })
        // An addon that didn't answer might have had it, so this song isn't given up on yet.
        if (verdict.sure == null) answers.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { throw it }
        return verdict
    }

    private companion object { const val AT_ONCE = 2; const val GIVE_UP = 3 }
}
