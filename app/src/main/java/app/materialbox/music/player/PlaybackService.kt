package app.materialbox.music.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.metadata.id3.InternalFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import app.materialbox.common.CarCallback
import app.materialbox.common.CarId
import app.materialbox.music.MainActivity
import app.materialbox.music.MusicApp
import app.materialbox.music.R
import app.materialbox.music.data.AddonException
import app.materialbox.music.data.Liked.Companion.isIn
import app.materialbox.music.data.ReadTags
import app.materialbox.music.data.Song
import app.materialbox.music.data.TorBoxException
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Plays in the background, with controls on the lock screen, headphones and watches. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    private var telling: Job? = null
    private var blending: Blending? = null
    private var usb: Job? = null
    private val container get() = (application as MusicApp).container

    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(DefaultMediaNotificationProvider(this).apply { setSmallIcon(R.drawable.ic_notification) })
        val blend = BlendProcessor()
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink =
                UsbSink(BlendProcessor.Sink(DefaultAudioSink.Builder(context).setAudioProcessorChain(SoundProcessor.Chain(container.sound, blend)).build(), blend), container.usb.sink(context), container.usb::letGo) { container.usb.wanted.value }
        }
        val player = ExoPlayer.Builder(this, renderers)
            // The usual limit is only about 20 seconds of a very big file. Two songs that are mixed need more.
            .setLoadControl(DefaultLoadControl.Builder().setTargetBufferBytes(BUFFER_BYTES).build())
            .setMediaSourceFactory(DefaultMediaSourceFactory(container.audio).setLoadErrorHandlingPolicy(object : DefaultLoadErrorHandlingPolicy() {
                // Asking again for a song that's gone only takes time.
                override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo) = if (gone(info.exception)) C.TIME_UNSET else super.getRetryDelayMsFor(info)
            }))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        // The next song gets ready while this one plays, because an addon can take a while to find it.
        player.preloadConfiguration = ExoPlayer.PreloadConfiguration(NEXT_US)
        // Both ways of playing want the file decoded differently, so the song is picked up again where it was.
        usb = container.scope.launch { container.usb.wanted.drop(1).collect { if (player.playbackState != Player.STATE_IDLE) { player.stop(); player.prepare() } } }
        player.addListener(Learning(player))
        Blending(player, blend).let { player.addListener(it); blending = it }
        player.setShuffleOrder(QueueOrder(emptyList()))
        player.addListener(object : Player.Listener {
            private var given = false
            override fun onShuffleModeEnabledChanged(on: Boolean) {
                if (given) given = false else if (on) player.setShuffleOrder(QueueOrder.startingWith(player.currentMediaItemIndex, player.mediaItemCount))
            }
            // Songs that come with an order of their own keep it.
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                val handed = container.own.handed?.takeIf { h -> h.queue.size == player.mediaItemCount && h.order.size == h.queue.size && h.queue.indices.all { player.getMediaItemAt(it).mediaId == h.queue[it] } } ?: return
                container.own.handed = null
                player.setShuffleOrder(QueueOrder(handed.order))
                if (!player.shuffleModeEnabled) { given = true; player.shuffleModeEnabled = true }
            }
        })
        val session = MediaLibrarySession.Builder(this, player, Answers())
            .setSessionActivity(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
        this.session = session
        telling = container.scope.launch {
            launch { combine(container.own.now.map { it.songId to it.shuffle }, container.liked.songs) { now, liked -> buttons(now.first, now.second, liked) }.distinctUntilChanged().collect(session::setMediaButtonPreferences) }
            // A car that shows these looks at them again. Several often change at once.
            combine(container.library.state.map { it.albums }.distinctUntilChanged(), container.liked.songs, container.playlists.all, container.settings.prefs.map { it?.recent }.distinctUntilChanged()) { _, _, _, _ -> }.debounce(1_000).collect {
                for (tab in listOf("home", "albums", "artists", "lists")) session.notifyChildrenChanged(CarId(tab).toString(), Int.MAX_VALUE, null)
            }
        }
    }

    /** What stands beside play, previous and next: in the car, in the notification and on the lock screen. */
    private fun buttons(id: String?, shuffle: Boolean, liked: List<Song>): List<CommandButton> {
        val starred = id?.let(container::song)?.isIn(liked) == true
        return listOf(
            CommandButton.Builder(if (starred) CommandButton.ICON_STAR_FILLED else CommandButton.ICON_STAR_UNFILLED).setDisplayName(if (starred) "Remove from Liked Songs" else "Add to Liked Songs").setSessionCommand(STAR).build(),
            CommandButton.Builder(if (shuffle) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF).setDisplayName(if (shuffle) "Shuffle is on" else "Shuffle is off").setSessionCommand(SHUFFLE).build(),
        )
    }

    private inner class Answers : CarCallback(container.scope, CarMusic(this@PlaybackService, container), mapOf(
        STAR to { p -> p.currentMediaItem?.mediaId?.let(container::song)?.let(container.liked::toggle) },
        SHUFFLE to { p -> p.shuffleModeEnabled = !p.shuffleModeEnabled },
    )) {
        // Controllers send only a song's id; where it plays from stays inside the app.
        override fun onAddMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo, items: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(items.mapNotNullTo(ArrayList()) { container.mediaItem(it.mediaId) })

        // A song nothing is known about is left out, which moves the ones after it. Told to start past the end of the list,
        // the player would show "loading" for good, whatever it really plays.
        override fun onSetMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo, items: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            fromCar(session, items)?.let { return it }
            val found = items.map { container.mediaItem(it.mediaId) }; val list = found.filterNotNull()
            val at = if (startIndex < 0) startIndex else found.take(startIndex).count { it != null }.coerceAtMost(maxOf(list.lastIndex, 0))
            return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(list, at, if (startIndex < 0 || found.getOrNull(startIndex) != null) startPositionMs else C.TIME_UNSET))
        }
    }

    private companion object {
        val STAR = SessionCommand("app.materialbox.music.STAR", Bundle.EMPTY)
        val SHUFFLE = SessionCommand("app.materialbox.music.SHUFFLE", Bundle.EMPTY)
        const val NEXT_US = 20_000_000L
        const val BUFFER_BYTES = 40 shl 20
        const val AHEAD_MS = 2_000L
        const val SPARE_MS = 1_000L
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        blending?.stop(); usb?.cancel(); telling?.cancel()
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }

    /** Tells [blend] in time when the current song is to blend into the next one. */
    private inner class Blending(private val player: ExoPlayer, private val blend: BlendProcessor) : Player.Listener {
        private var waiting: Job? = null
        private val watching = container.scope.launch { container.crossfade.changes.collect { look() } }
        fun stop() { watching.cancel(); waiting?.cancel() }

        override fun onEvents(player: Player, events: Player.Events) = look()

        private fun look() {
            blend.on = container.crossfade.on
            val id = player.currentMediaItem?.mediaId; val length = player.duration
            val next = if (player.repeatMode == Player.REPEAT_MODE_ONE) null else player.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET }?.let { player.getMediaItemAt(it).mediaId }
            val ms = container.crossfade.between(id, length, next); val mix = if (ms > 0) container.crossfade.mix(id, length, next) else null
            // Who listened to its end knows better when that is than its file.
            val ends = if (mix != null && mix.atMs >= 0) minOf(length, mix.atMs + mix.holdMs) else length
            val plan = if (ms > 0) BlendProcessor.Plan(id!!, next!!, mix?.holdMs ?: ms, ends, mix) else null
            if (plan == blend.plan) return
            // Once it has begun to hold back, it stays with what it began with.
            blend.plan?.let { if (plan != null && it.song == plan.song && it.next == plan.next && it.lengthMs == plan.lengthMs && ends - player.currentPosition < it.ms * 2 + AHEAD_MS) return }
            blend.plan = null; waiting?.cancel()
            if (plan == null || !player.isPlaying) return
            waiting = container.scope.launch {
                while (true) {
                    // The sound is worked out a moment before it's heard.
                    val ms = plan.ms; val left = ends - player.currentPosition; val early = left - ms * 2 - AHEAD_MS
                    if (early > 0) { delay(early); continue }
                    if (left < ms) return@launch
                    // Only once enough of the next song is here, or it would get stuck in between.
                    if (player.totalBufferedDuration >= left + ms + SPARE_MS) { blend.plan = plan; return@launch }
                    delay(250)
                }
            }
        }
    }

    /** Passes on what the playing song says about itself, and what went wrong. */
    private inner class Learning(private val player: ExoPlayer) : Player.Listener {
        private var learned: String? = null
        /** Songs passed over in a row, so a queue where everything is gone comes to an end. */
        private var skips = 0

        override fun onTracksChanged(tracks: Tracks) = learn()
        override fun onPlaybackStateChanged(state: Int) = learn()
        override fun onTimelineChanged(timeline: Timeline, reason: Int) = learn()
        override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) { container.playbackError.value = null; skips = 0 } }

        private fun learn() {
            val id = player.currentMediaItem?.mediaId ?: return
            if (id == learned || player.duration <= 0) return
            val formats = player.currentTracks.groups.flatMap { g -> (0 until g.length).map(g::getTrackFormat) }.ifEmpty { return }
            learned = id
            val found = formats.mapNotNull { it.metadata }
            container.sound.learnTags(id, loudnessTags(found)::get)
            val read = readTags(found, player.duration)
            container.scope.launch {
                container.library.learn(id, read)
                // The lock screen gets the real title and cover too. Replacing only these doesn't interrupt the song.
                val item = container.mediaItem(id) ?: return@launch
                val at = player.currentMediaItemIndex
                val now = player.currentMediaItem
                if (now?.mediaId == id && now.mediaMetadata != item.mediaMetadata) player.replaceMediaItem(at, item)
            }
        }

        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            container.playbackError.value = null
            learn()
        }

        override fun onPlayerError(error: PlaybackException) {
            val id = player.currentMediaItem?.mediaId
            // Not music after all, or it broke off halfway: another addon may have it whole. It goes on from the same place.
            if (id != null && (error.errorCode in 3000..4999 || player.currentPosition > 0) && player.playWhenReady && container.addons.giveUpOn(id)) return player.prepare()
            if (gone(error) && player.playWhenReady && player.hasNextMediaItem() && skips++ < player.mediaItemCount) {
                player.currentMediaItem?.let { container.skipped.tryEmit(it.mediaId) }
                player.seekToNextMediaItem(); player.prepare()
                return
            }
            val said = generateSequence<Throwable>(error) { it.cause }.firstOrNull { it is TorBoxException || it is AddonException }
            val answer = generateSequence<Throwable>(error) { it.cause }.firstNotNullOfOrNull { it as? HttpDataSource.InvalidResponseCodeException }
            container.playbackError.value = said?.message ?: answer?.let(::refused) ?: when (error.errorCode) {
                in 2000..2999 -> "Couldn't load this song. Check your connection."
                in 3000..4999 -> "This phone can't play this file."
                else -> "This song stopped unexpectedly."
            }
        }
    }
}

