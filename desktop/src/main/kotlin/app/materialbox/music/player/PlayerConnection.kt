package app.materialbox.music.player

import app.materialbox.music.data.Song
import app.materialbox.music.data.writeWhole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * What the screens use to control the player, and to know what it's doing. All calls are on the main thread.
 * The queue lives here. mpv, started with the first song, only knows the current song and the ones next to it, which
 * is enough to go from one to the next without a gap and for the media keys.
 */
class PlayerConnection(
    private val scope: CoroutineScope,
    private val file: File,
    private val address: (String) -> String,
    private val song: (String) -> Song?,
    volume: Int,
    /** The current song is ready to play. */
    private val onLoaded: (String) -> Unit,
    /** The song couldn't be played: its id and mpv's reason. Null when all is well again. */
    private val onProblem: (id: String?, reason: String?) -> Unit,
    private val options: List<String> = emptyList(),
) {
    private class Item(val id: String)
    private enum class Phase { IDLE, LOADING, READY, ENDED }

    private val _now = MutableStateFlow(NowPlaying())
    val now: StateFlow<NowPlaying> = _now
    private val _volume = MutableStateFlow(volume)
    /** 0 to 100. */
    val volume: StateFlow<Int> = _volume

    private var queue = emptyList<Item>()
    private var index = 0
    private var order: PlayOrder? = null
    private var repeat = Repeat.OFF
    private var phase = Phase.IDLE
    private var wanted = false
    private var stalled = false
    private var durationMs = 0L
    private var added = emptySet<String>()
    private var number = 0

    // The position, as last heard from mpv. It's worked out from there while a song plays.
    private var heardMs = 0L
    private var heardAt = 0L
    private var deafUntil = 0L
    private val moving get() = wanted && phase == Phase.READY && !stalled
    val positionMs: Long get() = if (moving) (heardMs + (System.nanoTime() - heardAt) / 1_000_000).coerceIn(0, if (durationMs > 0) durationMs else Long.MAX_VALUE) else heardMs
    private fun at(ms: Long) { heardMs = ms; heardAt = System.nanoTime() }

    /** Puts back the songs from last time, paused. */
    fun connect() {
        if (queue.isNotEmpty()) return
        val saved = runCatching { Json.decodeFromString(SavedQueue.serializer(), file.readText()) }.getOrNull() ?: return
        if (saved.songs.isEmpty()) return
        added = saved.added; number++
        queue = saved.songs.map(::Item); index = saved.index.coerceIn(queue.indices); at(saved.positionMs)
        show()
    }

    fun play(songs: List<String>, start: Int = 0, shuffle: Boolean = false) {
        if (songs.isEmpty()) return
        added = emptySet(); number++
        queue = songs.map(::Item)
        index = if (shuffle) songs.indices.random() else start.coerceIn(songs.indices)
        order = if (shuffle) PlayOrder.startingWith(index, songs.size) else null
        open(play = true)
    }

    private fun insert(at: Int, songs: List<String>) {
        order = order?.insert(at, songs.size)
        queue = queue.take(at) + songs.map(::Item) + queue.drop(at)
        if (at <= index && queue.size > songs.size) index += songs.size
    }

    fun playNext(songs: List<String>) {
        added = added - songs.toSet()
        insert(if (queue.isEmpty()) 0 else index + 1, songs)
        changed()
    }

    fun addToQueue(songs: List<String>) {
        // What you add yourself comes before what the endless queue came up with.
        val at = if (order != null) null else (index + 1 until queue.size).firstOrNull { queue[it].id in added }
        added = added - songs.toSet()
        insert(at ?: queue.size, songs)
        changed()
    }

    /** For the endless queue. Goes on playing if the music just ran out. */
    fun extend(song: String, queue: Int) {
        if (queue != number) return
        added = added + song
        insert(this.queue.size, listOf(song))
        if (phase == Phase.ENDED && wanted) { index = this.queue.lastIndex; open(play = true) } else changed()
    }

    fun remove(index: Int) {
        if (index !in queue.indices) return
        val current = index == this.index
        val following = if (current) neighbour(1, repeat == Repeat.ALL)?.takeIf { it != index } else null
        order = order?.remove(index, index + 1)
        queue = queue.filterIndexed { i, _ -> i != index }
        when {
            queue.isEmpty() -> { stop(); return }
            current -> {
                this.index = (following ?: index).let { if (it > index) it - 1 else it }.coerceIn(queue.indices)
                if (following == null) { wanted = false }
                open(play = wanted)
                return
            }
            index < this.index -> this.index--
        }
        changed()
    }

    fun toggle() {
        if (queue.isEmpty()) return
        when {
            wanted && (phase == Phase.READY || phase == Phase.LOADING) -> pause(true)
            phase == Phase.IDLE -> open(play = true, from = heardMs)
            phase == Phase.ENDED -> { index = order?.order?.first() ?: 0; open(play = true) }
            else -> pause(false)
        }
    }

    private fun pause(on: Boolean) {
        at(positionMs); wanted = !on
        engine { it.set("pause", on) }
        show()
    }

    fun next() { go(neighbour(1, repeat == Repeat.ALL) ?: return) }
    fun previous() {
        val before = neighbour(-1, repeat == Repeat.ALL)
        if (positionMs > 3_000 || before == null) seekTo(0) else go(before)
    }
    fun skipTo(index: Int) { if (index in queue.indices) { this.index = index; open(play = true) } }
    private fun go(to: Int) { index = to; open(play = wanted) }

    fun seekTo(ms: Long) {
        at(ms)
        when (phase) {
            Phase.READY, Phase.LOADING -> { deafUntil = System.nanoTime() + 400_000_000; engine { it.command("seek", ms / 1000.0, "absolute", "exact") } }
            Phase.ENDED -> open(play = wanted, from = ms)
            Phase.IDLE -> Unit
        }
        show()
    }

    fun toggleShuffle() { order = if (order == null) PlayOrder.startingWith(index, queue.size) else null; changed() }
    fun cycleRepeat() = repeat(Repeat.next(repeat))
    fun repeatOff() = repeat(Repeat.OFF)
    private fun repeat(to: Int) { repeat = to; engineIfRunning { it.set("loop-file", if (to == Repeat.ONE) "inf" else "no") }; changed() }

    fun stop() {
        added = emptySet(); number++
        queue = emptyList(); index = 0; order = null; phase = Phase.IDLE; wanted = false; durationMs = 0; at(0)
        engineIfRunning { it.command("stop") }
        changed()
    }

    fun setVolume(to: Int) {
        val v = to.coerceIn(0, 100)
        if (v == _volume.value) return
        _volume.value = v
        engineIfRunning { it.set("volume", v) }
    }

    /** The place in the list of the song [by] turns further on, in the order they play. */
    private fun neighbour(by: Int, wrap: Boolean): Int? {
        if (queue.isEmpty()) return null
        val o = order
        val to = if (o == null) (index + by).takeIf { it in queue.indices } else if (by > 0) o.after(index) else o.before(index)
        return to ?: if (!wrap) null else if (by > 0) o?.order?.first() ?: 0 else o?.order?.last() ?: queue.lastIndex
    }

    private fun changed() { show(); if (phase == Phase.READY) surround(); save() }

    private fun show() {
        val before = _now.value
        val ids = if (before.queue.size == queue.size && queue.indices.all { before.queue[it] == queue[it].id }) before.queue else queue.map { it.id }
        val left = if (queue.isEmpty()) 0 else generateSequence(index) { i -> order.let { o -> if (o == null) (i + 1).takeIf { it < queue.size } else o.after(i) } }.drop(1).take(NowPlaying.ENOUGH).count()
        _now.value = NowPlaying(
            ids, index, moving, wanted && (phase == Phase.LOADING || phase == Phase.READY && stalled), order != null, repeat,
            durationMs, left, wanted && phase != Phase.IDLE, added, number,
        )
    }

    // ---- mpv. Commands run one after another in the background; what it says comes back to the main thread.

    private val work = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    @Volatile private var mpv: Mpv? = null
    /** mpv's number for an entry in its list → the song in the queue. */
    private val entries = ConcurrentHashMap<Int, Item>()
    /** Counts the songs opened from here, to tell what mpv does by itself from what was asked. */
    private var opened = 0

    init { scope.launch(Dispatchers.IO) { for (w in work) w() } }

    private fun engine(block: (Mpv) -> Unit) {
        val at = opened
        work.trySend {
            try {
                val m = mpv?.takeIf { it.alive } ?: start()
                block(m)
            } catch (_: Mpv.MpvException) {
                // Such as seeking in a song that isn't there yet.
            } catch (e: IOException) {
                mpv = null
                scope.launch { if (opened == at) broke(e.message ?: "") }
            }
        }
    }
    private fun engineIfRunning(block: (Mpv) -> Unit) { if (mpv != null) engine(block) }

    private fun start(): Mpv {
        val path = findMpv() ?: throw IOException(MISSING)
        entries.clear()
        lateinit var m: Mpv
        m = Mpv(path, listOf("--vid=no", "--audio-client-name=MB Music", "--volume=${_volume.value}", "--volume-max=100", "--gapless-audio=weak", "--prefetch-playlist=yes", "--cache=yes",
            "--loop-file=${if (_now.value.repeat == Repeat.ONE) "inf" else "no"}", "--network-timeout=60") + options,
            observe = listOf("time-pos", "duration", "pause", "paused-for-cache"),
            onExit = { scope.launch { if (mpv === m) { mpv = null; if (phase == Phase.READY || phase == Phase.LOADING) broke("") } } },
        ) { e -> heard(e) }
        mpv = m
        return m
    }

    /** Plays the current song from [from]. */
    private fun open(play: Boolean, from: Long = 0) {
        val item = queue.getOrNull(index) ?: return
        phase = Phase.LOADING; wanted = play; stalled = false; at(from); durationMs = song(item.id)?.durationMs ?: 0; opened++
        onProblem(null, null)
        engine { m ->
            m.set("pause", !play)
            m.command("loadfile", entry(item, "replace", from)).let { remember(it, item) }
        }
        show(); save()
    }

    private fun entry(item: Item, how: String, from: Long = 0): Map<String, Any> {
        val s = song(item.id)
        return mapOf("url" to address(item.id), "flags" to how, "options" to buildMap {
            put("start", if (from > 0) (from / 1000.0).toString() else "none")
            if (s != null) put("force-media-title", s.title)
        })
    }
    private fun remember(answer: JsonElement?, item: Item) { ((answer as? JsonObject)?.get("playlist_entry_id")?.jsonPrimitive?.intOrNull)?.let { entries[it] = item } }

    private var around: Pair<Item?, Item?>? = null
    /** Tells mpv which songs are next to the current one. */
    private fun surround() {
        val wrap = repeat == Repeat.ALL
        val both = neighbour(-1, wrap)?.let(queue::get) to neighbour(1, wrap)?.let(queue::get)
        if (both == around) return
        around = both
        engine { m ->
            m.command("playlist-clear")
            both.second?.let { remember(m.command("loadfile", entry(it, "append")), it) }
            both.first?.let { remember(m.command("loadfile", entry(it, "append")), it); m.command("playlist-move", if (both.second == null) 1 else 2, 0) }
        }
    }

    private fun heard(e: JsonObject) {
        val entry = e["playlist_entry_id"]?.jsonPrimitive?.intOrNull
        val value = e["data"]?.jsonPrimitiveOrNull()
        when (e["event"]?.jsonPrimitive?.contentOrNull) {
            // mpv can be faster than its answer to the command, which says which song the number is.
            "start-file" -> scope.launch { started(entry?.let { itemOf(it) }) }
            "file-loaded" -> scope.launch { loaded() }
            "end-file" -> { val why = e["reason"]?.jsonPrimitive?.contentOrNull; val error = e["file_error"]?.jsonPrimitive?.contentOrNull; val item = entry?.let { entries[it] }; scope.launch { ended(item, why, error) } }
            "property-change" -> when (e["name"]?.jsonPrimitive?.contentOrNull) {
                "time-pos" -> value?.doubleOrNull?.let { s -> scope.launch { if (phase == Phase.READY && System.nanoTime() > deafUntil) at((s * 1000).toLong()) } }
                "duration" -> value?.doubleOrNull?.let { s -> scope.launch { if (phase == Phase.READY || phase == Phase.LOADING) { durationMs = (s * 1000).toLong(); show() } } }
                // Changed with the media keys, or in Windows' own controls.
                "pause" -> value?.booleanOrNull?.let { p -> scope.launch { if (phase == Phase.READY && wanted == p) { at(positionMs); wanted = !p; show(); save() } } }
                "paused-for-cache" -> value?.booleanOrNull?.let { s -> scope.launch { if (stalled != s) { at(positionMs); stalled = s; show() } } }
            }
        }
    }
    private fun JsonElement.jsonPrimitiveOrNull() = runCatching { jsonPrimitive }.getOrNull()

    private suspend fun itemOf(entry: Int): Item? {
        repeat(40) { entries[entry]?.let { return it }; kotlinx.coroutines.delay(5) }
        return null
    }

    private fun started(item: Item?) {
        val to = queue.indexOf(item ?: return)
        if (to < 0) return
        if (phase == Phase.LOADING) { if (to == index) around = null; return }
        // By itself: the song before ended, or a media key was pressed.
        index = to; phase = Phase.LOADING; stalled = false; at(0); durationMs = song(item.id)?.durationMs ?: 0; around = null; opened++
        onProblem(null, null)
        show(); save()
    }

    private fun loaded() {
        if (phase != Phase.LOADING) return
        phase = Phase.READY; at(heardMs)
        surround()
        show()
        queue.getOrNull(index)?.let { onLoaded(it.id) }
    }

    private fun ended(item: Item?, why: String?, error: String?) {
        if (item == null || item !== queue.getOrNull(index)) return
        when (why) {
            "error" -> broke(error.orEmpty())
            "eof" -> if (phase == Phase.READY) {
                val following = neighbour(1, repeat == Repeat.ALL)
                // A song that was added at the very last moment, when mpv had already stopped.
                if (following != null) { if (around?.second == null) { index = following; open(play = true) } }
                else { phase = Phase.ENDED; if (durationMs > 0) at(durationMs); show(); save() }
            }
            // The Stop key. Playing again picks up from here.
            "stop" -> if (phase == Phase.READY && around != null) { at(positionMs); phase = Phase.IDLE; wanted = false; show(); save() }
        }
    }

    private fun broke(reason: String) {
        at(positionMs); phase = Phase.IDLE; wanted = false; stalled = false
        onProblem(queue.getOrNull(index)?.id, reason)
        show()
    }

    // ----

    private var lastSaved: SavedQueue? = null
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private fun saved() = SavedQueue(queue.map { it.id }, index, positionMs, added)
    private fun save() {
        val now = saved()
        if (now == lastSaved) return
        lastSaved = now
        scope.launch(disk) { runCatching { file.writeWhole(Json.encodeToString(SavedQueue.serializer(), now).toByteArray()) } }
    }

    fun saveNow() = save()

    /** When the app closes. Waits until everything is saved. */
    fun close() {
        runCatching { file.writeWhole(Json.encodeToString(SavedQueue.serializer(), saved()).toByteArray()) }
        mpv?.close(); mpv = null
    }

    /** For rendering screens without a player. */
    fun pretend(now: NowPlaying, positionMs: Long = 0) { _now.value = now; heardMs = positionMs }

    companion object { const val MISSING = "The player is missing. Install MB Music again." }
}
