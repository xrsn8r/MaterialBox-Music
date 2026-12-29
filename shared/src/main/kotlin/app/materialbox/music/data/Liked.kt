package app.materialbox.music.data

import app.materialbox.common.writeWhole
import kotlinx.serialization.Serializable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** A song and when it got its star. */
@Serializable
data class Star(val song: Song, val at: Long)

/** The songs with a star, last starred first. Each is kept whole, so it can still be shown when it's gone from TorBox. */
class Liked(private val file: File, private val scope: CoroutineScope, private val now: () -> Long = System::currentTimeMillis) {
    private val json = Json { ignoreUnknownKeys = true }
    private val type = ListSerializer(Star.serializer())
    private val oneAtATime = Dispatchers.IO.limitedParallelism(1)
    private val _stars = MutableStateFlow<List<Star>>(emptyList())
    val stars: StateFlow<List<Star>> = _stars
    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    val songs: StateFlow<List<Song>> = _songs
    private fun change(how: (List<Star>) -> List<Star>) { _stars.update(how); _songs.value = _stars.value.map { it.song } }
    /** The saved list couldn't be read, so an empty one here means nothing. */
    var unreadable = false; private set
    @Volatile private var loaded = false

    suspend fun load() {
        val kept = withContext(oneAtATime) {
            if (!file.exists()) return@withContext emptyList()
            val text = runCatching { file.readText() }.getOrDefault("")
            runCatching { json.decodeFromString(type, text) }.getOrNull()
                // Up to 0.11.0 only the songs were kept, in the same order.
                ?: runCatching { json.decodeFromString(ListSerializer(Song.serializer()), text).mapIndexed { i, s -> Star(s, now() - 1_000L * i) } }.getOrNull()
                ?: emptyList<Star>().also { unreadable = true }
        }
        // Anything starred in the moment before this was read stays.
        change { early -> early + kept.filterNot { k -> early.any { it.song.sameAs(k.song) } } }
        loaded = true
        if (_stars.value.size != kept.size) save()
    }

    /** Takes over what was starred ([new]) and what lost its star ([gone], by id) on another device. */
    fun merge(new: List<Star>, gone: Set<String>) {
        val ids = new.mapTo(HashSet()) { it.song.id }
        change { all -> (new + all.filter { it.song.id !in gone && it.song.id !in ids }).sortedByDescending { it.at } }
        save()
    }

    fun toggle(song: Song) {
        change { all -> all.filterNot { it.song.sameAs(song) }.let { rest -> if (rest.size < all.size) rest else listOf(Star(song, now())) + all } }
        save()
    }

    /** Songs that were removed, and the copies that take their places. */
    fun replace(with: Map<String, Song>) {
        if (_stars.value.none { it.song.id in with }) return
        change { all -> all.map { s -> with[s.song.id]?.let { s.copy(song = it) } ?: s }.distinctBy { it.song.id } }; save()
    }

    /** Nothing is written before the saved list was read, or it would be lost. */
    private fun save() {
        if (loaded) scope.launch(oneAtATime) { runCatching { file.writeWhole(json.encodeToString(type, _stars.value).toByteArray()) } }
    }

    companion object {
        /** Music added to TorBox again gets new ids, so its name counts too. */
        fun Song.sameAs(other: Song) = id == other.id || !fromAddon && !other.fromAddon && name() == other.name()
        fun Song.isIn(songs: List<Song>) = songs.any { it.sameAs(this) }

        /** The starred songs as the library knows them now, and whether each can be played. */
        fun List<Song>.now(library: Map<String, Song>, addons: List<Addon>, downloaded: Set<String> = emptySet()): List<Pair<Song, Boolean>> =
            map(whereabouts(library, addons, downloaded)).distinctBy { it.first.id }

        /** For a song that was kept: how it's known now, and whether it can be played. */
        fun whereabouts(library: Map<String, Song>, addons: List<Addon>, downloaded: Set<String> = emptySet()): (Song) -> Pair<Song, Boolean> {
            val byName by lazy { library.values.associateBy { it.name() } }
            val on = addons.filter { it.on }.map { "${Addons.PREFIX}${it.key}:" }
            // When a song's own addon was removed, or added again by another link, the others are asked for the same recording.
            val any = addons.any { it.on && it.plays }
            return { s ->
                if (s.fromAddon) s to (s.id in downloaded || on.any { s.id.startsWith(it) } || any && s.artist != null)
                else (library[s.id] ?: byName[s.name()])?.let { it to true } ?: (s to false)
            }
        }

        private fun Song.name() = Triple(title.lowercase(), artist?.lowercase(), album.lowercase())
    }
}
