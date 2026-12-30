package app.materialbox.music.data

import app.materialbox.common.attempt
import app.materialbox.common.writeWhole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import app.materialbox.music.data.Liked.Companion.isIn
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
    /** A model's idea: there's no exact recording to match, and one that can't be found is simply left out. */
    val idea get() = from == IDEA || from == OWN_IDEA
}

private const val IDEA = "idea"
/** An idea that's only looked for in your own music. */
private const val OWN_IDEA = "idea:mine"
/** You put it there yourself. */
private const val OWN = "own"

/** A Spotify playlist that songs came from. */
@Serializable
data class Source(val id: String, val shown: Int, val total: Int)

@Serializable
data class Playlist(val id: String, val name: String, val cover: String? = null, val sources: List<Source> = emptyList(), val entries: List<Entry> = emptyList(), val pinned: Boolean? = null, /** What was asked for, when a model made it. */ val prompt: String? = null, /** When it was added; 0 before 0.12.0. */ val made: Long = 0, /** You put its songs in an order of your own. */ val arranged: Boolean = false) {
    val looking get() = entries.count { it.song == null && !it.looked }
    val unsure get() = entries.filter { it.unsure }
    /** Those of [songs] that aren't in it yet. */
    fun without(songs: List<Song>): List<Song> { val mine = entries.mapNotNull { it.song }; return songs.distinctBy { it.id }.filterNot { it.isIn(mine) } }
    /** Songs Spotify has, but doesn't list. */
    val hidden get() = sources.sumOf { (it.total - it.shown).coerceAtLeast(0) }
}

