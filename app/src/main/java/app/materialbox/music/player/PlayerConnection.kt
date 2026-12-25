package app.materialbox.music.player

import androidx.media3.common.C
import android.content.ComponentName
import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.materialbox.music.data.writeWhole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

data class NowPlaying(
    val queue: List<String> = emptyList(),
    val index: Int = 0,
    val playing: Boolean = false,
    /** Playing was asked for, but the song is still loading. */
    val loading: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val durationMs: Long = 0,
    /** How many songs are still to come, counted up to [ENOUGH]. */
    val left: Int = 0,
    /** Music is meant to be playing, even if it's loading or just ran out. */
    val wanted: Boolean = false,
    /** Songs in the queue that the endless queue put there. */
    val added: Set<String> = emptySet(),
    /** Changes when other songs are played, not when some are added. */
    val number: Int = 0,
) {
    val songId: String? get() = queue.getOrNull(index)

    internal companion object { const val ENOUGH = 10 }
}

@Serializable
private data class SavedQueue(val songs: List<String>, val index: Int, val positionMs: Long, val added: Set<String> = emptySet())

/** What the screens use to control the player, and to know what it's doing. All calls are on the main thread. */
class PlayerConnection(private val context: Context, private val scope: CoroutineScope, private val file: File) {
    private val _now = MutableStateFlow(NowPlaying())
    val now: StateFlow<NowPlaying> = _now
    private var controller: MediaController? = null
    private val waiting = ArrayList<(MediaController) -> Unit>()
    private var connecting = false
    private var added = emptySet<String>()
    private var number = 0

    private fun startOver(with: Set<String> = emptySet()) { added = with; number++ }

    val positionMs: Long get() = controller?.currentPosition?.coerceAtLeast(0) ?: pretended
    private var pretended = 0L

    /** Connects to the player, and puts back the songs from last time (paused) if it has none. */
    fun connect() {
        if (controller != null || connecting) return
        connecting = true
        val future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java)))
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(c: MediaController) { if (controller === c) controller = null }
            }).buildAsync()
        future.addListener({
            connecting = false
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    show(player)
                    if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED)) save(player)
                }
            })
            if (c.mediaItemCount == 0 && waiting.isEmpty()) restore(c)
            show(c)
            waiting.forEach { it(c) }
            waiting.clear()
        }, ContextCompat.getMainExecutor(context))
    }

    private fun with(block: (MediaController) -> Unit) {
        controller?.let(block) ?: run { waiting += block; connect() }
    }

    fun play(songs: List<String>, start: Int = 0, shuffle: Boolean = false) = with { c ->
        if (songs.isEmpty()) return@with
        startOver()
        c.shuffleModeEnabled = shuffle
        c.setMediaItems(songs.map(::item), if (shuffle) songs.indices.random() else start, 0)
        c.prepare()
        c.play()
    }

    fun playNext(songs: List<String>) = with { c ->
        added = added - songs.toSet()
        // Shuffled, a song at the end of the list would count as added to the end of the queue.
        if (c.shuffleModeEnabled && c.mediaItemCount > 1 && c.currentMediaItemIndex == c.mediaItemCount - 1) c.moveMediaItem(c.currentMediaItemIndex, 0)
        c.addMediaItems(if (c.mediaItemCount == 0) 0 else c.currentMediaItemIndex + 1, songs.map(::item)); c.prepare()
    }
    fun addToQueue(songs: List<String>) = with { c ->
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
    fun remove(index: Int) = with { it.removeMediaItem(index) }

    fun toggle() = with { c ->
        if (c.isPlaying || (c.playWhenReady && c.playbackState == Player.STATE_BUFFERING)) c.pause()
        else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition(0)
            c.play()
        }
    }

    /** After a failure, preparing again asks TorBox for a new link. */
    fun next() = with { it.seekToNextMediaItem(); wake(it) }
    fun previous() = with { it.seekToPrevious(); wake(it) }
    fun skipTo(index: Int) = with { it.seekToDefaultPosition(index); wake(it); it.play() }
    fun seekTo(ms: Long) = with { it.seekTo(ms) }
    fun toggleShuffle() = with { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    fun cycleRepeat() = with {
        it.repeatMode = when (it.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }
    fun repeatOff() = with { it.repeatMode = Player.REPEAT_MODE_OFF }
    fun stop() = with { startOver(); it.stop(); it.clearMediaItems() }

    private fun wake(c: MediaController) { if (c.playbackState == Player.STATE_IDLE) c.prepare() }
    private fun item(id: String) = MediaItem.Builder().setMediaId(id).build()

    private fun show(p: Player) {
        val before = _now.value
        val queue = if (p.mediaItemCount == before.queue.size && p.currentMediaItem?.mediaId == before.queue.getOrNull(p.currentMediaItemIndex) && !queueChanged(p, before)) before.queue
        else List(p.mediaItemCount) { p.getMediaItemAt(it).mediaId }
        _now.value = NowPlaying(
            queue, p.currentMediaItemIndex, p.isPlaying, p.playWhenReady && p.playbackState == Player.STATE_BUFFERING,
            p.shuffleModeEnabled, p.repeatMode, p.duration.coerceAtLeast(0),
            left(p), p.playWhenReady && p.playbackState != Player.STATE_IDLE, added, number,
        )
    }

    /** In the order they play, which isn't the order of the list when it's shuffled. */
    private fun left(p: Player): Int {
        val list = p.currentTimeline
        if (list.isEmpty) return 0
        return generateSequence(p.currentMediaItemIndex) { list.getNextWindowIndex(it, Player.REPEAT_MODE_OFF, p.shuffleModeEnabled).takeIf { i -> i != C.INDEX_UNSET } }.drop(1).take(NowPlaying.ENOUGH).count()
    }

    private fun queueChanged(p: Player, before: NowPlaying) = before.queue.indices.any { p.getMediaItemAt(it).mediaId != before.queue[it] }

    /** For rendering screens without a player. */
    @VisibleForTesting fun pretend(now: NowPlaying, positionMs: Long = 0) { _now.value = now; pretended = positionMs }

    private var lastSaved: SavedQueue? = null
    private fun save(p: Player) {
        val now = SavedQueue(List(p.mediaItemCount) { p.getMediaItemAt(it).mediaId }, p.currentMediaItemIndex, p.currentPosition.coerceAtLeast(0), added)
        if (now == lastSaved) return
        lastSaved = now
        scope.launch(Dispatchers.IO.limitedParallelism(1)) { runCatching { file.writeWhole(Json.encodeToString(SavedQueue.serializer(), now).toByteArray()) } }
    }

    /** Also when the app goes to the background, so a song resumes where it was. */
    fun saveNow() { controller?.let(::save) }

    private fun restore(c: MediaController) {
        val saved = runCatching { Json.decodeFromString(SavedQueue.serializer(), file.readText()) }.getOrNull() ?: return
        if (saved.songs.isEmpty()) return
        startOver(saved.added)
        c.setMediaItems(saved.songs.map(::item), saved.index.coerceIn(saved.songs.indices), saved.positionMs)
    }
}
