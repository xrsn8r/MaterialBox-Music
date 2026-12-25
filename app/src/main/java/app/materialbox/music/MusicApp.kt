package app.materialbox.music

import kotlinx.coroutines.flow.merge
import app.materialbox.music.sync.SyncedSettings
import app.materialbox.music.sync.SyncedPlaylists
import app.materialbox.music.sync.SyncedLikes
import app.materialbox.music.sync.SyncedAddons
import app.materialbox.music.sync.MusicSync
import android.os.Build
import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.inspector.MetadataRetriever
import app.materialbox.music.data.Addition
import app.materialbox.music.data.Addons
import app.materialbox.music.data.AiException
import app.materialbox.music.data.Airlock
import app.materialbox.music.data.OpenRouter
import app.materialbox.music.data.PlaylistIdeas
import app.materialbox.music.data.CoverSearch
import app.materialbox.music.data.Discovery
import app.materialbox.music.data.FileRef
import app.materialbox.music.data.Liked
import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.Artists
import app.materialbox.music.data.LrcLib
import app.materialbox.music.data.Matching
import app.materialbox.music.data.Release
import app.materialbox.music.data.TopSong
import app.materialbox.music.data.nameKey
import kotlinx.coroutines.coroutineScope
import app.materialbox.music.data.Endless
import app.materialbox.music.data.LyricsFinder
import app.materialbox.music.data.Unison
import app.materialbox.music.data.MusicLibrary
import app.materialbox.music.data.Playlists
import app.materialbox.music.data.Spotify
import app.materialbox.music.data.ReadTags
import app.materialbox.music.data.Settings
import app.materialbox.music.data.Song
import app.materialbox.music.data.TorBox
import app.materialbox.music.data.TorBoxException
import app.materialbox.music.player.AddonSource
import app.materialbox.music.player.Links
import app.materialbox.music.player.Offline
import app.materialbox.music.player.PlayerConnection
import app.materialbox.music.player.TorBoxSource
import app.materialbox.music.player.lastingUri
import app.materialbox.music.player.readTags
import app.materialbox.music.player.songUri
import app.materialbox.music.update.Updates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import app.materialbox.music.data.attempt
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

open class MusicApp : Application() {
    open val container by lazy { AppContainer(this) }
}

/** Everything the app is made of, created once. */
@OptIn(UnstableApi::class)
class AppContainer(private val app: Application, torboxUrl: String = "https://api.torbox.app/v1/api", connectPlayer: Boolean = true, coverUrl: String = "https://api.deezer.com", lyricsUrl: String = "https://lrclib.net/api", unisonUrl: String = "https://unison.boidu.dev", signatureUrl: String = "https://artistsignature.velixir.run", spotifyUrl: String = "https://open.spotify.com", aiUrl: String = "https://openrouter.ai/api/v1") {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    val settings = Settings(app, scope)
    val torbox = TorBox(http, torboxUrl) { settings.prefs.value?.token }
    private val links = Links(torbox)

    private val database by lazy { StandaloneDatabaseProvider(app) }

    /** Songs you've played stay on the phone, up to this much, so hearing one again costs no data. */
    private val cache by lazy { SimpleCache(File(app.cacheDir, "audio"), LeastRecentlyUsedCacheEvictor(CACHE_BYTES), database) }
    val cachedBytes: Long get() = cache.cacheSpace
    fun clearCache() { cache.keys.toList().forEach(cache::removeResource) }

    private fun streaming() = CacheDataSource.Factory().setCache(cache)
        .setUpstreamDataSourceFactory(TorBoxSource.Factory(OkHttpDataSource.Factory(http), links))
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    private fun online(torbox: DataSource.Factory) = AddonSource.Factory(OkHttpDataSource.Factory(http), torbox, addons)

    /** Downloads use what was already streamed, but don't push other songs out of that cache. */
    val offline: Offline = Offline(app, database, File(app.filesDir, "offline"), DataSource.Factory { online(streaming().setCacheWriteDataSinkFactory(null)).createDataSource() }, scope, settings.prefs.filterNotNull().map { it.wifiOnly })

    val addons: Addons = Addons(http, File(app.filesDir, "addons"), scope, keep = { offline.songs.value.keys })

    /** Where songs play from: downloaded, played before, TorBox, or the addon they came from. */
    val audio: DataSource.Factory by lazy { offline.over(online(streaming())) }

