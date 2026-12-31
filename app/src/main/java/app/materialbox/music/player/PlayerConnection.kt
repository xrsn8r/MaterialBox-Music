package app.materialbox.music.player

import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import androidx.media3.common.C
import android.content.ComponentName
import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.materialbox.common.writeWhole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File

/** What the screens use to control the player, and to know what it's doing. All calls are on the main thread. */
class PlayerConnection(private val context: Context, private val scope: CoroutineScope, private val file: File, private val known: (String) -> Boolean, private val usb: StateFlow<UsbFormat?> = MutableStateFlow(null)) : OwnPlayer {
    private val _now = MutableStateFlow(NowPlaying())
    override val now: StateFlow<NowPlaying> = _now
    private val _ready = MutableStateFlow(false)
    override val ready: StateFlow<Boolean> = _ready
    private var controller: MediaController? = null
    private val waiting = ArrayList<(MediaController) -> Unit>()
    private var connecting = false
    private var watchingUsb: Job? = null
    private var added = emptySet<String>()
    private var number = 0
    private var jumps = 0

    /** A shuffled order from elsewhere, until the service gives it to the player together with its songs. */
    class Handed(val queue: List<String>, val order: List<Int>)
    var handed: Handed? = null

    /** Other songs are about to be put in the player, but not from here. */
    fun replaced() = startOver()

    private fun startOver(with: Set<String> = emptySet()) { added = with; number++; handed = null }

    override val positionMs: Long get() = controller?.currentPosition?.coerceAtLeast(0) ?: pretended
    private var pretended = 0L

