package app.materialbox.music.data

import app.materialbox.common.writeWhole
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What you changed about a song. Null is as it was. [cover] is a web address, or a picture that's only on this device. */
@Serializable
data class SongFix(val title: String? = null, val artist: String? = null, val track: Int? = null, val disc: Int? = null, val cover: String? = null) {
    val isEmpty get() = this == SongFix()
}

/** What you changed about an album. It's known by its [songs], as those keep their ids. */
@Serializable
data class AlbumFix(val songs: List<String>, val title: String? = null, val artist: String? = null, val year: Int? = null, val cover: String? = null) {
    val isEmpty get() = title == null && artist == null && year == null && cover == null
}

@Serializable
data class Fixes(val songs: Map<String, SongFix> = emptyMap(), /** By the first of their songs. */ val albums: Map<String, AlbumFix> = emptyMap()) {
    private val ofAlbum: Map<String, AlbumFix> by lazy { albums.values.flatMap { f -> f.songs.map { it to f } }.toMap() }
    val isEmpty get() = songs.isEmpty() && albums.isEmpty()
    fun of(album: Album): AlbumFix? = album.songs.firstNotNullOfOrNull { ofAlbum[it.id] }
}

/** Details you corrected by hand. They're laid over what the files and their tags say, so nothing in TorBox changes. */
class Corrections(private val file: File, private val scope: CoroutineScope) {
    private val json = Json { ignoreUnknownKeys = true }
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val _all = MutableStateFlow(Fixes())
    val all: StateFlow<Fixes> = _all
    /** The saved ones couldn't be read, so none here means nothing. */
    var unreadable = false; private set
    @Volatile private var loaded = false

    suspend fun load() {
        val kept = withContext(disk) { if (!file.exists()) Fixes() else runCatching { json.decodeFromString<Fixes>(file.readText()) }.getOrElse { unreadable = true; Fixes() } }
        _all.update { Fixes(kept.songs + it.songs, kept.albums + it.albums) }
        loaded = true
    }

    private fun change(how: (Fixes) -> Fixes) {
        _all.update(how)
        if (loaded) scope.launch(disk) { runCatching { file.writeWhole(json.encodeToString(_all.value).toByteArray()) } }
    }

    fun fix(song: String, fix: SongFix) = change { if (fix.isEmpty) it.copy(songs = it.songs - song) else it.copy(songs = it.songs + (song to fix)) }

    /** Replaces what was changed about any of the same songs' albums. */
    fun fix(fix: AlbumFix) = change { all ->
        val songs = fix.songs.toSet()
        val rest = all.albums.filterValues { f -> f.songs.none { it in songs } }
        all.copy(albums = if (fix.isEmpty || songs.isEmpty()) rest else rest + (fix.songs.first() to fix))
    }

    /** Takes over what was changed ([songs], [albums]) and undone ([goneSongs], [goneAlbums]) on another device. */
    fun merge(songs: Map<String, SongFix>, goneSongs: Set<String>, albums: Map<String, AlbumFix>, goneAlbums: Set<String>) =
        change { Fixes(it.songs - goneSongs + songs, it.albums - goneAlbums + albums) }
}

/** With your corrections. Albums that now have the same name can turn out to be parts of one. */
fun List<Album>.corrected(fixes: Fixes): List<Album> {
    if (fixes.isEmpty) return this
    return map { a ->
        val f = if (a.id == MusicParser.LOOSE) null else fixes.of(a)
        if (f == null && a.songs.none { it.id in fixes.songs }) return@map a
        val title = f?.title ?: a.title; val artist = f?.artist ?: a.artist
        val songs = a.songs.map { s ->
            val own = fixes.songs[s.id]
            s.copy(
                title = own?.title ?: s.title, album = if (a.id == MusicParser.LOOSE) s.album else title,
                // Guests on single songs stay as they are.
                artist = own?.artist ?: if (s.artist == null || s.artist == a.artist) artist else s.artist, track = own?.track ?: s.track, disc = own?.disc ?: s.disc,
            )
        }
        val moved = a.songs.any { s -> fixes.songs[s.id].let { it?.track != null || it?.disc != null } }
        a.copy(title = title, artist = artist, year = f?.year ?: a.year, songs = if (moved) songs.sortedWith(compareBy<Song> { it.disc ?: 1 }.thenBy { it.track ?: Int.MAX_VALUE }) else songs)
    }.joined()
}