    val liked = Liked(File(app.filesDir, "liked.json"), scope)
    private val covers = CoverSearch(http, coverUrl)
    val discovery = Discovery(File(app.filesDir, "discover.json"), addons, { if (settings.prefs.value?.findCovers == true) covers.similar(it) else emptyList() })
    val artists = Artists(File(app.filesDir, "artists"), covers, http, signatureUrl)
    val lyrics = LyricsFinder(File(app.filesDir, "lyrics"), listOf(LrcLib(http, lyricsUrl), Unison(http, unisonUrl)), off = { settings.prefs.value?.lyricsOff.orEmpty() })
    val airlock = Airlock(File(app.filesDir, "airlock.json"), scope, torbox, on = { settings.prefs.value?.airlock == true }, turnOff = { settings.setAirlock(false) })
    val library = MusicLibrary(File(app.filesDir, "library"), torbox, scope, ::tagsOf, ::fetch, ::shrink,
        saved = { offline.songs.value.filterValues { it.done }.keys },
        listed = { airlock.look(it) },
        lookup = { artist, title, single -> if (settings.prefs.value?.findCovers == true) covers.find(artist, title, single) else null },
        identify = { artist, title -> if (settings.prefs.value?.findCovers == true) covers.albumsOf(artist, title) else emptyList() })
    val playlists = Playlists(File(app.filesDir, "playlists.json"), scope, Spotify(http, spotifyUrl), { library.state.value.songs }) { query ->
        addons.installed.value.filter { it.on }.map { a -> scope.async { attempt { addons.search(a, query).songs } } }.awaitAll()
    }
    val ai = OpenRouter(http, aiUrl)

    val sync = MusicSync(http, File(app.filesDir, "sync.json"), scope, "${Build.MODEL} · MB Music".take(40), listOf(SyncedLikes(liked), SyncedPlaylists(playlists), SyncedAddons(addons), SyncedSettings(settings)))

    /** Has the chosen model make a playlist. Its songs are then looked for like imported ones. */
    suspend fun makePlaylist(ask: String, mineOnly: Boolean): String {
        val prefs = settings.prefs.value
        val key = prefs?.aiKey ?: throw AiException("Add your OpenRouter key first.")
        val model = prefs.aiModel ?: throw AiException("Choose a model first.")
        val state = library.state.value
        val request = PlaylistIdeas.request(ask, state.albums, prefs.recent.mapNotNull(state::album), liked.songs.value)
        return playlists.create(PlaylistIdeas.parse(ai.ask(key, model, PlaylistIdeas.system(mineOnly), request, PlaylistIdeas.schema)), ask.trim(), mineOnly)
    }

    /** Asks every addon that's on, at once. One that doesn't answer is left out. */
    private suspend fun askAddons(query: String) = coroutineScope { addons.installed.value.filter { it.on }.map { a -> async { attempt { addons.search(a, query) }.getOrNull() } }.awaitAll().filterNotNull() }

    /** The same recording in one of the addons, or null when none of them surely has it. */
    suspend fun findSong(top: TopSong): Song? = Matching.judge(top.title, listOf(top.artist), top.durationMs, askAddons(Matching.query(top.title, listOf(top.artist))).flatMap { it.songs }).sure

    suspend fun findAlbum(release: Release): AddonAlbum? {
        val key = nameKey(release.title, release.artist)
        return askAddons("${release.artist} ${release.title}").flatMap { it.albums }.filter { it.kind == "album" && nameKey(it.title, it.artist) == key }.let { all -> all.firstOrNull { it.year == release.year } ?: all.firstOrNull() }
    }

    /** A link or torrent file that another app opened or shared, waiting to be added. */
    val incoming = MutableStateFlow<Addition?>(null)
    val player = PlayerConnection(app, scope, File(app.filesDir, "queue.json"))
    val endless = Endless(player.now, settings.prefs.map { it?.endless == true }, { library.state.value }, { library.state.value.songs[it] ?: addons.songs.value[it] },
        related = { if (settings.prefs.value?.findCovers == true) covers.mix(it) else emptyList() },
        search = { if (settings.prefs.value?.endlessAddons == true && addons.installed.value.any { it.on }) ::findSong else null },
        reachable = ::reachable,
        add = { song, queue -> addons.remember(listOf(song)); player.extend(song.id, queue) })
    val updates = Updates(app, http, scope)
    /** Why the current song isn't playing, in words for the screen. */
    val playbackError = MutableStateFlow<String?>(null)

    init {
        scope.launch { endless.run() }
        // Addons that save what you play into TorBox take a moment to do it.
        scope.launch {
            addons.opened.conflate().collect {
                for (wait in listOf(20_000L, 60_000L)) { delay(wait); if (settings.prefs.value?.airlock == true) library.refresh(quiet = true) }
            }
        }
        scope.launch {
            liked.load()
            library.load()
            addons.load()
            discovery.load()
            offline.load()
            playlists.load()
            airlock.load()
            sync.start(merge(liked.stars, playlists.all, addons.installed, settings.changes), startOver = liked.unreadable || playlists.unreadable || addons.unreadable)
            if (connectPlayer) player.connect()
            if (settings.prefs.first { it != null }?.token != null) library.refresh()
        }
    }

