package app.materialbox.music.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

data class LibraryState(
    val albums: List<Album> = emptyList(),
    /** False until the saved library was read, or the first one arrived. */
    val loaded: Boolean = false,
    val refreshing: Boolean = false,
    val error: String? = null,
) {
    val songs: Map<String, Song> by lazy { albums.flatMap { it.songs }.associateBy { it.id } }
    private val byId by lazy { albums.associateBy { it.id } }
    val artists: List<Artist> by lazy {
        albums.filter { it.artist != null }.groupBy { it.artist!!.lowercase() }
            .map { (_, a) -> Artist(a.first().artist!!, a.sortedByDescending { it.year ?: 0 }) }.sortedBy { it.name.lowercase().removePrefix("the ") }
    }

    fun album(id: String?): Album? = byId[id]
}

data class Artist(val name: String, val albums: List<Album>)

/** What was read out of a song file: its tags, and the picture inside it. */
class ReadTags(val tags: Tags, val picture: ByteArray?)

/**
 * The music in the TorBox account. The list of files and everything learned from tags is kept on the
 * phone, so it opens at once and TorBox is only asked again to refresh.
 */
class MusicLibrary(
    private val dir: File,
    private val torbox: TorBox,
    private val scope: CoroutineScope,
    private val readTags: suspend (Song) -> ReadTags?,
    private val download: suspend (FileRef) -> ByteArray,
    private val shrink: (ByteArray) -> ByteArray?,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> = _state

    private val lock = Mutex()
    private var downloads = emptyList<Download>()
    private var tags = emptyMap<String, Tags>()
    private val listFile = File(dir, "library.json")
    private val tagsFile = File(dir, "tags.json")
    private val coverDir = File(dir, "covers")

    /** Rises when a cover was saved, so pages showing it look again. */
    private val _covers = MutableStateFlow(0)
    val covers: StateFlow<Int> = _covers

    suspend fun load() = lock.withLock {
        withContext(Dispatchers.IO) {
            coverDir.mkdirs()
            downloads = read(listFile, ListSerializer(Download.serializer())) ?: emptyList()
            tags = read(tagsFile, MapSerializer(String.serializer(), Tags.serializer())) ?: emptyMap()
        }
        if (listFile.exists()) publish()
    }

    suspend fun refresh() {
        if (_state.value.refreshing) return
        _state.update { it.copy(refreshing = true, error = null) }
        try {
            attempt { torbox.downloads() }.onSuccess { all ->
                lock.withLock {
                    downloads = withContext(Dispatchers.Default) { all.mapNotNull(::music) }
                    withContext(Dispatchers.IO) { write(listFile, ListSerializer(Download.serializer()), downloads) }
                    publish()
                }
            }.onFailure { e -> _state.update { it.copy(error = e.message ?: "Couldn't read your TorBox library") } }
        } finally {
            _state.update { it.copy(refreshing = false) }
        }
    }

    /** Keeps only songs and pictures; null for a download without music. */
    private fun music(d: Download): Download? {
        fun ext(f: RemoteFile) = f.path.substringAfterLast('.', "").lowercase()
        if (d.files.none { ext(it) in MusicParser.AUDIO }) return null
        return d.copy(files = d.files.filter { ext(it) in MusicParser.AUDIO || ext(it) in setOf("jpg", "jpeg", "png", "webp") })
    }

    private suspend fun publish() {
        val albums = withContext(Dispatchers.Default) { build(downloads, tags) }
        _state.update { it.copy(albums = albums, loaded = true) }
    }

    suspend fun clear() = lock.withLock {
        withContext(Dispatchers.IO) { dir.deleteRecursively(); dir.mkdirs(); coverDir.mkdirs() }
        downloads = emptyList(); tags = emptyMap(); noCover.clear()
        _state.value = LibraryState()
    }

    /** Remembers what a song's tags said, and its album's picture if there was none yet. */
    suspend fun learn(songId: String, read: ReadTags) {
        val song = _state.value.songs[songId] ?: return
        lock.withLock {
            if (tags[songId] != read.tags) {
                tags = tags + (songId to read.tags)
                publish()
                saveTagsSoon()
            }
        }
        if (read.picture != null && song.albumId != MusicParser.LOOSE && !coverFile(song.albumId).exists()) save(song.albumId, read.picture)
    }

    private var saving = false
    private fun saveTagsSoon() {
        if (saving) return
        saving = true
        scope.launch {
            delay(2_000)
            lock.withLock { saving = false; withContext(Dispatchers.IO) { write(tagsFile, MapSerializer(String.serializer(), Tags.serializer()), tags) } }
        }
    }

    private val coverSlots = Semaphore(2)
    private val noCover = ConcurrentHashMap.newKeySet<String>()

    fun coverFile(albumId: String) = File(coverDir, MessageDigest.getInstance("SHA-1").digest(albumId.toByteArray()).joinToString("") { "%02x".format(it) } + ".jpg")

    /**
     * The album's cover as a file on the phone, fetched the first time. [deep] also looks inside the
     * first song, which costs a little more data, and picks up the album's real name on the way.
     */
    suspend fun cover(album: Album, deep: Boolean): File? {
        val file = coverFile(album.id)
        if (file.exists()) return file
        if (album.id == MusicParser.LOOSE || album.id in noCover) return null
        return coverSlots.withPermit {
            if (file.exists()) return@withPermit file
            album.coverFile?.let(FileRef::parse)?.let { ref -> attempt { save(album.id, download(ref)) }.getOrNull()?.let { return@withPermit it } }
            if (!deep) return@withPermit null
            attempt {
                val song = album.songs.first()
                val read = readTags(song)
                if (read?.picture == null) noCover += album.id
                read?.let { learn(song.id, it) }
            }
            file.takeIf { it.exists() }
        }
    }

    private suspend fun save(albumId: String, picture: ByteArray): File? = withContext(Dispatchers.IO) {
        val small = shrink(picture) ?: return@withContext null
        coverFile(albumId).also { it.writeWhole(small); _covers.update { n -> n + 1 } }
    }

    private fun <T> read(file: File, type: KSerializer<T>): T? = runCatching { json.decodeFromString(type, file.readText()) }.getOrNull()
    private fun <T> write(file: File, type: KSerializer<T>, value: T) = file.writeWhole(json.encodeToString(type, value).toByteArray())

    companion object {
        /** Albums from file names, corrected by the tags that are known so far. */
        fun build(downloads: List<Download>, tags: Map<String, Tags>): List<Album> = MusicParser.albums(downloads).map { album ->
            val known = album.songs.mapNotNull { tags[it.id] }
            if (known.isEmpty()) return@map album
            val loose = album.id == MusicParser.LOOSE
            val title = known.firstNotNullOfOrNull { it.album?.ifBlank { null } }?.takeUnless { loose } ?: album.title
            val artist = when {
                loose -> null
                else -> known.firstNotNullOfOrNull { it.albumArtist?.ifBlank { null } }
                    ?: album.artist ?: known.mapNotNull { it.artist?.ifBlank { null } }.distinct().let { if (it.size > 1) "Various artists" else it.firstOrNull() }
            }
            val songs = album.songs.map { s ->
                val t = tags[s.id]
                s.copy(
                    title = t?.title?.ifBlank { null } ?: s.title,
                    artist = t?.artist?.ifBlank { null } ?: s.artist ?: artist,
                    album = if (loose) t?.album?.ifBlank { null } ?: s.album else title,
                    disc = t?.disc ?: s.disc, track = t?.track ?: s.track,
                    durationMs = t?.durationMs ?: 0,
                )
            }
            album.copy(title = title, artist = artist, year = known.firstNotNullOfOrNull { it.year } ?: album.year, songs = songs)
        }
    }
}

/** Written beside and then swapped in, so a crash can't leave half a file. */
fun File.writeWhole(bytes: ByteArray) {
    parentFile?.mkdirs()
    val part = File(parentFile, "$name.part")
    part.writeBytes(bytes)
    if (!part.renameTo(this)) { writeBytes(bytes); part.delete() }
}
