package app.materialbox.music

import app.materialbox.common.attempt
import app.materialbox.music.connect.Connect
import app.materialbox.music.connect.Link
import app.materialbox.music.data.Addition
import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.Addons
import app.materialbox.music.data.AiException
import app.materialbox.music.data.Airlock
import app.materialbox.music.data.Album
import app.materialbox.music.data.AppleMusic
import app.materialbox.music.data.Artists
import app.materialbox.music.data.CleanUp
import app.materialbox.music.data.Corrections
import app.materialbox.music.data.CoverSearch
import app.materialbox.music.data.Discovery
import app.materialbox.music.data.Endless
import app.materialbox.music.data.FileRef
import app.materialbox.music.data.Film
import app.materialbox.music.data.Followed
import app.materialbox.music.data.History
import app.materialbox.music.data.Liked
import app.materialbox.music.data.ListenBrainz
import app.materialbox.music.data.Listening
import app.materialbox.music.data.LrcLib
import app.materialbox.music.data.LyricsFinder
import app.materialbox.music.data.Matching
import app.materialbox.music.data.MovingCovers
import app.materialbox.music.data.MusicLibrary
import app.materialbox.music.data.NewReleases
import app.materialbox.music.data.OpenRouter
import app.materialbox.music.data.PlaylistIdeas
import app.materialbox.music.data.Playlists
import app.materialbox.music.data.QueueIdeas
import app.materialbox.music.data.ReadTags
import app.materialbox.music.data.Recap
import app.materialbox.music.data.Release
import app.materialbox.music.data.Settings
import app.materialbox.music.data.Smart
import app.materialbox.music.data.SmartPlaylists
import app.materialbox.music.data.SmartSong
import app.materialbox.music.data.Song
import app.materialbox.music.data.Soundtrack
import app.materialbox.music.data.Soundtracks
import app.materialbox.music.data.Spotify
import app.materialbox.music.data.StartFresh
import app.materialbox.music.data.Taste
import app.materialbox.music.data.TopSong
import app.materialbox.music.data.TorBox
import app.materialbox.music.data.TorBoxException
import app.materialbox.music.data.Unison
import app.materialbox.music.data.mainArtist
import app.materialbox.music.data.nameKey
import app.materialbox.music.data.sameTitle
import app.materialbox.music.player.Automix
import app.materialbox.music.player.Crossfade
import app.materialbox.music.player.Links
import app.materialbox.music.player.MusicPlayer
import app.materialbox.music.player.Offline
import app.materialbox.music.player.Piece
import app.materialbox.music.player.PlayerConnection
import app.materialbox.music.player.Repeat
import app.materialbox.music.player.SleepTimer
import app.materialbox.music.player.Sound
import app.materialbox.music.player.Volume
import app.materialbox.music.sync.MusicSync
import app.materialbox.music.sync.SyncedAddons
import app.materialbox.music.sync.SyncedCorrections
import app.materialbox.music.sync.SyncedHistory
import app.materialbox.music.sync.SyncedLikes
import app.materialbox.music.sync.SyncedPlaylists
import app.materialbox.music.sync.SyncedSettings
import app.materialbox.music.ui.appVersion
import app.materialbox.music.update.Updates
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/** Where everything on the internet is. Tests put their own servers here. */
data class Services(
    val torbox: String = "https://api.torbox.app/v1/api", val covers: String = "https://api.deezer.com", val lyrics: String = "https://lrclib.net/api",
    val unison: String = "https://unison.boidu.dev", val signatures: String = "https://artistsignature.velixir.run",
    val spotify: String = "https://open.spotify.com", val ai: String = "https://openrouter.ai/api/v1", val brainz: String = "https://api.listenbrainz.org",
    val apple: String = "https://itunes.apple.com",
)

/**
 * Everything the app is made of that's the same on every device. Each platform's AppContainer adds its player,
 * downloads and updates, and calls [start] once those are there.
 */