    suspend fun keepInAirlock(on: Boolean) {
        airlock.forget()
        settings.setAirlock(on)
        if (on) library.refresh(quiet = true)
    }

    suspend fun signIn(token: String) {
        settings.setToken(token)
        settings.prefs.first { it?.token == token }
        library.refresh()
    }

    suspend fun signOut() {
        player.stop()
        offline.removeAll()
        settings.setToken(null)
        links.clear()
        library.clear()
        airlock.forget()
        discovery.clear()
        kotlinx.coroutines.withContext(Dispatchers.IO) { clearCache() }
    }

    /** Looks for albums by the artists you've played or starred lately. */
    suspend fun discover(force: Boolean = false) {
        val state = library.state.value
        val taste = settings.prefs.value?.recent.orEmpty().mapNotNull { state.album(it)?.artist } + addons.songs.value.values.reversed().mapNotNull { it.artist } +
            liked.songs.value.mapNotNull { it.artist } + state.albums.mapNotNull { it.artist }
        discovery.refresh(state.albums, taste.asSequence().filter { !it.startsWith("Various", ignoreCase = true) }.distinctBy(CoverSearch::plain).take(10).toList(), force)
    }

    fun download(songs: List<Song>) {
        // An addon's songs are only known from its answers, so what they're called is kept too.
        addons.remember(songs)
        offline.download(songs.map { it.id })
    }

    fun mediaItem(id: String): MediaItem? {
        val song = library.state.value.songs[id] ?: addons.songs.value[id]
        if (FileRef.parse(id) == null && song?.fromAddon != true) return null
        val cover = song?.let { library.coverFile(MusicLibrary.coverKey(it)) }?.takeIf { it.exists() }
        return MediaItem.Builder().setMediaId(id).setUri(lastingUri(id)).setMediaMetadata(
            MediaMetadata.Builder().setTitle(song?.title).setArtist(song?.artist).setAlbumTitle(song?.album)
                .setArtworkUri(cover?.toUri() ?: song?.coverUrl?.toUri()).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).setIsPlayable(true).setIsBrowsable(false).build(),
        ).build()
    }

    /** Reads the start of a song for its tags, without playing it. */
    private suspend fun tagsOf(song: Song): ReadTags? = runInterruptible(Dispatchers.IO) {
        MetadataRetriever.Builder(app, MediaItem.fromUri(songUri(song.id))).setMediaSourceFactory(DefaultMediaSourceFactory(audio)).build().use { r ->
            val groups = r.retrieveTrackGroups().get(40, TimeUnit.SECONDS)
            val found = (0 until groups.length).flatMap { g -> (0 until groups[g].length).mapNotNull { groups[g].getFormat(it).metadata } }
            readTags(found, r.retrieveDurationUs().get(10, TimeUnit.SECONDS) / 1000)
        }
    }

    private suspend fun fetch(ref: FileRef): ByteArray = runInterruptible(Dispatchers.IO) {
        http.newCall(Request.Builder().url(links.get(ref)).build()).execute().use {
            if (!it.isSuccessful) { links.forget(ref); throw TorBoxException("Couldn't load the cover", it.code) }
            it.body.bytes()
        }
    }

    suspend fun readTorrent(context: Context, uri: Uri): Addition.Torrent? = runInterruptible(Dispatchers.IO) {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
            val out = ByteArrayOutputStream(); val part = ByteArray(64 * 1024)
            while (out.size() < Addition.MAX_TORRENT) { val n = stream.read(part); if (n < 0) break; out.write(part, 0, n) }
            out.toByteArray()
        } ?: return@runInterruptible null
        if (Addition.isTorrent(bytes)) Addition.Torrent(name ?: "Torrent file", bytes) else null
    }

    /** Without a connection only the downloaded songs can play, so the rest are left out. */
    fun playable(songs: List<Song>): List<Song> = reachable(songs).ifEmpty { songs }

    private fun reachable(songs: List<Song>): List<Song> {
        val network = app.getSystemService(ConnectivityManager::class.java)
        if (network.getNetworkCapabilities(network.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true) return songs
        val saved = offline.songs.value
        return songs.filter { saved[it.id]?.done == true }
    }

    /** Covers are often huge scans; [COVER_PX] is as large as the player shows them. */
    private fun shrink(picture: ByteArray): ByteArray? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(picture, 0, picture.size, size)
        if (size.outWidth <= 0) return null
        val options = BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit((minOf(size.outWidth, size.outHeight) / COVER_PX).coerceAtLeast(1)) }
        val bitmap = BitmapFactory.decodeByteArray(picture, 0, picture.size, options) ?: return null
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        return out.toByteArray()
    }

    private companion object {
        const val CACHE_BYTES = 2L * 1024 * 1024 * 1024
        const val COVER_PX = 1000
    }
}