/** Your own playlists, and those from Spotify or a model. [search] asks every addon that's on, and [library] is the music in TorBox. */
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
    /** The saved list couldn't be read, so an empty one here means nothing. */
    var unreadable = false; private set
    private var looking = false
    /** Asked for while it was looking, perhaps just as it finished. */
    private var wanted = false

    suspend fun load() { read(); look() }

    /** Only the saved list. Looking for songs that are missing, with [look], needs the library too. */
    suspend fun read() {
        val kept = withContext(oneAtATime) { if (!file.exists()) emptyList() else runCatching { json.decodeFromString(type, file.readText()) }.getOrElse { unreadable = true; emptyList() } }
        _all.update { early ->
            // Playlists from before pinning existed take the places that are free.
            var room = MAX_PINNED - (early + kept).count { it.pinned == true }
            (early + kept).map { if (it.pinned == null) it.copy(pinned = room-- > 0) else it }
        }
        loaded = true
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
        val from = sources.mapTo(HashSet()) { it.id }
        val entries = if (old?.arranged == true) fitIn(old.entries, new, list.id)
        else sources.flatMap { s -> if (s.id == list.id) new else known.values.filter { it.from == s.id && it.track !in here } } + known.values.filter { it.from !in from && it.track !in here }
        // Keeps the name it has here, as you may have changed it.
        val now = Playlist(id, old?.name ?: list.name, old?.cover?.takeIf { into != null } ?: list.cover, sources, entries, old?.pinned ?: hasRoom, old?.prompt, old?.made ?: System.currentTimeMillis(), old?.arranged == true)
        _all.update { all -> if (all.any { it.id == id }) all.map { if (it.id == id) now else it } else listOf(now) + all }
        save(); look()
        return id
    }

    /** Brings your order up to date with [new]: a song you don't have yet goes after the one it follows there. */
    private fun fitIn(old: List<Entry>, new: List<Entry>, from: String): List<Entry> {
        val now = new.associateBy { it.track }; val had = old.mapTo(HashSet()) { it.track }
        val all = old.mapNotNullTo(ArrayList()) { e -> now[e.track] ?: e.takeIf { it.from != from } }
        new.forEachIndexed { i, e -> if (e.track !in had) all.add(if (i == 0) 0 else all.indexOfFirst { it.track == new[i - 1].track } + 1, e) }
        return all
    }

    /** Makes a playlist of your own. */
    fun make(name: String, songs: List<Song> = emptyList()): String {
        val id = UUID.randomUUID().toString()
        _all.update { listOf(Playlist(id, name.trim(), entries = songs.distinctBy { it.id }.map(::own), pinned = hasRoom, made = System.currentTimeMillis())) + it }
        save()
        return id
    }

    /** Puts [songs] at the end, without those that are in it already. */
    fun add(id: String, songs: List<Song>) {
        _all.update { all -> all.map { p -> if (p.id == id) p.copy(entries = p.entries + p.without(songs).map(::own)) else p } }; save()
    }

    // Short, as a playlist is synced with the ids of all its songs in one go.
    private fun own(s: Song) = Entry("$OWN:" + UUID.randomUUID().toString().filter { it != '-' }.take(12), OWN, s.title, listOfNotNull(s.artist), s.durationMs, s, looked = true)

    fun rename(id: String, name: String) { _all.update { all -> all.map { if (it.id == id) it.copy(name = name.trim()) else it } }; save() }

    /** Moves a song to another place in the playlist. */
    fun move(id: String, track: String, to: Int) {
        _all.update { all -> all.map { p ->
            val e = p.entries.firstOrNull { it.track == track }
            if (p.id != id || e == null) p else p.copy(entries = (p.entries - e).toMutableList().apply { add(to.coerceIn(0, size), e) }, arranged = true)
        } }
        save()
    }

    /** Keeps a model's idea as a playlist and starts looking for its songs. */
    fun create(idea: PlaylistIdea, prompt: String, mineOnly: Boolean): String {
        val id = UUID.randomUUID().toString()
        val entries = idea.songs.mapIndexed { i, (title, artist) -> Entry("idea:$i", if (mineOnly) OWN_IDEA else IDEA, title, listOf(artist), 0) }
        _all.update { listOf(Playlist(id, idea.name, entries = entries, pinned = hasRoom, prompt = prompt, made = System.currentTimeMillis())) + it }
        save(); look()
        return id
    }

    suspend fun update(id: String) {
        // One at a time: each changes the same playlist.
        _all.value.firstOrNull { it.id == id }?.sources?.forEach {
            // Deleted while it was being read.
            val now = _all.value.firstOrNull { p -> p.id == id } ?: return
            import("spotify:playlist:${it.id}", id.takeIf { now.sources.size > 1 })
        }
    }

    val hasRoom get() = _all.value.count { it.pinned == true } < MAX_PINNED

    /** Keeps a playlist at the top of the library, as long as there's room. */
    fun pin(id: String, on: Boolean) {
        if (on && !hasRoom) return
        _all.update { all -> all.map { if (it.id == id) it.copy(pinned = on) else it } }; save()
    }

    /** Takes over changes from another device. Songs it's still looking for are left to it, until this app starts again. */
    fun merge(how: (List<Playlist>) -> List<Playlist>) {
        _all.update { all ->
            var room = MAX_PINNED
            how(all).map { if (it.pinned == true && room-- <= 0) it.copy(pinned = false) else it }
        }
        save()
    }

    fun delete(id: String) { _all.update { all -> all.filter { it.id != id } }; save() }
    fun remove(id: String, track: String) { _all.update { all -> all.map { p -> if (p.id == id) p.copy(entries = p.entries.filter { it.track != track }) else p } }; save() }
    fun choose(id: String, track: String, song: Song) { change(id, track) { it.copy(song = song, looked = true, maybe = emptyList()) }; save() }

    /** Songs that were removed, and the copies that take their places. */
    fun replace(with: Map<String, Song>) {
        if (_all.value.none { p -> p.entries.any { it.song?.id in with } }) return
        _all.update { all -> all.map { p -> if (p.entries.none { it.song?.id in with }) p else p.copy(entries = p.entries.map { e -> with[e.song?.id]?.let { e.copy(song = it) } ?: e }) } }; save()
    }

    /** Another try for the ones nobody was sure about, for instance after adding an addon. */
    fun lookAgain(id: String) {
        _all.update { all -> all.map { p -> if (p.id == id) p.copy(entries = p.entries.map { if (it.unsure) it.copy(looked = false) else it }) else p } }
        save(); look()
    }

    private fun change(id: String, track: String, how: (Entry) -> Entry) =
        _all.update { all -> all.map { p -> if (p.id == id) p.copy(entries = p.entries.map { if (it.track == track) how(it) else it }) else p } }

    private fun settle(id: String, e: Entry, song: Song?) = _all.update { all ->
        all.map { p ->
            if (p.id != id) p
            else if (song == null || p.entries.any { it.song?.id == song.id }) p.copy(entries = p.entries.filter { it.track != e.track || it.song != null })
            else p.copy(entries = p.entries.map { if (it.track == e.track && it.song == null) it.copy(song = song, looked = true) else it })
        }
    }

    /** Goes through every song that wasn't looked for yet, two at a time. Carries on after a restart. */
    fun look() {
        if (!loaded) return
        synchronized(this) { wanted = true; if (looking) return; looking = true }
        _problem.value = null
        scope.launch {
            var trouble = 0
            while (true) {
                synchronized(this@Playlists) { wanted = false }
                val next = _all.value.flatMap { p -> p.entries.filter { it.song == null && !it.looked }.map { p.id to it } }.take(AT_ONCE)
                if (next.isEmpty()) {
                    val done = synchronized(this@Playlists) { (!wanted).also { if (it) looking = false } }
                    if (done) return@launch else continue
                }
                val answers = next.map { (id, e) -> async { Triple(id, e, attempt { find(e) }) } }.awaitAll()
                for ((id, e, answer) in answers) answer.onSuccess { v ->
                    if (e.idea) { settle(id, e, v.sure); return@onSuccess }
                    // It may have been chosen by hand in the meantime.
                    change(id, e.track) { if (it.song != null) it else it.copy(song = v.sure, looked = true, maybe = if (v.sure != null) emptyList() else v.maybe) }
                }
                save()
                val failure = answers.firstNotNullOfOrNull { it.third.exceptionOrNull() }
                trouble = if (failure == null) 0 else trouble + 1
                if (trouble == GIVE_UP) { synchronized(this@Playlists) { looking = false }; _problem.value = failure?.message ?: "Couldn't look for the songs."; return@launch }
                // Your own music needs no patience, only the addons do.
                if (failure != null || next.any { it.second.from != OWN_IDEA }) delay(pause * (1 + 5 * trouble))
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
        Matching.judge(e.title, e.artists, e.durationMs, mine, e.idea).let { if (it.sure != null || e.from == OWN_IDEA) return it }
        val answers = search(Matching.query(e.title, e.artists))
        val verdict = Matching.judge(e.title, e.artists, e.durationMs, mine + answers.flatMap { it.getOrDefault(emptyList()) }, e.idea)
        // An addon that didn't answer might have had it, so this song isn't given up on yet.
        if (verdict.sure == null) answers.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { throw it }
        return verdict
    }

    companion object { const val MAX_PINNED = 4; private const val AT_ONCE = 2; private const val GIVE_UP = 3 }
}
