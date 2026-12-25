package app.materialbox.music.player

import app.materialbox.music.data.Song
import app.materialbox.music.data.writeWhole
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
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
) : OwnPlayer {
    private class Item(val id: String)
    private enum class Phase { IDLE, LOADING, READY, ENDED }

    private val _now = MutableStateFlow(NowPlaying())
    override val now: StateFlow<NowPlaying> = _now
    private val _ready = MutableStateFlow(false)
    override val ready: StateFlow<Boolean> = _ready
    private val _volume = MutableStateFlow(volume)
    /** 0 to 100. */
    val volume: StateFlow<Int> = _volume
    private val level = MutableStateFlow(volume / 100f)
    val loudness = object : Volume {
        override val level: StateFlow<Float> = this@PlayerConnection.level
        override fun set(to: Float) = setVolume(Math.round(to * 100))
    }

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
    private var jumps = 0

    // The position, as last heard from mpv. It's worked out from there while a song plays.
    private var heardMs = 0L
    private var heardAt = 0L
    private var deafUntil = 0L
    private val moving get() = wanted && phase == Phase.READY && !stalled
    override val positionMs: Long get() = if (moving) (heardMs + (System.nanoTime() - heardAt) / 1_000_000).coerceIn(0, if (durationMs > 0) durationMs else Long.MAX_VALUE) else heardMs
    private fun at(ms: Long) { heardMs = ms; heardAt = System.nanoTime() }

    /** Puts back the songs from last time, paused. */
    fun connect() {
        val saved = if (queue.isEmpty()) runCatching { Json.decodeFromString(SavedQueue.serializer(), file.readText()) }.getOrNull() else null
        if (saved != null && saved.songs.isNotEmpty()) load(saved.nowPlaying(), saved.positionMs, play = false)
        _ready.value = true
    }

    override fun load(from: NowPlaying, positionMs: Long, play: Boolean) {
        if (from.queue.isEmpty()) return stop()
        added = from.added; number++
        queue = from.queue.map(::Item); index = from.index.coerceIn(queue.indices); order = from.order?.takeIf { it.size == queue.size }?.let(::PlayOrder)
        if (from.repeat != repeat) repeat(from.repeat)
        if (play) return open(play = true, from = positionMs)
        phase = Phase.IDLE; wanted = false; stalled = false; durationMs = 0; at(positionMs)
        engineIfRunning { it.command("stop") }
        onProblem(null, null)
        changed()
    }

    override fun play(songs: List<String>, start: Int, shuffle: Boolean) {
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

    override fun playNext(songs: List<String>) {
        added = added - songs.toSet()
        insert(if (queue.isEmpty()) 0 else index + 1, songs)
        changed()
    }

    override fun addToQueue(songs: List<String>) {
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

    override fun remove(index: Int) {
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

    override fun toggle() {
        if (queue.isEmpty()) return
        when {
            wanted && (phase == Phase.READY || phase == Phase.LOADING) -> pause(true)
            phase == Phase.IDLE -> open(play = true, from = heardMs)
            phase == Phase.ENDED -> { index = order?.order?.first() ?: 0; open(play = true) }
            else -> pause(false)
        }
    }

    override fun pause() { if (wanted) pause(true) }
    private fun pause(on: Boolean) {
        at(positionMs); wanted = !on
        engine { it.set("pause", on) }
        show()
    }

    override fun next() { go(neighbour(1, repeat == Repeat.ALL) ?: return) }
    override fun previous() {
        val before = neighbour(-1, repeat == Repeat.ALL)
        if (positionMs > 3_000 || before == null) seekTo(0) else go(before)
    }
    override fun skipTo(index: Int) { if (index in queue.indices) { this.index = index; open(play = true) } }
    private fun go(to: Int) { index = to; open(play = wanted) }

    override fun seekTo(ms: Long) {
        at(ms); jumps++
        when (phase) {
            Phase.READY, Phase.LOADING -> { deafUntil = System.nanoTime() + 400_000_000; engine { it.command("seek", ms / 1000.0, "absolute", "exact") } }
            Phase.ENDED -> open(play = wanted, from = ms)
            Phase.IDLE -> Unit
        }
        show()
    }

    override fun shuffle(on: Boolean) { if (on != (order != null)) { order = if (on) PlayOrder.startingWith(index, queue.size) else null; changed() } }
    override fun repeat(to: Int) { repeat = to; engineIfRunning { it.set("loop-file", if (to == Repeat.ONE) "inf" else "no") }; changed() }

    fun stop() {
        added = emptySet(); number++
        queue = emptyList(); index = 0; order = null; phase = Phase.IDLE; wanted = false; durationMs = 0; at(0)
        engineIfRunning { it.command("stop") }
        changed()
    }

    fun setVolume(to: Int) {
        val v = to.coerceIn(0, 100)
        if (v == _volume.value) return
        _volume.value = v; level.value = v / 100f
        loudness()
    }

    private var faded = 1f
    override fun fade(to: Float) { val v = to.coerceIn(0f, 1f); if (v != faded) { faded = v; loudness() } }
    private fun loudness() { val v = _volume.value * faded; engineIfRunning { it.set("volume", v) } }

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
            durationMs, left, wanted && phase != Phase.IDLE, added, number, order?.order, jumps,
        )
    }

    // ---- mpv. Commands run one after another in the background; what it says comes back to the main thread.

    private val work = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    @Volatile private var mpv: Mpv? = null
    /** mpv's number for an entry in its list → the song in the queue. */
    private val entries = ConcurrentHashMap<Int, Item>()
    /** Counts the songs opened from here, to tell what mpv does by itself from what was asked. */
    private var opened = 0
    /** Where in the song it was opened. */
    private var openedAt = 0L
    /** mpv's number for the song last opened from here, once it has answered. Lower ones are about songs that no longer matter. */
    private var current = CompletableDeferred<Int?>(null)
    /** The number of the song mpv last began. */
    private var begun: Int? = null
    /** What mpv says, dealt with one at a time and in order. */
    private val news = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch(Dispatchers.IO) { for (w in work) w() }
        scope.launch { for (n in news) n() }
    }

    private fun engine(after: () -> Unit = {}, block: (Mpv) -> Unit) {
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
            } finally { after() }
        }
    }
    private fun engineIfRunning(block: (Mpv) -> Unit) { if (mpv != null) engine(block = block) }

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
        openedAt = from; phase = Phase.LOADING; wanted = play; stalled = false; at(from); durationMs = song(item.id)?.durationMs ?: 0; opened++
        onProblem(null, null)
        val number = CompletableDeferred<Int?>(); current = number
        engine(after = { number.complete(null) }) { m ->
            m.set("pause", !play)
            number.complete(remember(m.command("loadfile", entry(item, "replace", from)), item))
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
    private fun remember(answer: JsonElement?, item: Item): Int? = ((answer as? JsonObject)?.get("playlist_entry_id")?.jsonPrimitive?.intOrNull)?.also { entries[it] = item }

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
        fun then(what: suspend () -> Unit) { news.trySend(what) }
        when (e["event"]?.jsonPrimitive?.contentOrNull) {
            "start-file" -> then { begun = entry; if (matters(entry)) started(itemOf(entry!!)) }
            "file-loaded" -> then { if (matters(begun)) loaded() }
            "end-file" -> { val why = e["reason"]?.jsonPrimitive?.contentOrNull; val error = e["file_error"]?.jsonPrimitive?.contentOrNull; then { if (matters(entry)) ended(itemOf(entry!!), why, error) } }
            "property-change" -> when (e["name"]?.jsonPrimitive?.contentOrNull) {
                "time-pos" -> value?.doubleOrNull?.let { s -> then { if (phase == Phase.READY && System.nanoTime() > deafUntil) at((s * 1000).toLong()) } }
                "duration" -> value?.doubleOrNull?.let { s -> then { if ((phase == Phase.READY || phase == Phase.LOADING) && matters(begun)) { durationMs = (s * 1000).toLong(); show() } } }
                // Changed with the media keys, or in Windows' own controls.
                "pause" -> value?.booleanOrNull?.let { p -> then { if (phase == Phase.READY && wanted == p) { at(positionMs); wanted = !p; show(); save() } } }
                "paused-for-cache" -> value?.booleanOrNull?.let { s -> then { if (stalled != s) { at(positionMs); stalled = s; show() } } }
            }
        }
    }
    /** Whether mpv's news is about the song opened last or one after it, rather than what played before that. */
    private suspend fun matters(entry: Int?): Boolean {
        while (true) {
            val asked = current; val first = asked.await()
            if (asked === current) return entry != null && first != null && entry >= first
        }
    }
    private fun JsonElement.jsonPrimitiveOrNull() = runCatching { jsonPrimitive }.getOrNull()

    /** mpv can begin a song before its answer says which one the number is. */
    private suspend fun itemOf(entry: Int): Item? {
        repeat(400) { entries[entry]?.let { return it }; delay(5) }
        return null
    }

    private fun started(item: Item?) {
        val to = queue.indexOf(item ?: return)
        if (to < 0) return
        if (phase == Phase.LOADING) { if (to == index) around = null; return }
        // By itself: the song before ended, or a media key was pressed.
        index = to; openedAt = 0; phase = Phase.LOADING; stalled = false; at(0); durationMs = song(item.id)?.durationMs ?: 0; around = null; opened++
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
            // Opened so close to its end that there was nothing left to hear.
            "error" -> if (openedAt > 0 && "no audio" in error.orEmpty()) over() else broke(error.orEmpty())
            "eof" -> if (phase == Phase.READY) { if (around?.second == null) over() else overIfIdle() }
            // The Stop key. Playing again picks up from here.
            "stop" -> if (phase == Phase.READY && around != null) { at(positionMs); phase = Phase.IDLE; wanted = false; show(); save() }
        }
    }

    /** mpv goes on by itself with the next song it was told about. When it was told at the very last moment, it has already stopped. */
    private fun overIfIdle() {
        val at = opened
        scope.launch {
            repeat(100) {
                if (opened != at || phase != Phase.READY) return@launch
                val idle = CompletableDeferred<Boolean>()
                engine(after = { idle.complete(false) }) { m -> idle.complete(m.get("idle-active")?.jsonPrimitiveOrNull()?.booleanOrNull == true) }
                if (idle.await()) { if (opened == at && phase == Phase.READY) over(); return@launch }
                delay(50)
            }
        }
    }

    /** The current song is over, and mpv does nothing by itself. */
    private fun over() {
        val following = neighbour(1, repeat == Repeat.ALL)
        if (following != null) { index = following; open(play = wanted) } else { phase = Phase.ENDED; if (durationMs > 0) at(durationMs); show(); save() }
    }

    private fun broke(reason: String) {
        at(positionMs); phase = Phase.IDLE; wanted = false; stalled = false
        onProblem(queue.getOrNull(index)?.id, reason)
        show()
    }

    // ----

    private var lastSaved: SavedQueue? = null
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private fun saved() = SavedQueue(queue.map { it.id }, index, positionMs, added, order?.order, repeat)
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

    companion object {
        const val MISSING = "The player is missing. Install MB Music again."
    }
}
