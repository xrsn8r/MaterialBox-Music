package app.materialbox.music

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.datastore.preferences.preferencesDataStore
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
import app.materialbox.common.Family
import app.materialbox.common.FamilyAccount
import app.materialbox.common.FamilyApp
import app.materialbox.common.FamilyMember
import app.materialbox.common.attempt
import app.materialbox.music.connect.Connect
import app.materialbox.music.data.Addition
import app.materialbox.music.data.Listening
import app.materialbox.music.data.MovingCovers
import app.materialbox.music.data.Quality
import app.materialbox.music.data.ReadTags
import app.materialbox.music.data.Settings
import app.materialbox.music.data.Song
import app.materialbox.music.player.AddonSource
import app.materialbox.music.player.MediaVolume
import app.materialbox.music.player.Offline
import app.materialbox.music.player.Piece
import app.materialbox.music.player.PlayerConnection
import app.materialbox.music.player.TorBoxSource
import app.materialbox.music.player.UsbSound
import app.materialbox.music.player.hear
import app.materialbox.music.player.lastingUri
import app.materialbox.music.player.readTags
import app.materialbox.music.player.songUri
import app.materialbox.music.update.Updates
import app.materialbox.music.widget.WidgetUpdater
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull

open class MusicApp : Application(), FamilyMember {
    open val container by lazy { AppContainer(this) }

    override val family: Family get() = container.family
    override suspend fun account(): FamilyAccount? {
        // Read from storage first when the app was only just started for this.
        val sync = withTimeoutOrNull(2_000) { container.sync.state.first { it.signedIn && it.profile != null } } ?: return null
        val me = sync.profile ?: return null
        return FamilyAccount(sync.server ?: return null, me.id, me.name, me.color, me.avatar, me.locked, aiKey() != null)
    }
    override suspend fun signInCode(): Pair<String, String> {
        val code = container.sync.offerCode()
        // This one also has to let the device in, as for every new one.
        container.scope.launch { attempt { container.sync.awaitTyped(code)?.let { container.sync.approve(code.code, it) } } }
        return code.server to code.code
    }
    override suspend fun aiKey(): String? = container.settings.prefs.filterNotNull().first().aiKey
    override suspend fun taste(): List<String> {
        // Read from storage first, as above.
        val pages = withTimeoutOrNull(3_000) { container.history.pages.first { it.isNotEmpty() } } ?: return emptyList()
        return Listening.taste(pages, container.library.state.value, System.currentTimeMillis())
    }
}

private val Context.store by preferencesDataStore("settings")

/** Everything the app is made of, created once. */
@OptIn(UnstableApi::class)
class AppContainer(private val app: Application, services: Services = Services(), connectPlayer: Boolean = true) : CoreContainer(app.filesDir, Build.MODEL, services) {
    override val settings = Settings(app.store, scope)
    private val database by lazy { StandaloneDatabaseProvider(app) }

    /** Songs you've played stay on the phone, up to this much, so hearing one again costs no data. */
    private val cache by lazy { SimpleCache(File(app.cacheDir, "audio"), LeastRecentlyUsedCacheEvictor(CACHE_BYTES), database) }
    override val cachedBytes: Long get() = cache.cacheSpace + moving.bytes
    override fun clearCache() { cache.keys.toList().forEach(cache::removeResource); moving.clear() }

    override val moving: MovingCovers = MovingCovers(http, File(app.cacheDir, "moving-covers")) { artist, album -> sync.movingCover(artist, album) }
    override fun mayLoadClips() = online() && (settings.prefs.value?.wifiOnly == false || !metered())

    private fun streaming() = CacheDataSource.Factory().setCache(cache)
        .setUpstreamDataSourceFactory(TorBoxSource.Factory(OkHttpDataSource.Factory(http), links))
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    private fun online(torbox: DataSource.Factory, saving: Boolean = false, quality: () -> Quality) = AddonSource.Factory(OkHttpDataSource.Factory(http), torbox, addons, saving, quality)
    private fun metered() = app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    /** Downloads use what was already streamed, but don't push other songs out of that cache. */
    override val offline: Offline = Offline(app, database, File(app.filesDir, "offline"), DataSource.Factory { online(streaming().setCacheWriteDataSinkFactory(null), saving = true) { settings.prefs.value?.downloadQuality ?: Quality.LOSSLESS }.createDataSource() }, scope, settings.prefs.filterNotNull().map { it.wifiOnly })

    /** Where songs play from: downloaded, played before, TorBox, or the addon they came from. */
    val audio: DataSource.Factory by lazy { offline.over(online(streaming()) { settings.prefs.value?.let { if (metered()) it.mobileQuality else it.quality } ?: Quality.LOSSLESS }) }
    val usb = UsbSound(app, scope, settings.prefs.map { it?.bitPerfect == true })
    override val own = PlayerConnection(app, scope, File(app.filesDir, "queue.json"), ::known, usb.playing)
    override val volume = MediaVolume(app).takeIf { !it.fixed }
    override val kind get() = Connect.PHONE
    override val updates = Updates(app, http, scope)
    val widget = WidgetUpdater(app, this)
    /** MaterialBox, on the same phone. */
    val family = Family(app, FamilyApp.MUSIC)

    /** For covers from addons, which the car asks for. */
    val web get() = http

    init { start(connectPlayer); if (connectPlayer) widget.start() }

    fun mediaItem(id: String): MediaItem? {
        if (!known(id)) return null
        val song = song(id)
        val cover = song?.let(library::savedCover)
        return MediaItem.Builder().setMediaId(id).setUri(lastingUri(id)).setMediaMetadata(
            MediaMetadata.Builder().setTitle(song?.title).setArtist(song?.artist).setAlbumTitle(song?.album)
                .setArtworkUri(cover?.toUri() ?: song?.coverUrl?.toUri()).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).setIsPlayable(true).setIsBrowsable(false).build(),
        ).build()
    }

    override suspend fun hear(piece: Piece): FloatArray? = mediaItem(piece.song)?.let { hear(app, audio, it, piece) }

    override suspend fun tagsOf(song: Song): ReadTags? = runInterruptible(Dispatchers.IO) {
        MetadataRetriever.Builder(app, MediaItem.fromUri(songUri(song.id))).setMediaSourceFactory(DefaultMediaSourceFactory(audio)).build().use { r ->
            val groups = r.retrieveTrackGroups().get(40, TimeUnit.SECONDS)
            val found = (0 until groups.length).flatMap { g -> (0 until groups[g].length).mapNotNull { groups[g].getFormat(it).metadata } }
            readTags(found, r.retrieveDurationUs().get(10, TimeUnit.SECONDS) / 1000)
        }
    }

    suspend fun readTorrent(context: Context, uri: Uri): Addition.Torrent? = runInterruptible(Dispatchers.IO) {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        context.contentResolver.openInputStream(uri)?.use { Addition.readTorrent(name ?: "Torrent file", it) }
    }

    override fun online(): Boolean {
        val network = app.getSystemService(ConnectivityManager::class.java)
        return network.getNetworkCapabilities(network.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    override fun shrink(picture: ByteArray): ByteArray? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(picture, 0, picture.size, size)
        if (size.outWidth <= 0) return null
        val options = BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit((minOf(size.outWidth, size.outHeight) / COVER_PX).coerceAtLeast(1)) }
        val bitmap = BitmapFactory.decodeByteArray(picture, 0, picture.size, options) ?: return null
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        return out.toByteArray()
    }
}
