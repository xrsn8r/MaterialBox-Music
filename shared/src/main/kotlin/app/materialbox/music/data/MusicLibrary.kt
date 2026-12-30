package app.materialbox.music.data

import app.materialbox.common.attempt
import app.materialbox.common.writeWhole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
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
    /** Music added from this phone that TorBox is still fetching. */
    val arriving: List<Arriving> = emptyList(),
) {
    val songs: Map<String, Song> by lazy { albums.flatMap { it.songs }.associateBy { it.id } }
    private val byId by lazy { albums.associateBy { it.id } }
    val artists: List<Artist> by lazy {
        albums.filter { it.artist != null }.groupBy { it.artist!!.lowercase() }
            .map { (_, a) -> Artist(a.first().artist!!, a.sortedByDescending { it.year ?: 0 }) }.sortedBy { it.name.lowercase().removePrefix("the ") }
    }

    fun album(id: String?): Album? = byId[id]

    /** Whose page belongs to a song: without its guests, and as the library spells it. Null when it isn't known. */
    fun artistOf(song: Song): String? {
        val all = (song.artist ?: album(song.albumId)?.artist)?.takeIf { !it.startsWith("Various", ignoreCase = true) } ?: return null
        fun known(name: String) = artists.firstOrNull { CoverSearch.plain(it.name) == CoverSearch.plain(name) }?.name
        // "Finch, The Tailor" is one artist and "Ivy Lane, Moss" are two. What's left open here, the page finds out.
        return known(all) ?: album(song.albumId)?.artist?.takeIf { CoverSearch.plain(all).startsWith(CoverSearch.plain(it).ifEmpty { "?" }) } ?: known(mainArtist(all)) ?: all.replace(GUESTS, "").trim().ifEmpty { all }
    }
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
    /** Songs kept on the phone. They stay in the library even after TorBox lets go of them. */
    private val saved: () -> Set<String> = { emptySet() },
    /** Called with everything in the account each time it was read. */
    private val listed: (List<Download>) -> Unit = {},
    /** What was corrected by hand. */
    private val fixes: () -> Fixes = { Fixes() },
    private val picture: suspend (address: String) -> ByteArray? = { null },
    /** The albums a song without names of its own could be from. */
    private val identify: suspend (artist: String, title: String) -> List<Tags> = { _, _ -> emptyList() },
    private val lookup: suspend (artist: String, title: String, single: Boolean) -> ByteArray? = { _, _, _ -> null },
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
    private val addingFile = File(dir, "adding.json")
    private var adding = emptyMap<String, String>()

    /** Rises when a cover was saved, so pages showing it look again. */
    private val _covers = MutableStateFlow(0)
    val covers: StateFlow<Int> = _covers

    suspend fun load() = lock.withLock {
        withContext(Dispatchers.IO) {
            coverDir.mkdirs()
            downloads = read(listFile, ListSerializer(Download.serializer())) ?: emptyList()
            tags = read(tagsFile, MapSerializer(String.serializer(), Tags.serializer())) ?: emptyMap()
            adding = read(addingFile, NAMES) ?: emptyMap()
        }
        _state.update { it.copy(arriving = adding.map { (id, name) -> Arriving(id, name) }) }
        if (listFile.exists()) publish()
    }

    /** [quiet] is for looking again by itself: no spinner and no message. [thorough] also gives missing covers another try. */
    suspend fun refresh(quiet: Boolean = false, thorough: Boolean = false) {
        if (_state.value.refreshing) return
        if (!quiet) _state.update { it.copy(refreshing = true, error = null) }
        if (thorough) { forgetMissingCovers(); unreadable.clear(); unlisted.clear() }
        val asked = account
        try {
            attempt { torbox.list(fresh = quiet || thorough || adding.isNotEmpty()) }.onSuccess { all ->
                lock.withLock {
                    // Signed out while TorBox was answering.
                    if (asked != account) return
                    follow(all)
                    downloads = withContext(Dispatchers.Default) { keepSaved(all.done.mapNotNull(::music)) }
                    withContext(Dispatchers.IO) { write(listFile, ListSerializer(Download.serializer()), downloads) }
                    publish()
                }
                listed(all.done)
                readLoneSongs()
            }.onFailure { e -> if (!quiet) _state.update { it.copy(error = e.message ?: "Couldn't read your TorBox library") } }
        } finally {
            if (!quiet) _state.update { it.copy(refreshing = false) }
        }
    }

    /** Songs on the phone whose download is gone from TorBox. */
    private fun keepSaved(now: List<Download>): List<Download> {
        val here = now.mapTo(HashSet()) { it.type to it.id }
        val saved = saved()
        return now + downloads.filter { (it.type to it.id) !in here }.mapNotNull { d ->
            val (songs, pictures) = d.files.partition { it.path.substringAfterLast('.').lowercase() in MusicParser.AUDIO }
            songs.filter { "${FileRef(d.type, d.id, it.id)}" in saved }.ifEmpty { null }?.let { d.copy(files = it + pictures) }
        }
    }

    /** Asks TorBox to fetch something and shows it as on its way until its songs are here. */
    suspend fun add(what: Addition) {
        val id = torbox.add(what)
        val name = when (what) { is Addition.Magnet -> what.name; is Addition.Torrent -> what.name.removeSuffix(".torrent"); is Addition.Web -> null } ?: "New music"
        if (id != null) lock.withLock { setAdding(adding + (id to name)); _state.update { s -> s.copy(arriving = s.arriving.filter { it.id != id } + Arriving(id, name)) } }
        refresh(quiet = true)
    }

    /** Stops showing it. TorBox carries on. */
    suspend fun dismiss(id: String) = lock.withLock { setAdding(adding - id); _state.update { s -> s.copy(arriving = s.arriving.filter { it.id != id }) } }

    /** Only what was added here: the account can also be fetching films. */
    private suspend fun follow(all: TorBox.Listing) {
        if (adding.isEmpty()) return
        val done = all.done.associateBy { "${it.type}:${it.id}" }
        val waiting = all.arriving.associateBy { it.id }
        val left = adding.keys.mapNotNull { id ->
            val name = adding.getValue(id)
            val d = done[id]
            when {
                d != null && music(d) != null -> null
                d != null -> Arriving(id, d.name.ifEmpty { name }, 1f, "There's no music in this that the app can play")
                else -> waiting[id]?.let { if (it.name.isEmpty()) it.copy(name = name) else it } ?: Arriving(id, name)
            }
        }
        setAdding(left.associate { it.id to it.name })
        _state.update { it.copy(arriving = left) }
    }

    private suspend fun setAdding(now: Map<String, String>) {
        if (now == adding) return
        adding = now
        withContext(Dispatchers.IO) { write(addingFile, NAMES, now) }
    }

    /** Keeps only songs and pictures; null for a download without music. */
    private fun music(d: Download): Download? {
        fun ext(f: RemoteFile) = f.path.substringAfterLast('.', "").lowercase()
        if (d.files.none { ext(it) in MusicParser.AUDIO }) return null
        return d.copy(files = d.files.filter { ext(it) in MusicParser.AUDIO || ext(it) in setOf("jpg", "jpeg", "png", "webp") })
    }

    /** Finishes even when the page that asked is gone: what it shows was already remembered, so nobody would do it again. */
    private suspend fun publish() = withContext(NonCancellable) {
        val albums = withContext(Dispatchers.Default) { build(downloads, tags).corrected(fixes()) }
        _state.update { it.copy(albums = albums, loaded = true) }
    }

    /** Shows what was just corrected, here or on another device. */
    suspend fun correct() {
        lock.withLock { if (_state.value.loaded) publish() }
        _covers.update { it + 1 }
    }

    /** What's in the account right now, with every file and not only the music. */
    suspend fun inTorBox(): List<Download> = torbox.list(fresh = true).done

    /** Deletes an album's downloads from the account. Whether nothing else is in them has to be clear before. */
    suspend fun remove(album: Album) {
        for ((type, id) in CleanUp.downloadsOf(album)) {
            torbox.delete(type, id)
            lock.withLock {
                downloads = downloads.filter { it.type != type || it.id != id }
                withContext(Dispatchers.IO) { write(listFile, ListSerializer(Download.serializer()), downloads) }
                publish()
            }
        }
    }

    /** Forgets downloads that were deleted from TorBox, except for their songs saved on this device. */
    suspend fun forget(what: Set<Pair<String, Long>>) = lock.withLock {
        downloads = withContext(Dispatchers.Default) { keepSaved(downloads.filter { (it.type to it.id) !in what }) }
        withContext(Dispatchers.IO) { write(listFile, ListSerializer(Download.serializer()), downloads) }
        publish()
    }

    /** Another one after signing out. */
    private var account = 0

    suspend fun clear() = lock.withLock {
        account++
        reading?.cancel(); unreadable.clear(); unlisted.clear()
        withContext(Dispatchers.IO) { dir.deleteRecursively(); dir.mkdirs(); coverDir.mkdirs() }
        downloads = emptyList(); tags = emptyMap(); adding = emptyMap(); noCover.clear()
        _state.value = LibraryState()
    }

    /** Remembers what a song's tags said, and its album's picture if there was none yet. */
    suspend fun learn(songId: String, read: ReadTags) {
        val song = _state.value.songs[songId] ?: return
        lock.withLock {
            val before = tags[songId]
            // Playing a song without names reads nothing new, so what was looked up stays.
            val now = if (before?.guessed == true && read.tags.album == null) before.copy(durationMs = read.tags.durationMs.takeIf { it > 0 } ?: before.durationMs) else read.tags
            if (before != now) {
                tags = tags + (songId to now)
                saveTagsSoon()
                publish()
            }
        }
        if (read.picture != null && !coverFile(coverKey(song)).exists()) save(coverKey(song), read.picture)
    }

    private var reading: Job? = null
    private val unreadable = HashSet<String>()

    /**
     * A song that was added by itself says in its tags which album it belongs to. Songs whose tags don't
     * are looked up. Read slowly, and only once.
     */
    private fun readLoneSongs() {
        if (reading?.isActive == true) return
        reading = scope.launch {
            val lone = downloads.mapNotNull { d ->
                d.files.singleOrNull { it.path.substringAfterLast('.').lowercase() in MusicParser.AUDIO }?.let { "${FileRef(d.type, d.id, it.id)}" }
            }
            // After a few problems there's likely no connection, or the other side wants a break. The next refresh carries on.
            var problems = 0
            for (id in lone) {
                if (id in tags || id in unreadable) continue
                val song = _state.value.songs[id] ?: continue
                attempt { coverSlots.withPermit { readTags(song) } }.onSuccess { if (it != null) learn(id, it) }.onFailure { unreadable += id; if (++problems == 4) return@launch }
                delay(200)
            }
            problems = 0
            // In groups, so songs from the same album can agree on which one it is.
            for (group in lone.filter { it !in unlisted && tags[it]?.nameless != false }.chunked(GROUP)) {
                val found = HashMap<String, List<Tags>>()
                for (id in group) {
                    val song = _state.value.songs[id] ?: continue
                    attempt { identify(song.artist ?: return@attempt emptyList(), song.title) }
                        .onSuccess { if (it.isEmpty()) unlisted += id else found[id] = it }.onFailure { problems++ }
                    if (problems == 4) break
                    delay(200)
                }
                if (found.isNotEmpty()) name(found)
                if (problems == 4) return@launch
            }
        }
    }
    /** Looked for, but nobody knows them. */
    private val unlisted = HashSet<String>()

    /** Gives songs the names that were found. An album that's already here comes first, then the one most of them are on. */
    private suspend fun name(found: Map<String, List<Tags>>) {
        val before = _state.value.songs
        lock.withLock {
            val here = _state.value.albums.filter { a -> a.songs.any { it.id !in found } }.mapTo(HashSet()) { nameKey(it.title, it.artist) }
            fun key(t: Tags) = nameKey(t.album.orEmpty(), t.artist)
            val votes = found.values.flatMap { albums -> albums.map(::key).distinct() }.groupingBy { it }.eachCount()
            tags = tags + found.mapValues { (id, albums) ->
                (albums.firstOrNull { key(it) in here } ?: albums.maxBy { votes.getValue(key(it)) }).let { it.copy(durationMs = tags[id]?.durationMs?.takeIf { ms -> ms > 0 } ?: it.durationMs) }
            }
            publish()
            saveTagsSoon()
        }
        // Under its new name a cover may well be found.
        withContext(Dispatchers.IO) {
            found.keys.flatMap { listOfNotNull(before[it], _state.value.songs[it]) }.map(::coverKey).distinct().forEach { noCover.remove(it); missingFile(it).delete() }
        }
        _covers.update { it + 1 }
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
    /** These only ask the cover search, so they needn't wait for songs that are being read. */
    private val lookUps = Semaphore(2)
    /** When to look again for covers that couldn't be looked up just now. */
    private val noCover = ConcurrentHashMap<String, Long>()

    fun coverFile(key: String) = File(coverDir, MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) } + ".jpg")
    /** Left when a cover is nowhere to be found, so it isn't looked for on every start. */
    private fun missingFile(key: String) = File(coverDir, coverFile(key).name.replace(".jpg", ".missing"))

    /** The album's cover as a file on the phone. The first time it comes from TorBox, a song, or the cover search. */
    suspend fun cover(album: Album): File? = if (album.fromAddon) cover(keyOf(album), null, emptyList(), lookUps) { album.artist?.let { lookup(it, album.title, false) } } else chosen(album)?.let { chosenCover(it) } ?: cover(album.id, album.coverFile, listOf(album.songs.first(), album.songs.last()).distinct()) {
        // Reading the songs may have corrected the names.
        val a = _state.value.album(album.id) ?: album
        a.artist?.let { by ->
            // A song that was added by itself often goes by its own name, and there's no album called that.
            lookup(by, a.title, false) ?: a.songs.singleOrNull()?.let { s -> lookup(s.artist ?: by, s.title, true) }
        }
    }

    /** A single's own cover; for any other song, its album's. */
    suspend fun cover(song: Song): File? {
        // Not every addon has covers, and some of their addresses stop working.
        if (song.fromAddon) return cover(coverKey(song), null, emptyList(), lookUps) { song.artist?.let { lookup(it, song.title, true) } }
        if (song.albumId != MusicParser.LOOSE) return _state.value.album(song.albumId)?.let { cover(it) }
        fixes().songs[song.id]?.cover?.let { chosenCover(it) }?.let { return it }
        return cover(song.id, null, listOf(song)) {
            val s = _state.value.songs[song.id] ?: song
            s.artist?.let { lookup(it, s.title, true) }
        }
    }

    private fun chosen(album: Album) = if (album.id == MusicParser.LOOSE) null else fixes().of(album)?.cover
    /** What an album's cover is kept under now. Another one has another name, so nobody shows the old one. */
    fun keyOf(album: Album) = if (album.fromAddon) named("album", album.artist, album.title) else chosen(album) ?: album.id
    fun keyOf(song: Song): String = (if (song.albumId == MusicParser.LOOSE) fixes().songs[song.id]?.cover else _state.value.album(song.albumId)?.let(::chosen)) ?: coverKey(song)
    /** A song's cover, if it's on this device already. */
    fun savedCover(song: Song): File? = listOf(keyOf(song), coverKey(song)).map(::coverFile).firstOrNull { it.exists() }

    /** The picture you chose. Null when it can't be had now, or it's only on another device. */
    private suspend fun chosenCover(what: String): File? {
        coverFile(what).let { if (it.exists()) return it }
        if (what.startsWith(OWN) || (noCover[what] ?: 0) > System.currentTimeMillis()) return null
        return coverSlots.withPermit { attempt { this.picture(what)?.let { save(what, it) } }.getOrNull() }.also { if (it == null) noCover[what] = System.currentTimeMillis() + TRY_AGAIN_MS }
    }

    /** Keeps a picture from this device, and returns what it goes by as a cover. Null when it isn't one. */
    suspend fun keepPicture(bytes: ByteArray): String? {
        val name = OWN + withContext(Dispatchers.Default) { MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) } }
        return save(name, bytes)?.let { name }
    }

    /** Whether a cover was looked for and not found. */
    fun hasNoCover(album: Album) = album.id != MusicParser.LOOSE && chosen(album) == null && !coverFile(album.id).exists() && missingFile(album.id).exists()

    private suspend fun cover(key: String, picture: String?, songs: List<Song>, slots: Semaphore = coverSlots, search: suspend () -> ByteArray?): File? {
        val file = coverFile(key)
        if (file.exists()) return file
        fun hopeless() = (noCover[key] ?: 0) > System.currentTimeMillis() || missingFile(key).let { it.exists() && it.lastModified() > System.currentTimeMillis() - LOOK_AGAIN_MS }
        if (hopeless()) return null
        return slots.withPermit {
            if (file.exists()) return@withPermit file
            if (hopeless()) return@withPermit null
            var reached = true
            suspend fun <T> tryTo(block: suspend () -> T): T? = attempt { block() }.onFailure { reached = false }.getOrNull()
            picture?.let(FileRef::parse)?.let { ref -> tryTo { save(key, download(ref)) }?.let { return@withPermit it } }
            for (song in songs) {
                tryTo { readTags(song)?.let { learn(song.id, it) } }
                if (file.exists()) return@withPermit file
            }
            tryTo { search()?.let { save(key, it) } }?.let { return@withPermit it }
            if (reached) withContext(Dispatchers.IO) { runCatching { missingFile(key).writeWhole(ByteArray(0)) } } else noCover[key] = System.currentTimeMillis() + TRY_AGAIN_MS
            null
        }
    }

    suspend fun forgetMissingCovers() {
        noCover.clear()
        withContext(Dispatchers.IO) { coverDir.listFiles { f -> f.name.endsWith(".missing") || f.name.endsWith(".none") }?.forEach { it.delete() } }
        _covers.update { it + 1 }
    }

    private suspend fun save(key: String, picture: ByteArray): File? = withContext(Dispatchers.IO) {
        val small = shrink(picture) ?: return@withContext null
        coverFile(key).takeIf { f -> runCatching { f.writeWhole(small) }.isSuccess }?.also { _covers.update { n -> n + 1 } }
    }

    private fun <T> read(file: File, type: KSerializer<T>): T? = runCatching { json.decodeFromString(type, file.readText()) }.getOrNull()
    /** On a full disk it's only kept until the app closes. */
    private fun <T> write(file: File, type: KSerializer<T>, value: T) { runCatching { file.writeWhole(json.encodeToString(type, value).toByteArray()) } }

    companion object {
        private val NAMES = MapSerializer(String.serializer(), String.serializer())
        private const val LOOK_AGAIN_MS = 7 * 24 * 3_600_000L
        private const val GROUP = 25
        private const val OWN = "own:"
        private const val TRY_AGAIN_MS = 5 * 60_000L

        /** What a song's cover is kept under: its album or, for a single, the song itself. */
        fun coverKey(song: Song) = if (song.fromAddon) named("song", song.artist, song.title) else if (song.albumId == MusicParser.LOOSE) song.id else song.albumId
        /** The same song has the same cover, whichever addon it came from. */
        private fun named(what: String, artist: String?, title: String) = "found:$what:${artist.orEmpty().trim().lowercase()}:${title.trim().lowercase()}"

        /** Albums from file names, corrected by the tags that are known so far. */
        fun build(downloads: List<Download>, tags: Map<String, Tags>): List<Album> = MusicParser.albums(downloads.distinctBy { it.type to it.id }.map { d -> d.copy(files = d.files.distinctBy { it.id }) }).map { album ->
            val known = album.songs.mapNotNull { tags[it.id] }
            if (known.isEmpty()) return@map album
            val loose = album.id == MusicParser.LOOSE
            val title = known.firstNotNullOfOrNull { it.album?.ifBlank { null } }?.takeUnless { loose } ?: album.title
            val artist = when {
                loose -> null
                else -> known.firstNotNullOfOrNull { it.albumArtist?.ifBlank { null } }
                    // The folder of a lone song is often "Title - Artist", so its own tags know better.
                    ?: known[0].artist?.ifBlank { null }?.takeIf { album.songs.size == 1 } ?: album.artist ?: known.mapNotNull { it.artist?.ifBlank { null } }.distinct().let { if (it.size > 1) "Various artists" else it.firstOrNull() }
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
        }.turnedAround(tags.filterValues { it.album != null || it.artist != null }.keys).joined()
    }
}
