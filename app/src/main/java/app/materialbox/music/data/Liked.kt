package app.materialbox.music.data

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

/** The songs with a star, last starred first. Each is kept whole, so it can still be shown when it's gone from TorBox. */
class Liked(private val file: File, private val scope: CoroutineScope) {
    private val json = Json { ignoreUnknownKeys = true }
    private val type = ListSerializer(Song.serializer())
    private val oneAtATime = Dispatchers.IO.limitedParallelism(1)
    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    val songs: StateFlow<List<Song>> = _songs
    @Volatile private var loaded = false

    suspend fun load() {
        val kept = withContext(oneAtATime) { runCatching { json.decodeFromString(type, file.readText()) }.getOrDefault(emptyList()) }
        // Anything starred in the moment before this was read stays.
        _songs.update { early -> early + kept.filterNot { it.isIn(early) } }
        loaded = true
        if (_songs.value.size != kept.size) save()
    }

    fun toggle(song: Song) {
        _songs.update { all -> if (song.isIn(all)) all.filterNot { it.sameAs(song) } else listOf(song) + all }
        save()
    }

    /** Nothing is written before the saved list was read, or it would be lost. */
    private fun save() {
        if (loaded) scope.launch(oneAtATime) { runCatching { file.writeWhole(json.encodeToString(type, _songs.value).toByteArray()) } }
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
            return { s ->
                if (s.fromAddon) s to (s.id in downloaded || on.any { s.id.startsWith(it) })
                else (library[s.id] ?: byName[s.name()])?.let { it to true } ?: (s to false)
            }
        }

        private fun Song.name() = Triple(title.lowercase(), artist?.lowercase(), album.lowercase())
    }
}