abstract class CoreContainer(protected val files: File, deviceName: String, services: Services) {
    /** Something unexpected in the background is written down, but never ends the app. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, e -> System.err.println("In the background: ${e.stackTraceToString()}") })
    protected val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    abstract val settings: Settings
    abstract val offline: Offline
    /** The player on this device. The screens use [player], which can be another device's. */
    abstract val own: PlayerConnection
    /** Null when it can't be changed. */
    abstract val volume: Volume?
    protected abstract val kind: String
    abstract val updates: Updates
    /** Songs you've played, kept for a while. */
    abstract val cachedBytes: Long
    abstract fun clearCache()
    /** Null where they can't be shown. */
    open val moving: MovingCovers? = null
    /** Whether something as large as a clip may be downloaded right now. */
    open fun mayLoadClips(): Boolean = true
    /** Reads the start of a song for its tags, without playing it. */
    protected abstract suspend fun tagsOf(song: Song): ReadTags?
    /** Covers are often huge scans; this makes them as large as the player shows them. Null if it isn't a picture. */
    protected abstract fun shrink(picture: ByteArray): ByteArray?
    protected abstract fun online(): Boolean

    val torbox: TorBox = TorBox(http, services.torbox) { settings.prefs.value?.token }
    protected val links = Links(torbox)
    private val covers = CoverSearch(http, services.covers)
    val appleMusic = AppleMusic(http, covers, services.apple)
    private var sharing: Job? = null
    /** One at a time: asking for another link drops the one before. */
    fun share(block: suspend () -> Unit) { sharing?.cancel(); sharing = scope.launch { block() } }
    val addons: Addons = Addons(http, File(files, "addons"), scope, keep = { offline.songs.value.keys + own.now.value.queue }, catalogue = covers)
    val liked = Liked(File(files, "liked.json"), scope)
    private val looksUp get() = settings.prefs.value?.findCovers == true
    val discovery = Discovery(File(files, "discover.json"), addons, { if (looksUp) covers.similar(it) else emptyList() })
    val artists = Artists(File(files, "artists"), covers, http, services.signatures)
    val newReleases = NewReleases(File(files, "releases.json"), artists)
    val brainz = ListenBrainz(http, services.brainz, File(files, "listens.json"), scope, appVersion) { settings.prefs.value?.brainzToken }
    val lyrics = LyricsFinder(File(files, "lyrics"), listOf(LrcLib(http, services.lyrics), Unison(http, services.unison)), off = { settings.prefs.value?.lyricsOff.orEmpty() }, more = { addons.lyrics() })
    /** Deletes music from TorBox, when you ask for it. */
    val fresh: StartFresh by lazy { StartFresh(scope, torbox, gone = { library.forget(it) }) }
    val airlock: Airlock = Airlock(File(files, "airlock.json"), scope, torbox, on = { settings.prefs.value?.airlock == true }, turnOff = { settings.setAirlock(false) })
    val corrections = Corrections(File(files, "corrections.json"), scope)
    val cleanUp = CleanUp(File(files, "cleanup.json"), covers)
    val library: MusicLibrary = MusicLibrary(File(files, "library"), torbox, scope, ::tagsOf, ::fetch, ::shrink,
        saved = { offline.songs.value.filterValues { it.done }.keys },
        listed = { airlock.look(it) },
        lookup = { artist, title, single -> if (looksUp) covers.find(artist, title, single) else null },
        identify = { artist, title -> if (looksUp) covers.albumsOf(artist, title) else emptyList() },
        fixes = { corrections.all.value }, picture = covers::picture)
    val playlists: Playlists = Playlists(File(files, "playlists.json"), scope, Spotify(http, services.spotify), { library.state.value.songs }) { query ->
        addons.installed.value.filter { it.on }.map { a -> scope.async { attempt { addons.search(a, query).songs } } }.awaitAll()
    }
    /** How loud songs are played, and the equalizer. */
    val sound: Sound by lazy { Sound(File(files, "loudness.json"), scope, settings, ::song) { own.now.value } }
    private val timer by lazy { SleepTimer(own, scope) }
    val automix: Automix by lazy { Automix(settings.prefs, scope, hear = ::hear) }
    /** Decodes a piece of a song, without playing it. */
    internal abstract suspend fun hear(piece: Piece): FloatArray?
    val crossfade: Crossfade by lazy { Crossfade(settings.prefs, { timer.at }, ::song, automix) { library.state.value.album(it)?.songs.orEmpty() } }
    val history = History(File(files, "history"), scope, { settings.prefs.value?.history == true })
    /** What the listening history is made into: playlists that fill themselves, and the [year] to look back on now, if any. */
    class Made(val lists: Map<Smart, List<SmartSong>>, val year: Int?)
    /** Worked out while something shows it, and null until then. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val made: StateFlow<Made?> by lazy {
        combine(history.pages, library.state.distinctUntilChangedBy { it.albums }, addons.installed, offline.songs.map { all -> all.filterValues { it.done }.keys }.distinctUntilChanged()) { pages, music, installed, saved ->
            { Made(SmartPlaylists.fill(pages, music, Liked.whereabouts(music.songs, installed, saved), System.currentTimeMillis()), Recap.offered(LocalDate.now(), Recap.years(pages))) }
        }.mapLatest { fill -> delay(100); fill() }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)
    }
    val ai = OpenRouter(http, services.ai)
    val sync: MusicSync by lazy { MusicSync(http, File(files, "sync.json"), scope, "$deviceName · MB Music".take(40), listOf(SyncedLikes(liked), SyncedPlaylists(playlists), SyncedAddons(addons), SyncedHistory(history), SyncedCorrections(corrections), SyncedSettings(settings))) }

    /** Has the chosen model make a playlist. Its songs are then looked for like imported ones. */
    suspend fun makePlaylist(ask: String, mineOnly: Boolean): String {
        val state = library.state.value
        val request = PlaylistIdeas.request(ask, state.albums, settings.prefs.value?.recent.orEmpty().mapNotNull(state::album), liked.songs.value)
        return playlists.create(PlaylistIdeas.parse(ask(PlaylistIdeas.system(mineOnly), request, PlaylistIdeas.schema)), ask.trim(), mineOnly)
    }

