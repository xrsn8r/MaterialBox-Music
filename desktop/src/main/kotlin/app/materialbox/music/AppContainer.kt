package app.materialbox.music

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.materialbox.common.attempt
import app.materialbox.common.writeWhole
import app.materialbox.music.connect.Connect
import app.materialbox.music.data.Addition
import app.materialbox.music.data.AddonException
import app.materialbox.music.data.MovingCovers
import app.materialbox.music.data.Quality
import app.materialbox.music.data.ReadTags
import app.materialbox.music.data.Settings
import app.materialbox.music.data.Song
import app.materialbox.music.data.TorBoxException
import app.materialbox.music.player.Offline
import app.materialbox.music.player.Piece
import app.materialbox.music.player.PlayerConnection
import app.materialbox.music.player.Refused
import app.materialbox.music.player.SongCache
import app.materialbox.music.player.SongServer
import app.materialbox.music.player.SongSource
import app.materialbox.music.player.TagReader
import app.materialbox.music.player.findMpv
import app.materialbox.music.player.gone
import app.materialbox.music.player.hear
import app.materialbox.music.player.isWindows
import app.materialbox.music.ui.shrunk
import app.materialbox.music.update.Updates
import java.io.File
import java.net.Inet6Address
import java.net.NetworkInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/** What's only about this PC. */
@Serializable
data class DeskPrefs(val volume: Int = 80, /** Where downloads go; null for the Music folder. */ val folder: String? = null, val width: Int = 1240, val height: Int = 800, val maximized: Boolean = false,
    /** Closing the window while music plays leaves it playing. */ val keepPlaying: Boolean = true, /** That was explained once. */ val toldAboutIcon: Boolean = false,
    /** Your library and what's playing, next to every page when the window is wide enough. */ val library: Boolean = true, val playing: Boolean = true,
    /** Where the mini player was last. */ val miniX: Int? = null, val miniY: Int? = null)

/** Everything the Windows app is made of, created once. */
class AppContainer(private val dir: File = home(), services: Services = Services(), connectPlayer: Boolean = true, playerOptions: List<String> = emptyList()) : CoreContainer(dir.apply { mkdirs() }, deviceName(), services) {
    override val settings = Settings(PreferenceDataStoreFactory.create(scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) { File(dir, "settings.preferences_pb") }, scope)

    private val deskFile = File(dir, "desktop.json")
    val desk = MutableStateFlow(runCatching { lenient.decodeFromString(DeskPrefs.serializer(), deskFile.readText()) }.getOrDefault(DeskPrefs()))
    val downloadFolder: File get() = desk.value.folder?.let(::File) ?: File(System.getProperty("user.home"), "Music/MB Music")

    private val source = SongSource(http, links, addons)
    private val cache = SongCache(File(dir, "audio"), CACHE_BYTES)
    override val cachedBytes: Long get() = cache.bytes
    override fun clearCache() = cache.clear()

    override val offline = Offline(File(dir, "offline.json"), { downloadFolder }, source, ::song, scope, played = { id, q -> server.played(id, q) }, quality = { settings.prefs.value?.downloadQuality ?: Quality.LOSSLESS }, addons = addons)
    internal val server: SongServer = SongServer(source, cache, offline::file, { settings.prefs.value?.quality ?: Quality.LOSSLESS }, addons::savedAs) { id -> if (id == own.now.value.songId) learn(id) }
    private val tags = TagReader(server::url)

    override val own: PlayerConnection = PlayerConnection(scope, File(dir, "queue.json"), server::url, ::song, sound, { crossfade }, desk.value.volume,
        // Its tags are read once it's all here, so nothing is loaded twice.
        onLoaded = { if (server.local(it) != null) learn(it) }, onTags = sound::learnTags,
        onProblem = { id, reason -> playbackError.value = if (reason == null) null else problem(id, reason) }, options = playerOptions,
        gone = { id -> server.problem(id)?.let(::gone) == true }, onSkipped = { skipped.tryEmit(it) },
        // Not music after all, or it broke off halfway: another addon may have it whole.
        another = { id, halfway -> ((halfway || server.problem(id) == null) && addons.giveUpOn(id)).also { if (it) server.forget(id) } })
    override val volume = own.loudness
    override val kind get() = Connect.DESKTOP
    override val updates = Updates(http, scope)
    @Volatile private var connected = true

    init {
        scope.launch(Dispatchers.IO) { while (true) { connected = hasNetwork(); delay(15_000) } }
        start(connectPlayer)
    }

    private fun problem(id: String?, reason: String): String {
        val why = id?.let(server::problem)
        return when {
            reason == PlayerConnection.MISSING -> reason
            why is Refused || why is AddonException || why is TorBoxException -> why.message!!
            why != null -> "Couldn't load this song. Check your connection."
            "unrecognized" in reason || "no audio" in reason -> "This PC can't play this file."
            else -> "This song stopped unexpectedly."
        }
    }

    private fun learn(id: String) { scope.launch { attempt { song(id)?.let { s -> tagsOf(s) } }.getOrNull()?.let { library.learn(id, it) } } }
    override suspend fun hear(piece: Piece): FloatArray? = runInterruptible(Dispatchers.IO) { hear(server.url(piece.song), piece) }
    override suspend fun tagsOf(song: Song): ReadTags? = runInterruptible(Dispatchers.IO) { tags.read(song.id) }

    // Clips are played by mpv too.
    override val moving: MovingCovers? = if (findMpv() == null) null else MovingCovers(http, File(dir, "moving-covers")) { artist, album -> sync.movingCover(artist, album) }

    override fun online() = connected

    override fun shrink(picture: ByteArray): ByteArray? {
        val image = runCatching { Image.makeFromEncoded(picture) }.getOrNull() ?: return null
        val scale = (COVER_PX.toFloat() / minOf(image.width, image.height)).coerceAtMost(1f)
        val w = (image.width * scale).toInt().coerceAtLeast(1); val h = (image.height * scale).toInt().coerceAtLeast(1)
        return Image.makeFromBitmap(image.shrunk(w, h)).encodeToData(EncodedImageFormat.JPEG, 90)?.bytes
    }

    suspend fun readTorrent(file: File): Addition.Torrent? = withContext(Dispatchers.IO) { file.inputStream().use { Addition.readTorrent(file.name, it) } }

    fun saveDesk(now: DeskPrefs) {
        if (now == desk.value) return
        desk.value = now
        runCatching { deskFile.writeWhole(Json.encodeToString(DeskPrefs.serializer(), now).toByteArray()) }
    }

    /** When the app closes. */
    fun close() {
        saveDesk(desk.value.copy(volume = own.volume.value))
        own.close(); tags.close(); server.close()
    }

    companion object {
        private val lenient = Json { ignoreUnknownKeys = true }

        /** Not next to the app itself, which Windows replaces with every update. */
        fun home(): File = System.getenv("MB_HOME")?.let(::File) ?: if (isWindows) File(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"), "app.materialbox.music") else File(System.getProperty("user.home"), ".local/share/app.materialbox.music")

        private fun deviceName() = System.getenv("COMPUTERNAME")?.lowercase()?.replaceFirstChar(Char::uppercase) ?: "PC"

        private fun hasNetwork() = runCatching {
            NetworkInterface.getNetworkInterfaces().asSequence().any { n -> n.isUp && !n.isLoopback && n.inetAddresses.asSequence().any { !it.isLinkLocalAddress && !(it is Inet6Address && it.isSiteLocalAddress) } }
        }.getOrDefault(true)
    }
}