    /** Connects to the player, and puts back the songs from last time (paused) if it has none. */
    fun connect() {
        if (controller != null || connecting) return
        connecting = true
        val future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java)))
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(c: MediaController) {
                    if (controller !== c) return
                    controller = null
                    // Android stopped the player. Nothing plays any more, and what's pressed next starts it again.
                    pretended = c.currentPosition.coerceAtLeast(0)
                    _now.update { it.copy(playing = false, loading = false, wanted = false) }
                }
            }).buildAsync()
        future.addListener({
            connecting = false
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(object : Player.Listener {
                override fun onPositionDiscontinuity(from: Player.PositionInfo, to: Player.PositionInfo, reason: Int) { if (reason == Player.DISCONTINUITY_REASON_SEEK) jumps++ }
                override fun onEvents(player: Player, events: Player.Events) {
                    show(player, order = events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED))
                    if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED)) save(player)
                }
            })
            // Also when something was pressed meanwhile: "play" is about these songs.
            if (c.mediaItemCount == 0) restore()
            show(c)
            watchingUsb?.cancel(); watchingUsb = scope.launch { usb.drop(1).collect { if (controller === c) show(c, order = false) } }
            waiting.forEach { it(c) }
            waiting.clear()
            _ready.value = true
        }, ContextCompat.getMainExecutor(context))
    }

    private fun with(block: (MediaController) -> Unit) {
        controller?.let(block) ?: run { waiting += block; connect() }
    }

    override fun load(from: NowPlaying, positionMs: Long, play: Boolean) = from.only(known).let { put(it, if (it.songId == from.songId) positionMs else 0, play) }

    private fun put(from: NowPlaying, positionMs: Long, play: Boolean) = with { c ->
        startOver(from.added)
        // Stopped, it doesn't load anything before it's played.
        if (!play) c.stop()
        if (from.queue.isEmpty()) { c.pause(); return@with c.clearMediaItems() }
        handed = from.order?.let { Handed(from.queue, it) }
        if (from.order == null) c.shuffleModeEnabled = false
        repeat(from.repeat)
        c.setMediaItems(from.queue.map(::item), from.index.coerceIn(from.queue.indices), positionMs)
        // Paused any earlier, it would go on about where the last song was.
        if (play) { c.prepare(); c.play() } else c.pause()
    }

    override fun play(songs: List<String>, start: Int, shuffle: Boolean) = with { c ->
        if (songs.isEmpty()) return@with
        startOver()
        c.shuffleModeEnabled = shuffle
        c.setMediaItems(songs.map(::item), if (shuffle) songs.indices.random() else start, 0)
        c.prepare()
        c.play()
    }

    override fun playNext(songs: List<String>) = with { c ->
        added = added - songs.toSet()
        // Shuffled, a song at the end of the list would count as added to the end of the queue.
        if (c.shuffleModeEnabled && c.mediaItemCount > 1 && c.currentMediaItemIndex == c.mediaItemCount - 1) c.moveMediaItem(c.currentMediaItemIndex, 0)
        c.addMediaItems(if (c.mediaItemCount == 0) 0 else c.currentMediaItemIndex + 1, songs.map(::item)); c.prepare()
    }
    override fun addToQueue(songs: List<String>) = with { c ->
        // What you add yourself comes before what the endless queue came up with.
        val at = if (c.shuffleModeEnabled) null else (c.currentMediaItemIndex + 1 until c.mediaItemCount).firstOrNull { c.getMediaItemAt(it).mediaId in added }
        added = added - songs.toSet()
        c.addMediaItems(at ?: c.mediaItemCount, songs.map(::item)); c.prepare()
    }

    /** For the endless queue. Goes on playing if the music just ran out. */
    fun extend(song: String, queue: Int) = with { c ->
        if (queue != number) return@with
        added = added + song
        val end = c.mediaItemCount
        val over = c.playbackState == Player.STATE_ENDED && c.playWhenReady
        c.addMediaItem(item(song))
        if (over) c.seekToDefaultPosition(end)
    }
    override fun arrange(songs: List<String>) = with { c ->
        val here = c.currentMediaItemIndex
        val before = NowPlaying(List(c.mediaItemCount) { c.getMediaItemAt(it).mediaId }, here, order = order(c))
        if (before.queue.isEmpty()) return@with
        val places = before.arranged(songs); val at = places.indexOf(here)
        val items = places.map(c::getMediaItemAt)
        c.shuffleModeEnabled = false
        c.replaceMediaItems(here + 1, c.mediaItemCount, items.drop(at + 1))
        if (places.take(at) != (0 until here).toList()) c.replaceMediaItems(0, here, items.take(at))
    }
    override fun remove(index: Int) = with { it.removeMediaItem(index) }

    override fun pause() = with { it.pause() }
    override fun only() = with { c ->
        if (c.mediaItemCount == 0) return@with
        added = emptySet(); c.shuffleModeEnabled = false
        val at = c.currentMediaItemIndex
        c.removeMediaItems(at + 1, c.mediaItemCount); c.removeMediaItems(0, at)
    }
    // Ears hear less of a difference while it's loud.
    override fun fade(to: Float) { controller?.let { val v = to.coerceIn(0f, 1f); it.volume = v * v } }
    override fun toggle() = with { c ->
        if (c.isPlaying || (c.playWhenReady && c.playbackState == Player.STATE_BUFFERING)) c.pause()
        else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition(0)
            c.play()
        }
    }

    /** After a failure, preparing again asks TorBox for a new link. */
    override fun next() = with { it.seekToNextMediaItem(); wake(it) }
    override fun previous() = with { it.seekToPrevious(); wake(it) }
    override fun skipTo(index: Int) = with { it.seekToDefaultPosition(index); wake(it); it.play() }
    override fun seekTo(ms: Long) { if (controller == null) pretended = ms; with { it.seekTo(ms) } }
    override fun shuffle(on: Boolean) = with { it.shuffleModeEnabled = on }
    override fun repeat(to: Int) = with { it.repeatMode = to }
    fun stop() = with { startOver(); it.stop(); it.clearMediaItems() }

    private fun wake(c: MediaController) { if (c.playbackState == Player.STATE_IDLE) c.prepare() }
    private fun item(id: String) = MediaItem.Builder().setMediaId(id).build()

    private fun show(p: Player, order: Boolean = true) {
        val before = _now.value
        val queue = if (p.mediaItemCount == before.queue.size && p.currentMediaItem?.mediaId == before.queue.getOrNull(p.currentMediaItemIndex) && !queueChanged(p, before)) before.queue
        else List(p.mediaItemCount) { p.getMediaItemAt(it).mediaId }
        _now.value = NowPlaying(
            queue, p.currentMediaItemIndex, p.isPlaying, p.playWhenReady && p.playbackState == Player.STATE_BUFFERING,
            p.shuffleModeEnabled, p.repeatMode, p.duration.coerceAtLeast(0),
            left(p), p.playWhenReady && p.playbackState != Player.STATE_IDLE, added, number, if (order) order(p) else before.order, jumps, sound = sound(p),
        )
    }

    /** In the order they play, which isn't the order of the list when it's shuffled. */
    private fun left(p: Player): Int {
        val list = p.currentTimeline
        if (list.isEmpty) return 0
        return generateSequence(p.currentMediaItemIndex) { list.getNextWindowIndex(it, Player.REPEAT_MODE_OFF, p.shuffleModeEnabled).takeIf { i -> i != C.INDEX_UNSET } }.drop(1).take(NowPlaying.ENOUGH).count()
    }

    private fun order(p: Player): List<Int>? {
        val list = p.currentTimeline
        if (!p.shuffleModeEnabled || list.isEmpty) return null
        return generateSequence(list.getFirstWindowIndex(true)) { list.getNextWindowIndex(it, Player.REPEAT_MODE_OFF, true).takeIf { i -> i != C.INDEX_UNSET } }.take(list.windowCount).toList()
    }

    private fun queueChanged(p: Player, before: NowPlaying) = before.queue.indices.any { p.getMediaItemAt(it).mediaId != before.queue[it] }

    /** For rendering screens without a player. */
    @VisibleForTesting fun pretend(now: NowPlaying, positionMs: Long = 0) { _now.value = now; pretended = positionMs }

    private var lastSaved: SavedQueue? = null
    private fun save(p: Player) {
        val now = SavedQueue(List(p.mediaItemCount) { p.getMediaItemAt(it).mediaId }, p.currentMediaItemIndex, p.currentPosition.coerceAtLeast(0), added, _now.value.order, p.repeatMode)
        if (now == lastSaved) return
        lastSaved = now
        scope.launch(Dispatchers.IO.limitedParallelism(1)) { runCatching { file.writeWhole(Json.encodeToString(SavedQueue.serializer(), now).toByteArray()) } }
    }

    /** Also when the app goes to the background, so a song resumes where it was. */
    fun saveNow() { controller?.let(::save) }

    /** What played last time. */
    internal fun saved(): SavedQueue? = runCatching { Json.decodeFromString(SavedQueue.serializer(), file.readText()) }.getOrNull()?.takeIf { it.songs.isNotEmpty() }

    private fun restore() {
        val saved = saved() ?: return
        load(saved.nowPlaying(), saved.positionMs, play = false)
    }

    /** What's being decoded. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun sound(player: Player): FileSound? {
        val group = player.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected } ?: return null
        val f = (0 until group.length).firstOrNull(group::isTrackSelected)?.let(group::getTrackFormat) ?: return null
        val codec = when (f.sampleMimeType) {
            MimeTypes.AUDIO_FLAC -> "FLAC"; MimeTypes.AUDIO_ALAC -> "ALAC"; MimeTypes.AUDIO_RAW, MimeTypes.AUDIO_WAV -> "WAV"
            MimeTypes.AUDIO_MPEG -> "MP3"; MimeTypes.AUDIO_AAC -> "AAC"; MimeTypes.AUDIO_OPUS -> "Opus"; MimeTypes.AUDIO_VORBIS -> "Vorbis"
            else -> return null
        }
        // When the file doesn't say, it counts as the finest there is.
        val bits = when (f.pcmEncoding) { C.ENCODING_PCM_16BIT -> 16; C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 32; else -> 24 }
        val exact = usb.value?.let { it.rate == f.sampleRate && it.bits >= bits } == true
        if (codec == "FLAC" || codec == "ALAC" || codec == "WAV") return FileSound(codec, true, exact = exact, hiRes = f.sampleRate > 48_000 || f.pcmEncoding == C.ENCODING_PCM_24BIT || f.pcmEncoding == C.ENCODING_PCM_32BIT)
        return FileSound(codec, false, kbps = f.bitrate.takeIf { it > 0 }?.let { FileSound.near(it / 1000) })
    }
}