    /** Asks every addon that's on, at once. One that doesn't answer is left out. */
    internal suspend fun askAddons(query: String) = coroutineScope { addons.installed.value.filter { it.on }.map { a -> async { attempt { addons.search(a, query) }.getOrNull() } }.awaitAll().filterNotNull() }

    /** The same recording in one of the addons, or null when none of them surely has it. */
    suspend fun findSong(top: TopSong): Song? = Matching.judge(top.title, listOf(top.artist), top.durationMs, askAddons(Matching.query(top.title, listOf(top.artist))).flatMap { it.songs }, easy = top.durationMs == 0L).sure

    suspend fun findAlbum(release: Release): AddonAlbum? {
        val key = nameKey(release.title, release.artist)
        return askAddons("${release.artist} ${release.title}").flatMap { it.albums }.filter { it.kind == "album" && nameKey(it.title, it.artist) == key }.let { all -> all.firstOrNull { it.year == release.year } ?: all.firstOrNull() }
    }

    /** The music of a film or show, from your library, your addons and the public catalogue. */
    suspend fun soundtracks(film: Film): List<Soundtrack> = coroutineScope {
        val named = if (looksUp) listOf("soundtrack", "original").map { async { attempt { covers.albumsNamed("${film.title} $it") } } } else emptyList()
        val there = async { askAddons("${film.title} soundtrack").flatMap { it.albums } }
        val known = named.awaitAll(); val found = Soundtracks.merged(film, library.state.value.albums, there.await(), known.flatMap { it.getOrNull().orEmpty() })
        if (found.isEmpty()) known.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { throw it }
        found
    }
    /** The film or show another app asked the music of, until its page is open. */
    val film = MutableStateFlow<Film?>(null)
    private val films = LinkedHashSet<Film>()
    fun remember(film: Film) { films += film }
    /** What [album] is the soundtrack of, or null. */
    fun filmOf(album: String): Film? = films.filter { Soundtracks.isOf(it, album) }.maxByOrNull { it.title.length } ?: Soundtracks.filmOf(album)?.let { Film(it, show = false) }