@OptIn(UnstableApi::class)
internal fun refused(e: HttpDataSource.InvalidResponseCodeException): String = Links.refusal(e.responseCode, torbox = e.dataSpec.uri.host.orEmpty().endsWith("torbox.app"))

/** The tags that say how loud a song is, by their name in capitals. */
@OptIn(UnstableApi::class)
internal fun loudnessTags(found: List<androidx.media3.common.Metadata>): Map<String, String> = found.flatMap { m -> (0 until m.length()).map(m::get) }.mapNotNull { e ->
    when (e) {
        is VorbisComment -> e.key to e.value
        is TextInformationFrame -> e.description?.let { it to (e.values.firstOrNull() ?: "") }
        is InternalFrame -> e.description to e.text
        else -> null
    }
}.associate { (k, v) -> k.uppercase() to v }.filterKeys { it.startsWith("REPLAYGAIN_") || it.startsWith("R128_") }

@OptIn(UnstableApi::class)
internal fun readTags(found: List<androidx.media3.common.Metadata>, durationMs: Long): ReadTags {
    val m = MediaMetadata.Builder().also { b -> found.forEach(b::populateFromMetadata) }.build()
    fun CharSequence?.text() = this?.toString()?.trim()?.ifEmpty { null }
    return ReadTags(
        app.materialbox.music.data.Tags(
            m.title.text(), m.artist.text(), m.albumTitle.text(), m.albumArtist.text(),
            (m.releaseYear ?: m.recordingYear)?.takeIf { it in 1000..9999 }, m.trackNumber?.takeIf { it > 0 }, m.discNumber?.takeIf { it > 0 },
            durationMs.coerceAtLeast(0),
        ),
        m.artworkData,
    )
}
