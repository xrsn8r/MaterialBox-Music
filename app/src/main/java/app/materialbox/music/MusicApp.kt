package app.materialbox.music

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import app.materialbox.music.data.FileRef
import app.materialbox.music.data.MusicLibrary
import app.materialbox.music.data.ReadTags
import app.materialbox.music.data.Settings
import app.materialbox.music.data.Song
import app.materialbox.music.data.TorBox
import app.materialbox.music.data.TorBoxException
import app.materialbox.music.player.Links
import app.materialbox.music.player.PlayerConnection
import app.materialbox.music.player.TorBoxSource
import app.materialbox.music.player.readTags
import app.materialbox.music.player.songUri
import app.materialbox.music.update.Updates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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
class AppContainer(private val app: Application, torboxUrl: String = "https://api.torbox.app/v1/api", connectPlayer: Boolean = true) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    val settings = Settings(app, scope)
    val torbox = TorBox(http, torboxUrl) { settings.prefs.value?.token }
    private val links = Links(torbox)

    /** Songs you've played stay on the phone, up to this much, so hearing one again costs no data. */
    private val cache by lazy { SimpleCache(File(app.cacheDir, "audio"), LeastRecentlyUsedCacheEvictor(CACHE_BYTES), StandaloneDatabaseProvider(app)) }
    val cachedBytes: Long get() = cache.cacheSpace
    fun clearCache() { cache.keys.toList().forEach(cache::removeResource) }

    val audio: DataSource.Factory by lazy {
        CacheDataSource.Factory().setCache(cache)
            .setUpstreamDataSourceFactory(TorBoxSource.Factory(OkHttpDataSource.Factory(http), links))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    val library = MusicLibrary(File(app.filesDir, "library"), torbox, scope, ::tagsOf, ::fetch, ::shrink)
    val player = PlayerConnection(app, scope, File(app.filesDir, "queue.json"))
    val updates = Updates(app, http, scope)
    /** Why the current song isn't playing, in words for the screen. */
    val playbackError = MutableStateFlow<String?>(null)

    init {
        scope.launch {
            library.load()
            if (connectPlayer) player.connect()
            if (settings.prefs.first { it != null }?.token != null) library.refresh()
        }
    }

    suspend fun signIn(token: String) {
        settings.setToken(token)
        settings.prefs.first { it?.token == token }
        library.refresh()
    }

    suspend fun signOut() {
        player.stop()
        settings.setToken(null)
        links.clear()
        library.clear()
        kotlinx.coroutines.withContext(Dispatchers.IO) { clearCache() }
    }

    fun mediaItem(id: String): MediaItem? {
        if (FileRef.parse(id) == null) return null
        val song = library.state.value.songs[id]
        val cover = song?.let { library.coverFile(it.albumId) }?.takeIf { it.exists() }
        return MediaItem.Builder().setMediaId(id).setUri(songUri(id)).setMediaMetadata(
            MediaMetadata.Builder().setTitle(song?.title).setArtist(song?.artist).setAlbumTitle(song?.album)
                .setArtworkUri(cover?.toUri()).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).setIsPlayable(true).setIsBrowsable(false).build(),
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