    /** A link or torrent file that another app opened or shared, waiting to be added. */
    val incoming = MutableStateFlow<Addition?>(null)
    val endless: Endless by lazy { Endless(own.now, settings.prefs.map { it?.endless == true }, { library.state.value }, ::song,
        related = { if (looksUp) covers.mix(it) else emptyList() },
        search = { if (settings.prefs.value?.endlessAddons == true && addons.installed.value.any { it.on }) ::findSong else null },
        reachable = ::reachable,
        add = { song, queue -> addons.remember(listOf(song)); own.extend(song.id, queue) },
        ideas = { if (settings.prefs.value?.endlessAi == true && aiReady) nextSongs(it) else null }) }

    /** There's a key and a model to ask. */
    val aiReady get() = settings.prefs.value.let { it?.aiKey != null && it.aiModel != null }
    private suspend fun ask(system: String, request: String, schema: JsonObject): String {
        val prefs = settings.prefs.value
        return ai.ask(prefs?.aiKey ?: throw AiException("Add your OpenRouter key first."), prefs.aiModel ?: throw AiException("Choose a model first."), system, request, schema)
    }
    private suspend fun nextSongs(taste: Taste): List<TopSong> {
        // Without addons there's only your own music to choose from.
        val mine = settings.prefs.value?.endlessAddons != true || addons.installed.value.none { it.on }
        val request = withContext(Dispatchers.Default) { QueueIdeas.next(taste, liked.songs.value, library.state.value.albums, mine) }
        return PlaylistIdeas.parse(ask(QueueIdeas.nextSystem(mine), request, PlaylistIdeas.schema)).songs.map { (title, artist) -> TopSong(title, artist, "", 0, null) }
    }

    /** The model is putting the queue in order. */
    val mixing = MutableStateFlow(false)
    /** Has the model put what's still to come in an order that flows. */
    suspend fun mixQueue() {
        val n = player.now.value
        val next = n.coming.take(QueueIdeas.MOST).mapNotNull { song(n.queue[it]) }
        if (next.size < LEAST_TO_MIX) throw AiException("There's too little left in the queue to mix.")
        if (!mixing.compareAndSet(false, true)) return
        try {
            val wanted = QueueIdeas.readOrder(ask(QueueIdeas.orderSystem, QueueIdeas.order(n.songId?.let(::song), next), QueueIdeas.orderSchema), next.size).map { next[it].id }
            // Something else may play by now.
            val there = player.now.value.queue.toHashSet()
            if (wanted.count { it in there } * 2 < wanted.size) throw AiException("The queue changed in the meantime.")
            player.arrange(wanted)
        } finally { mixing.value = false }
    }
    private var autoMixing: Job? = null
    /** Something was put on. An album that plays from beginning to end is in the right order already. */
    private fun mixAlong() {
        autoMixing?.cancel()
        if (settings.prefs.value?.autoMix != true || !aiReady) return
        autoMixing = scope.launch {
            delay(1_500)
            val n = own.now.value; val songs = n.queue.map(::song)
            if (n.coming.size >= LEAST_TO_MIX && (n.shuffle || songs.distinctBy { it?.albumId }.size > 1)) attempt { mixQueue() }
        }
    }
    /** Plays songs that go with this one. If it's playing already it goes on, and only what came after it makes way. */
    fun startRadio(song: Song) {
        addons.remember(listOf(song)); endless.radio.value = null
        if (own.now.value.songId == song.id) { own.only(); if (!own.now.value.wanted) own.toggle() } else own.play(listOf(song.id))
        own.repeat(Repeat.OFF)
        scope.launch {
            withTimeoutOrNull(10_000) { own.now.first { it.queue.firstOrNull() == song.id && it.added.containsAll(it.queue.drop(1)) } }?.let { endless.radio.value = Endless.Radio(song.id, it.number) }
        }
    }

    /** Why the current song isn't playing, in words for the screen. */
    val playbackError = MutableStateFlow<String?>(null)
    /** Ids of songs that were passed over because they aren't there any more. */
    val skipped = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** A song by its id, from the library or an addon. */
    fun song(id: String): Song? = library.state.value.songs[id] ?: addons.songs.value[id] ?: connect.songs.value[id]
    /** A song in TorBox can be played by its id alone. */
    protected fun known(id: String) = FileRef.parse(id) != null || song(id)?.fromAddon == true

