package app.materialbox.music.player

import android.app.Application
import app.materialbox.music.data.Addons
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.DataSpec
import android.net.Uri
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.DatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import app.materialbox.music.MainActivity
import app.materialbox.music.MusicApp
import app.materialbox.music.R
import app.materialbox.music.data.attempt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/**
 * Songs downloaded to the phone. They're kept apart from the songs you happened to play, under the
 * same lasting address, and stay until removed here.
 */
@OptIn(UnstableApi::class)
class Offline(private val app: Application, database: DatabaseProvider, dir: File, upstream: DataSource.Factory, private val scope: CoroutineScope, wifiOnly: Flow<Boolean>) {
    private val cache by lazy { SimpleCache(dir, NoOpCacheEvictor(), database) }
    private val _songs = MutableStateFlow<Map<String, Saved>>(emptyMap())
    val songs: StateFlow<Map<String, Saved>> = _songs
    val bytes: Long get() = cache.cacheSpace

    val manager by lazy {
        DownloadManager(app, database, cache, upstream, Executors.newFixedThreadPool(2)).apply {
            maxParallelDownloads = 2
            addListener(object : DownloadManager.Listener {
                override fun onDownloadChanged(manager: DownloadManager, download: Download, error: Exception?) { show(download); watch() }
                override fun onDownloadRemoved(manager: DownloadManager, download: Download) = _songs.update { it - download.request.id }
            })
        }
    }

    init {
        scope.launch { wifiOnly.distinctUntilChanged().collect { manager.requirements = Requirements(if (it) Requirements.NETWORK_UNMETERED else Requirements.NETWORK) } }
    }

    /** Reads what's already here, and carries on with what wasn't finished. */
    suspend fun load() {
        val all = attempt {
            withContext(Dispatchers.IO) { manager.downloadIndex.getDownloads().use { c -> buildList { while (c.moveToNext()) add(c.download) } } }
        }.getOrDefault(emptyList())
        all.forEach(::show)
        if (all.any { !it.isTerminalState }) start()
    }

    fun download(ids: List<String>) {
        val wanted = ids.filter { _songs.value[it].let { s -> s == null || s.failed } }.ifEmpty { return }
        // What failed starts over: the file it was begun with may be the problem.
        val again = wanted.filter { it.startsWith(Addons.PREFIX) && it in _songs.value }
        _songs.update { it + wanted.associateWith { Saved(false) } }
        scope.launch {
            if (again.isNotEmpty()) withContext(Dispatchers.IO) { again.forEach { cache.removeResource(lastingUri(it).toString()) } }
            wanted.filter { it in _songs.value }.forEach { manager.addDownload(DownloadRequest.Builder(it, lastingUri(it)).build()) }
            start()
        }
    }

    fun remove(ids: List<String>) {
        _songs.update { it - ids.toSet() }
        ids.forEach(manager::removeDownload)
    }

    fun removeAll() { _songs.value = emptyMap(); manager.removeAllDownloads() }

    /** For tests of the screens, where nothing is really downloaded. */
    internal fun pretend(now: Map<String, Saved>) { _songs.value = now }

    private fun start() {
        manager.resumeDownloads()
        // Keeps going with the app in the background. Android may refuse if the app just left the screen; then it carries on next time.
        runCatching { DownloadService.start(app, OfflineService::class.java) }
    }

    private fun show(d: Download) {
        if (d.state == Download.STATE_REMOVING) return _songs.update { it - d.request.id }
        _songs.update { it + (d.request.id to Saved(d.state == Download.STATE_COMPLETED, (d.percentDownloaded / 100f).coerceIn(0f, 1f), d.state == Download.STATE_FAILED)) }
    }

    /** The manager reports changes of state but not progress, so that's looked up while something is loading. */
    private var watching: Job? = null
    private fun watch() {
        if (watching?.isActive == true) return
        watching = scope.launch {
            while (manager.currentDownloads.any { it.state == Download.STATE_DOWNLOADING }) {
                delay(1_000)
                if (_songs.subscriptionCount.value > 0) manager.currentDownloads.filter { it.state == Download.STATE_DOWNLOADING }.forEach(::show)
            }
        }
    }

    /** Puts the downloaded songs in front of [online]. */
    fun over(online: DataSource.Factory): DataSource.Factory {
        val cached = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(online).setCacheWriteDataSinkFactory(null)
        return DataSource.Factory { Whole(cached.createDataSource(), online.createDataSource()) }
    }

    /**
     * An addon's song is played from its download only when that's complete, and stays with what it began with: a download
     * can be another file than the one that's streamed, and the two mustn't be mixed.
     */
    private inner class Whole(private val cached: DataSource, private val online: DataSource) : DataSource {
        private var uri: Uri? = null
        private var from = cached
        override fun open(spec: DataSpec): Long {
            if (uri != spec.uri) { uri = spec.uri; from = if (spec.uri.scheme == "addon" && _songs.value[addonSong(spec.uri)]?.done != true) online else cached }
            return from.open(spec)
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int) = from.read(buffer, offset, length)
        override fun getUri() = from.uri
        override fun getResponseHeaders() = from.responseHeaders
        override fun close() = from.close()
        override fun addTransferListener(listener: TransferListener) { cached.addTransferListener(listener); online.addTransferListener(listener) }
    }
}

/** Shows that songs are being downloaded, and keeps that going in the background. */
@OptIn(UnstableApi::class)
class OfflineService : DownloadService(NOTIFICATION, DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL, "downloads", R.string.downloads, 0) {
    override fun getDownloadManager(): DownloadManager = (application as MusicApp).container.offline.manager
    /** Unfinished downloads carry on when the app is opened again. */
    override fun getScheduler() = null
    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification = notification(this, downloads, notMetRequirements)

    companion object {
        private const val NOTIFICATION = 2

        fun notification(context: Context, downloads: List<Download>, notMet: Int): Notification {
            val left = downloads.filter { it.state != Download.STATE_REMOVING }
            val loading = left.filter { it.state == Download.STATE_DOWNLOADING && it.percentDownloaded >= 0 }
            val title = when {
                left.isEmpty() -> "Removing downloads"
                notMet != 0 -> "Waiting for Wi-Fi"
                left.size == 1 -> "Downloading 1 song"
                else -> "Downloading ${left.size} songs"
            }
            return NotificationCompat.Builder(context, "downloads").setSmallIcon(R.drawable.ic_notification).setContentTitle(title)
                .setProgress(100, loading.map { it.percentDownloaded }.average().takeIf { !it.isNaN() }?.toInt() ?: 0, loading.isEmpty())
                .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                .setOngoing(true).setShowWhen(false).setOnlyAlertOnce(true).build()
        }
    }
}