    val connect: Connect by lazy { Connect(File(files, "connect.json"), scope, kind, own, timer, volume, playbackError, ::song, ::meet, refused = { sync.request(0) }, played = ::mixAlong, wire = { quiet -> Link(http, ::online, quiet) }) }
    val player: MusicPlayer get() = connect.player

    private val met = HashSet<String>()
    /** Songs another device put in the shared queue, which this one may not have heard of yet. */
    private fun meet(songs: List<Song>) {
        addons.remember(songs.filter { it.id !in addons.songs.value })
        // Added to TorBox a moment ago, elsewhere.
        val new = songs.filter { !it.fromAddon && it.id !in library.state.value.songs && met.add(it.id) }
        if (new.isNotEmpty()) scope.launch { library.refresh(quiet = true) }
    }

    /** Done once everything is read from storage. */
    lateinit var starting: Job private set
    /** What was kept on this device has been read, which is before anything is asked of the network. */
    val loaded = CompletableDeferred<Unit>()

    protected fun start(connectPlayer: Boolean) {
        scope.launch { endless.run() }
        scope.launch { history.listen(own.now, ::song, heard = { brainz.heard(it) }) }
        scope.launch { brainz.follow(own.now, ::song) }
        scope.launch { corrections.all.drop(1).collect { library.correct() } }
        // On its own, so the queue never has to wait for the settings.
        scope.launch { if (settings.prefs.filterNotNull().first().brainzToken != null) brainz.load() }
        // Also when it was removed on another device.
        scope.launch { settings.prefs.filterNotNull().map { it.brainzToken }.distinctUntilChanged().collect { if (it == null) brainz.forget() } }
        // Addons that save what you play into TorBox take a moment to do it.
        scope.launch {
            addons.opened.conflate().collect {
                for (wait in listOf(20_000L, 60_000L)) { delay(wait); if (settings.prefs.value?.airlock == true) library.refresh(quiet = true) }
            }
        }
        starting = scope.launch {
            // Each on its own: what one of them can't read mustn't keep the others from being there.
            suspend fun read(what: suspend () -> Unit) { attempt { what() }.onFailure { System.err.println("While starting: ${it.stackTraceToString()}") } }
            read { sound.load() }
            read { liked.load() }
            read { corrections.load() }
            // Before the library, as Home shows both together.
            read { playlists.read() }
            read { library.load() }
            read { addons.load() }
            read { discovery.load() }
            read { offline.load() }
            read { playlists.look() }
            read { history.load() }
            read { newReleases.load() }
            read { airlock.load() }
            loaded.complete(Unit)
            sync.start(merge(liked.stars, playlists.all, addons.installed, history.pages, corrections.all, settings.changes), startOver = liked.unreadable || playlists.unreadable || addons.unreadable || history.unreadable || corrections.unreadable)
            if (connectPlayer) own.connect()
            connect.start(combine(sync.account, settings.prefs) { a, p -> a.takeIf { p?.token != null } })
            if (settings.prefs.first { it != null }?.token != null) library.refresh()
        }
    }

    suspend fun keepInAirlock(on: Boolean) {
        airlock.forget()
        settings.setAirlock(on)
        if (on) library.refresh(quiet = true)
    }

    suspend fun signIn(token: String) {
        // Not in the caller's hands: the page that asks closes as soon as there's a token, and would take the rest with it.
        scope.launch {
            settings.setToken(token)
            settings.prefs.first { it?.token == token }
            library.refresh()
        }.join()
    }

    suspend fun signOut() {
        connect.stop()
        own.stop()
        offline.removeAll()
        settings.setToken(null)
        fresh.stop()
        links.clear()
        library.clear()
        airlock.forget()
        discovery.clear()
        newReleases.clear()
        cleanUp.clear()
        sound.clear()
        withContext(Dispatchers.IO) { clearCache() }
    }

    /** Looks for albums by the artists you've played or starred lately. */
    suspend fun discover(force: Boolean = false) {
        val state = library.state.value
        val taste = settings.prefs.value?.recent.orEmpty().mapNotNull { state.album(it)?.artist } + addons.songs.value.values.reversed().mapNotNull { it.artist } +
            liked.songs.value.mapNotNull { it.artist } + state.albums.mapNotNull { it.artist }
        discovery.refresh(state.albums, taste.asSequence().filter { !it.startsWith("Various", ignoreCase = true) }.distinctBy(CoverSearch::plain).take(10).toList(), force)
    }

    /** Looks for new releases by the artists you play most, starred, or have albums of. */
    suspend fun lookForReleases(goodForMs: Long? = null) {
        if (!looksUp) return
        val state = library.state.value; val pages = history.pages.value; val stars = liked.songs.value
        val who = withContext(Dispatchers.Default) {
            val albums = state.albums.filter { it.artist != null }.groupBy { CoverSearch.plain(it.artist!!) }
            (Listening.since(0, pages, state).artists.map { it.what } + stars.mapNotNull { it.artist?.let(::mainArtist) } + albums.values.sortedByDescending { it.size }.map { it.first().artist!! })
                .filter { !it.startsWith("Various", ignoreCase = true) }.distinctBy(CoverSearch::plain).take(NewReleases.MOST)
                .map { Followed(it, albums[CoverSearch.plain(it)].orEmpty().map { a -> a.title }) }
        }
        if (who.isNotEmpty()) if (goodForMs == null) newReleases.refresh(who) else newReleases.refresh(who, goodForMs)
    }

    /** Covers to choose from for something you're correcting. */
    suspend fun findPictures(artist: String, title: String, single: Boolean) = covers.pictures(artist, title, single)

    /** Compares your albums with the songs they should have. */
    suspend fun lookForGaps() { if (looksUp) cleanUp.look(library.state.value.albums) }

    /**
     * Deletes one copy of an album from TorBox, after looking at what's in its downloads right now. Stars and
     * playlists go on with [instead]. Returns why it was left alone, or null when it's gone.
     */
    suspend fun removeCopy(album: Album, instead: Album): String? {
        CleanUp.inTheWay(album, library.state.value.albums, library.inTorBox())?.let { return it }
        if (CleanUp.downloadsOf(album).any { it in CleanUp.downloadsOf(instead) }) return "Both copies are in the same download, so removing one would remove the other too."
        val places = album.songs.mapNotNull { s -> instead.songs.firstOrNull { sameTitle(it.title, s.title) }?.let { s.id to it } }.toMap()
        library.remove(album)
        liked.replace(places); playlists.replace(places)
        offline.remove(album.songs.map { it.id }.filter { it in offline.songs.value })
        return null
    }

    fun download(songs: List<Song>) {
        // An addon's songs are only known from its answers, so what they're called is kept too.
        addons.remember(songs)
        offline.download(songs.map { it.id })
    }

    private suspend fun fetch(ref: FileRef): ByteArray = runInterruptible(Dispatchers.IO) {
        http.newCall(Request.Builder().url(links.get(ref)).build()).execute().use {
            if (!it.isSuccessful) { links.forget(ref); throw TorBoxException("Couldn't load the cover", it.code) }
            it.body.bytes()
        }
    }

    /** Songs that were kept in a list, as they're known now, without those that can't be played. */
    fun asNow(kept: List<Song>): List<Song> {
        val now = Liked.whereabouts(library.state.value.songs, addons.installed.value, offline.songs.value.filterValues { it.done }.keys)
        return kept.map(now).filter { it.second }.map { it.first }.distinctBy { it.id }
    }

    /** Without a connection only the downloaded songs can play, so the rest are left out. */
    fun playable(songs: List<Song>): List<Song> = reachable(songs).ifEmpty { songs }

    private fun reachable(songs: List<Song>): List<Song> {
        if (online()) return songs
        val saved = offline.songs.value
        return songs.filter { saved[it.id]?.done == true }
    }

    protected companion object {
        const val CACHE_BYTES = 2L * 1024 * 1024 * 1024
        const val COVER_PX = 1000
    }
}

/** With fewer songs to come, there's nothing to put in order. */
private const val LEAST_TO_MIX = 3
