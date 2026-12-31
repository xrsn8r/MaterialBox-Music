package app.materialbox.music.player

import app.materialbox.common.attempt
import app.materialbox.common.writeWhole
import app.materialbox.music.data.FileRef
import app.materialbox.music.data.Song
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * What the screens use to control the player, and to know what it's doing. All calls are on the main thread.
 * The queue lives here. mpv, started with the first song, only knows the current song and the ones next to it, which
 * is enough to go from one to the next without a gap and for the media keys. While two songs blend there are two of them.
 */
class PlayerConnection(
    private val scope: CoroutineScope,
    private val file: File,
    private val address: (String) -> String,
    private val song: (String) -> Song?,
    private val sound: Sound,
    /** Made with the first song, because it needs to know the sleep timer, which needs this player. */
    crossfade: () -> Crossfade,
    volume: Int,
    /** The current song is ready to play. */
    private val onLoaded: (String) -> Unit,
    /** What a song says about how loud it is. */
    private val onTags: (String, (String) -> String?) -> Unit = { _, _ -> },
    /** The song couldn't be played: its id and mpv's reason. Null when all is well again. */
    private val onProblem: (id: String?, reason: String?) -> Unit,
    private val options: List<String> = emptyList(),
    /** Whether the song isn't there any more. */
    private val gone: (String) -> Boolean = { false },
    private val onSkipped: (String) -> Unit = {},
    /** What came of the song so far doesn't play. Whether it's worth asking for it once more. */
    private val another: (String, halfway: Boolean) -> Boolean = { _, _ -> false },
) : OwnPlayer {
    private class Item(val id: String) { /** What mpv was told to do to its sound. */ var tune: Tune? = null }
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

    private val crossfade by lazy(crossfade)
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
        if (saved != null && saved.songs.isNotEmpty()) saved.nowPlaying().let { was -> was.only { id -> FileRef.parse(id) != null || song(id) != null }.let { load(it, if (it.songId == was.songId) saved.positionMs else 0, play = false) } }
        _ready.value = true
        scope.launch { crossfade.changes.drop(1).collect { if (phase == Phase.READY) lookAhead() } }
    }

    override fun load(from: NowPlaying, positionMs: Long, play: Boolean) {
        if (from.queue.isEmpty()) return stop()
        added = from.added; number++
        queue = from.queue.map(::Item); index = from.index.coerceIn(queue.indices); order = from.order?.takeIf { it.size == queue.size }?.let(::PlayOrder)
        if (from.repeat != repeat) repeat(from.repeat)
        if (play) return open(play = true, from = positionMs)
        alone()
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

    override fun only() {
        val item = queue.getOrNull(index) ?: return
        added = emptySet(); order = null; queue = listOf(item); index = 0
        changed()
    }

    override fun arrange(songs: List<String>) {
        if (queue.isEmpty()) return
        val places = NowPlaying(queue.map { it.id }, index, order = order?.order).arranged(songs)
        queue = places.map(queue::get); index = places.indexOf(index); order = null
        changed()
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
        leaving?.tell { it.set("pause", on) }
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
        if (leaving != null) alone()
        when (phase) {
            Phase.READY, Phase.LOADING -> { from(ms); deafUntil = System.nanoTime() + 400_000_000; engine { it.command("seek", ms / 1000.0, "absolute", "exact") } }
            Phase.ENDED -> open(play = wanted, from = ms)
            Phase.IDLE -> Unit
        }
        show()
    }

    override fun shuffle(on: Boolean) { if (on != (order != null)) { order = if (on) PlayOrder.startingWith(index, queue.size) else null; changed() } }
    override fun repeat(to: Int) { repeat = to; engineIfRunning { it.set("loop-file", if (to == Repeat.ONE) "inf" else "no") }; changed() }

    fun stop() {
        measured(); alone()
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

    @Volatile private var faded = 1f
    override fun fade(to: Float) { val v = to.coerceIn(0f, 1f); if (v != faded) { faded = v; loudness() } }
    private fun loudness() {
        // Only the latest counts, so they never queue up.
        for (d in listOfNotNull(deck, leaving)) if (d.mpv != null && d.turning.compareAndSet(false, true)) d.tell({ d.turning.set(false) }) { d.turning.set(false); it.set("volume", loudness(d)) }
    }
    /** mpv makes a cube of it. */
    private fun loudness(d: Deck) = _volume.value * faded * cbrt(d.share)

    /** The place in the list of the song [by] turns further on, in the order they play. */
    private fun neighbour(by: Int, wrap: Boolean): Int? {
        if (queue.isEmpty()) return null
        val o = order
        val to = if (o == null) (index + by).takeIf { it in queue.indices } else if (by > 0) o.after(index) else o.before(index)
        return to ?: if (!wrap) null else if (by > 0) o?.order?.first() ?: 0 else o?.order?.last() ?: queue.lastIndex
    }

    private fun changed() { show(); if (phase == Phase.READY) { surround(); lookAhead() }; save() }

    private fun show() {
        val before = _now.value
        val ids = if (before.queue.size == queue.size && queue.indices.all { before.queue[it] == queue[it].id }) before.queue else queue.map { it.id }
        val left = if (queue.isEmpty()) 0 else generateSequence(index) { i -> order.let { o -> if (o == null) (i + 1).takeIf { it < queue.size } else o.after(i) } }.drop(1).take(NowPlaying.ENOUGH).count()
        _now.value = NowPlaying(
            ids, index, moving, wanted && (phase == Phase.LOADING || phase == Phase.READY && stalled), order != null, repeat,
            durationMs, left, wanted && phase != Phase.IDLE, added, number, order?.order, jumps, sound = decoded?.takeIf { it.first === queue.getOrNull(index) }?.second,
        )
    }

    // ---- mpv. Commands run one after another in the background; what it says comes back to the main thread.

    /** One mpv, started with the first command. */
    private inner class Deck(@Volatile var share: Float = 1f) {
        @Volatile var mpv: Mpv? = null
        private val work = Channel<suspend () -> Unit>(Channel.UNLIMITED)
        /** mpv's number for an entry in its list → the song in the queue. */
        val entries = ConcurrentHashMap<Int, Item>()
        /** mpv's number for the song last opened from here, once it has answered. Lower ones are about songs that no longer matter. */
        var current = CompletableDeferred<Int?>(null)
        /** The number of the song mpv last began. */
        var begun: Int? = null
        // What's known about the song it's getting ready.
        var ready = false
        var failed = false
        var paused = false
        var durationMs = 0L
        /** Its volume is about to be changed. */
        val turning = AtomicBoolean()

        init { scope.launch(Dispatchers.IO) { for (w in work) attempt { w() } } }

        fun tell(after: () -> Unit = {}, block: (Mpv) -> Unit) {
            val at = opened
            work.trySend {
                try {
                    block(mpv?.takeIf { it.alive } ?: start(this))
                } catch (_: Mpv.MpvException) {
                    // Such as seeking in a song that isn't there yet.
                } catch (e: Exception) {
                    // Not only a closed connection: whatever went wrong, the next thing it's told has to be heard.
                    mpv?.close(); mpv = null
                    scope.launch { if (this@Deck === deck) { if (opened == at) broke(e.message ?: "") } else failed = true }
                } finally { after() }
            }
            Unit
        }
        /** After what it was already told. */
        fun close() { work.trySend { mpv?.close(); mpv = null }; work.close() }
        /** At once. */
        fun kill() { work.close(); mpv?.close(); mpv = null }
        suspend fun <T> ask(question: (Mpv) -> T?): T? { val answer = CompletableDeferred<T?>(); tell({ answer.complete(null) }) { answer.complete(question(it)) }; return answer.await() }
    }

    /** The one that plays the current song. */
    private var deck = Deck()
    /** Counts the songs opened from here, to tell what mpv does by itself from what was asked. */
    private var opened = 0
    /** Where in the song it was opened. */
    private var openedAt = 0L
    /** What mpv says, dealt with one at a time and in order. */
    private val news = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init { scope.launch { for (n in news) attempt { n() } } }

    private fun engine(after: () -> Unit = {}, block: (Mpv) -> Unit) = deck.tell(after, block)
    private fun engineIfRunning(block: (Mpv) -> Unit) { if (deck.mpv != null) engine(block = block) }

    private fun start(d: Deck): Mpv {
        val path = findMpv() ?: throw IOException(MISSING)
        d.entries.clear()
        lateinit var m: Mpv
        m = Mpv(path, listOf("--vid=no", "--audio-client-name=MB Music", "--volume=${loudness(d)}", "--volume-max=100", "--gapless-audio=weak", "--prefetch-playlist=yes", "--cache=yes",
            "--loop-file=${if (_now.value.repeat == Repeat.ONE) "inf" else "no"}", "--network-timeout=60") + options,
            observe = listOf("time-pos", "duration", "pause", "paused-for-cache"),
            onExit = { scope.launch { if (d.mpv === m) { d.mpv = null; if (d !== deck) d.failed = true else if (phase == Phase.READY || phase == Phase.LOADING) broke("") } } },
        ) { e -> heard(d, e) }
        d.mpv = m
        return m
    }

    /** Plays the current song from [from]. */
    private fun open(play: Boolean, from: Long = 0) {
        val item = queue.getOrNull(index) ?: return
        measured(); alone()
        openedAt = from; phase = Phase.LOADING; wanted = play; stalled = false; at(from); durationMs = song(item.id)?.durationMs ?: 0; opened++
        onProblem(null, null)
        show()
        deck.open(item, play, from)
        save()
    }
    private fun Deck.open(item: Item, play: Boolean, from: Long = 0, bass: Boolean = false) {
        val number = CompletableDeferred<Int?>(); current = number
        val entry = entry(item, "replace", from, bass)
        tell(after = { number.complete(null) }) { m ->
            m.set("pause", !play)
            number.complete(remember(m.command("loadfile", entry), item))
        }
    }

    private fun entry(item: Item, how: String, from: Long = 0, /** Its bass is to be turned up later. */ bass: Boolean = false): Map<String, Any> {
        val s = song(item.id)
        return mapOf("url" to address(item.id), "flags" to how, "options" to buildMap {
            put("start", if (from > 0) (from / 1000.0).toString() else "none")
            if (s != null) put("force-media-title", s.title)
            val tune = Tune(sound.level(item.id), sound.filters()); item.tune = tune
            put("af", listOf(tune.chain(), if (bass) "@low:$LOW" else "").filter { it.isNotEmpty() }.joinToString(",")); put("replaygain-fallback", tune.outside.toString())
        })
    }
    private fun Deck.remember(answer: JsonElement?, item: Item): Int? = ((answer as? JsonObject)?.get("playlist_entry_id")?.jsonPrimitive?.intOrNull)?.also { entries[it] = item }

    private var around: Pair<Item?, Item?>? = null
    /** Tells mpv which songs are next to the current one. */
    private fun surround() {
        val wrap = repeat == Repeat.ALL
        val both = neighbour(-1, wrap)?.let(queue::get) to neighbour(1, wrap)?.let(queue::get)
        if (both == around) return
        around = both
        val after = both.second?.let { entry(it, "append") }; val before = both.first?.let { entry(it, "append") }
        val d = deck
        engine { m ->
            m.command("playlist-clear")
            both.second?.let { d.remember(m.command("loadfile", after!!), it) }
            both.first?.let { d.remember(m.command("loadfile", before!!), it); m.command("playlist-move", if (both.second == null) 1 else 2, 0) }
        }
    }

    private fun heard(d: Deck, e: JsonObject) {
        val entry = e["playlist_entry_id"]?.jsonPrimitive?.intOrNull
        val value = e["data"]?.jsonPrimitiveOrNull()
        /** [aside] is for when it isn't the one that plays the current song. */
        fun then(aside: suspend () -> Unit = {}, what: suspend () -> Unit) { news.trySend { if (d === deck) what() else aside() } }
        when (e["event"]?.jsonPrimitive?.contentOrNull) {
            "start-file" -> then({ d.begun = entry }) { d.begun = entry; if (matters(entry)) started(itemOf(entry!!)) }
            "file-loaded" -> then({ d.ready = true }) { if (matters(d.begun)) loaded() }
            "end-file" -> { val why = e["reason"]?.jsonPrimitive?.contentOrNull; val error = e["file_error"]?.jsonPrimitive?.contentOrNull; then({ d.failed = true }) { if (matters(entry)) ended(itemOf(entry!!), why, error) } }
            "property-change" -> when (e["name"]?.jsonPrimitive?.contentOrNull) {
                "time-pos" -> value?.doubleOrNull?.let { s -> then { if (phase == Phase.READY && System.nanoTime() > deafUntil) at((s * 1000).toLong()) } }
                "duration" -> value?.doubleOrNull?.let { s -> then({ d.durationMs = (s * 1000).toLong() }) { if ((phase == Phase.READY || phase == Phase.LOADING) && matters(d.begun)) { durationMs = (s * 1000).toLong(); show(); if (phase == Phase.READY) lookAhead() } } }
                // Changed with the media keys, or in Windows' own controls.
                "pause" -> value?.booleanOrNull?.let { p -> then({ d.paused = p; if (p && d === leaving) pausedAside(d) }) { if (phase == Phase.READY && wanted == p) { at(positionMs); wanted = !p; leaving?.tell { it.set("pause", p) }; show(); save() } } }
                "paused-for-cache" -> value?.booleanOrNull?.let { s -> then { if (stalled != s) { at(positionMs); stalled = s; show() } } }
            }
        }
    }
    /** Whether mpv's news is about the song opened last or one after it, rather than what played before that. */
    private suspend fun matters(entry: Int?): Boolean {
        while (true) {
            val asked = deck.current; val first = asked.await()
            if (asked === deck.current) return entry != null && first != null && entry >= first
        }
    }
    private fun JsonElement.jsonPrimitiveOrNull() = runCatching { jsonPrimitive }.getOrNull()

    /** mpv can begin a song before its answer says which one the number is. */
    private suspend fun itemOf(entry: Int): Item? {
        repeat(400) { deck.entries[entry]?.let { return it }; delay(5) }
        return null
    }

    private fun started(item: Item?) {
        val to = queue.indexOf(item ?: return)
        if (to < 0) return
        if (phase == Phase.LOADING) { if (to == index) around = null; return }
        // By itself: the song before ended, or a media key was pressed.
        measured(); alone()
        index = to; openedAt = 0; phase = Phase.LOADING; stalled = false; at(0); durationMs = song(item.id)?.durationMs ?: 0; around = null; opened++
        onProblem(null, null)
        show(); save()
    }

    private fun loaded() {
        if (phase != Phase.LOADING) return
        phase = Phase.READY; skips = 0; at(heardMs)
        surround()
        show(); lookAhead()
        queue.getOrNull(index)?.let { onLoaded(it.id); measure(it); listen(it) }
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

    /** What the current song turned out to be, once mpv decodes it. */
    private var decoded: Pair<Item, FileSound>? = null
    private fun listen(item: Item) {
        if (decoded?.first === item) return
        val at = opened; val d = deck
        scope.launch {
            repeat(40) {
                val s = d.ask { m ->
                    fun text(what: String) = m.get(what)?.jsonPrimitiveOrNull()?.contentOrNull.orEmpty()
                    val rate = m.get("audio-params/samplerate")?.jsonPrimitiveOrNull()?.intOrNull ?: return@ask null
                    FileSound.named(text("audio-codec-name"), rate, text("audio-params/format"), (m.get("current-tracks/audio/demux-bitrate") ?: m.get("audio-bitrate"))?.jsonPrimitiveOrNull()?.doubleOrNull?.toInt())
                }
                if (opened != at || d !== deck || queue.getOrNull(index) !== item) return@launch
                if (s != null) { decoded = item to s; show(); return@launch }
                delay(250)
            }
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
        if (following != null) { index = following; open(play = wanted) } else { measured(); phase = Phase.ENDED; if (durationMs > 0) at(durationMs); show(); save() }
    }

    /** Songs passed over in a row, so a queue where everything is gone comes to an end. */
    private var skips = 0

    private fun broke(reason: String) {
        val id = queue.getOrNull(index)?.id; val next = neighbour(1, repeat == Repeat.ALL)
        if (id != null && wanted && another(id, positionMs > 0)) return open(play = true, from = positionMs)
        if (id != null && next != null && wanted && gone(id) && skips++ < queue.size) { onSkipped(id); index = next; return open(play = true) }
        alone()
        at(positionMs); phase = Phase.IDLE; wanted = false; stalled = false
        onProblem(queue.getOrNull(index)?.id, reason)
        show()
    }

    // ---- Blending. Shortly before the current song ends, a second mpv gets the next one ready. Then the two change places.

    private class Plan(val song: Item, val next: Item, val ms: Long, val mix: Mix?)
    private var plan: Plan? = null
    private var ahead: Job? = null
    /** Holds the next song, ready to begin. */
    private var standby: Deck? = null
    /** Plays the end of the song before. */
    private var leaving: Deck? = null
    private var blending: Job? = null

    /** Only the current song from here on, as loud as it's meant to be. */
    private fun alone() { forget(); blending?.cancel(); leaving?.close(); leaving = null; if (deck.share != 1f) { deck.share = 1f; loudness() } }
    private fun forget() {
        ahead?.cancel(); plan = null; standby?.close(); standby = null
        if (bending) { bending = false; engineIfRunning { it.set("speed", 1.0); it.command("af", "remove", "@low") } }
    }
    /** The current song is getting to the tempo of the next one. */
    private var bending = false
    /** How long it takes from telling mpv to play until it's heard, as it was the last time. */
    private var startsAfterMs = 60.0
    /** For tests: how far the two are from being on the beat together, in milliseconds. */
    @Volatile internal var offBeatMs: Double? = null
        private set

    private fun lookAhead() {
        val song = queue.getOrNull(index); val next = if (repeat == Repeat.ONE) null else neighbour(1, repeat == Repeat.ALL)?.let(queue::get)
        val ms = crossfade.between(song?.id, durationMs, next?.id)
        // Not when it's already past where they'd meet.
        val mix = (if (ms > 0) crossfade.mix(song?.id, durationMs, next?.id) else null)?.takeIf { it.atMs - positionMs > SOON_MS }
        plan.let { p -> if (p != null && ahead?.isActive == true && p.song === song && p.next === next && p.ms == ms && (p.mix == mix || bending)) return }
        forget()
        if (song == null || next == null || ms == 0L) return
        val p = Plan(song, next, ms, mix); plan = p
        ahead = scope.launch {
            while (true) {
                if (!moving) { now.first { it.playing }; continue }
                // Until its end, or until it has to be over because of the mix.
                val left = if (mix != null) mix.atMs + ms - startsAfterMs.toLong() - positionMs else durationMs - TAIL_MS - positionMs
                val early = left - ms - if (mix != null) BEND_MS + 2_000 else AHEAD_MS
                if (early > 0) { standby?.close(); standby = null; delay(early.coerceAtMost(1_000)); continue }
                // Too late, so this time they follow each other as usual.
                if (left < Crossfade.SHORTEST) return@launch
                // Two at once are enough.
                if (leaving != null) { delay(100); continue }
                val d = standby ?: Deck(share = 0f).also { standby = it; it.open(next, play = false, bass = mix?.onTheBeat == true) }
                if (d.failed) return@launch
                if (mix != null && mix.onTheBeat && d.ready && left - ms < BEND_MS) {
                    if (!bending) { bending = true; engine { it.command("af", "add", "@low:" + LOW) } }
                    val speed = 1 + (mix.speed - 1) * (1 - (left - ms).toDouble() / BEND_MS).coerceIn(0.0, 1.0)
                    if (left > ms + 100) { if (mix.speed != 1.0) engine { it.set("speed", speed) }; delay(100); continue }
                }
                if (d.ready && left <= ms + 15) { if (d.has(ms + 1_000)) { blend(p, d); return@launch } else delay(100) } else delay((left - ms).coerceIn(5, 200))
            }
        }
    }
    /** Whether enough of its song is here to begin. */
    private suspend fun Deck.has(ms: Long) = ask { m -> m.get("demuxer-cache-idle")?.jsonPrimitiveOrNull()?.booleanOrNull == true || (m.get("demuxer-cache-duration")?.jsonPrimitiveOrNull()?.doubleOrNull ?: 0.0) * 1000 >= ms } == true

    private fun blend(p: Plan, d: Deck) {
        val mix = p.mix; val to = queue.indexOf(p.next); val ms = if (mix != null) mix.overMs else minOf(p.ms, durationMs - TAIL_MS - positionMs)
        if (to < 0 || ms <= 0) return
        measured()
        val before = deck; leaving?.close(); leaving = before; deck = d; standby = null; plan = null; bending = false; offBeatMs = null
        // The one before is only to play to its end.
        before.tell { it.command("playlist-clear") }
        d.tell { it.set("pause", false) }
        index = to; openedAt = 0; stalled = false; at(0); durationMs = d.durationMs.takeIf { it > 0 } ?: song(p.next.id)?.durationMs ?: 0; around = null; opened++
        onProblem(null, null)
        surround(); show(); save()
        onLoaded(p.next.id); measure(p.next); listen(p.next)
        blending?.cancel(); blending = scope.launch {
            var done = 0.0; var last = System.nanoTime(); var ticks = 0; var bass = Double.NaN to Double.NaN
            while (done < ms) {
                delay(20)
                val t = System.nanoTime(); if (moving) done += (t - last) / 1e6; last = t
                if (mix != null) {
                    d.share = mix.into(done); before.share = mix.out(done); loudness()
                    if (mix.onTheBeat) {
                        // What the bass needs on top of how loud the whole song is.
                        fun db(low: Float, all: Float) = (20 * log10((low + 1e-4) / (all + 1e-4))).toDouble().coerceIn(-40.0, 6.0)
                        val now = db(mix.bassInto(done), d.share) to db(mix.bassOut(done), before.share)
                        if (!(abs(now.first - bass.first) < 0.2)) d.tell { it.bass(now.first) }
                        if (!(abs(now.second - bass.second) < 0.2)) before.tell { it.bass(now.second) }
                        bass = Pair(if (abs(now.first - bass.first) < 0.2) bass.first else now.first, if (abs(now.second - bass.second) < 0.2) bass.second else now.second)
                        if (++ticks % 6 == 0 && moving) together(mix, before, d)
                    }
                    continue
                }
                // The two together stay as loud as each of them.
                val turn = (done / ms).coerceAtMost(1.0) * PI / 2
                d.share = sin(turn).toFloat(); before.share = cos(turn).toFloat().coerceAtLeast(0f)
                loudness()
            }
            d.share = 1f; leaving = null; loudness(); before.close()
            if (mix?.onTheBeat == true) d.tell { it.bass(0.0) }
        }
        lookAhead()
    }
    private fun Mpv.bass(db: Double) { command("af-command", "low", "g", String.format(Locale.ROOT, "%.2f", db), "lowshelf@low") }

    /** Sees to it that the song before is where it should be for both to be on the beat, by playing it a little faster or slower. */
    private suspend fun together(mix: Mix, before: Deck, d: Deck) {
        suspend fun Deck.place() = ask { m -> val asked = System.nanoTime(); m.get("audio-pts")?.jsonPrimitiveOrNull()?.doubleOrNull?.let { it * 1000 to (asked + System.nanoTime()) / 2 } }
        val new = d.place() ?: return; val old = before.place() ?: return
        if (new.first <= 0) return
        val should = mix.atMs + (new.first + (old.second - new.second) / 1e6) * mix.speed; val off = should - old.first
        // It was told to begin this much too late or too early, which is good to know for the next time.
        if (offBeatMs == null) startsAfterMs = (startsAfterMs - off / 2).coerceIn(0.0, 400.0)
        offBeatMs = off
        before.tell { it.set("speed", mix.speed * (1 + (off / 1000).coerceIn(-0.05, 0.05))) }
    }

    /** A media key can reach the one that's leaving. Unless it was told to pause and has heard otherwise since, it's meant for both. */
    private fun pausedAside(d: Deck) { scope.launch { delay(150); if (d === leaving && d.paused && wanted) pause(true) } }

    // ---- How it sounds. Without the equalizer mpv only gets a level, and leaves the sound as it is otherwise.

    /** What's done to one song: its level, and the equalizer's filters. */
    private class Tune(val level: Level, val filters: List<Filter>, val measures: Boolean = level.measure) {
        @Volatile var gain = level.gain
        val shaped get() = filters.isNotEmpty()
        /** The limiter has to come after the level, so then it's part of the filters. */
        val outside get() = if (shaped) 0f else gain

        fun chain() = listOfNotNull(
            "@level:lavfi=[ebur128=metadata=1:peak=sample:dualmono=true]".takeIf { measures },
            if (shaped) filters.withIndex().joinToString(",", "@eq:lavfi=[aformat=sample_rates=32000|44100|48000|88200|96000|176400|192000|352800|384000,volume@gain=volume=${gain}dB:precision=double,", ",alimiter=limit=0.98:attack=5:release=80:level=disabled]") { (i, f) ->
                val name = when (f.kind) { Filter.Kind.LOW -> "lowshelf"; Filter.Kind.PEAK -> "equalizer"; Filter.Kind.HIGH -> "highshelf" }
                String.format(Locale.ROOT, "%s@b%d=f=%.2f:t=q:w=%.4f:g=%.3f", name, i, f.hz, f.q, f.gain)
            } else null,
        ).joinToString(",")
    }

    private var measuring: Job? = null
    /** Where in the song measuring began, and what it has come to. */
    private var heardFrom = 0L
    private var reading: Reading? = null
    /** From before a jump to another place, after which mpv starts measuring again. */
    private var earlier: Reading? = null
    private val heard get() = listOfNotNull(reading, earlier).maxByOrNull { it.seconds }
    private fun from(ms: Long) { earlier = heard; reading = null; heardFrom = ms }
    private class Reading(val lufs: Float, val peak: Float, val seconds: Float)

    /** The loudness a file names itself, if it does. */
    private fun ask(item: Item) = engineIfRunning { m ->
        fun read(of: String) = listOf("gain", "peak").mapNotNull { what -> m.get("current-tracks/audio/replaygain-$of-$what")?.jsonPrimitiveOrNull()?.contentOrNull?.let { "REPLAYGAIN_${of}_$what".uppercase() to it } }
        val track = read("track"); val album = read("album")
        // mpv repeats the song's own numbers when the file has none for the album.
        val found = (track + if (album.map { it.second } == track.map { it.second }) emptyList() else album).toMap()
        if (found.isNotEmpty()) scope.launch { onTags(item.id, found::get) }
    }

    /** Listens along while a song plays for the first time. */
    private fun measure(item: Item) {
        ask(item)
        measuring?.cancel(); reading = null; earlier = null; heardFrom = openedAt
        if (item.tune?.measures != true) return
        val at = opened
        measuring = scope.launch {
            while (opened == at) {
                delay(if ((heard?.seconds ?: 0f) < 90) 500 else 2_000)
                if (!moving) continue
                val answer = CompletableDeferred<JsonObject?>()
                engine(after = { answer.complete(null) }) { m -> answer.complete(m.get("af-metadata/level") as? JsonObject) }
                val said = answer.await() ?: continue
                fun number(name: String) = said["lavfi.r128.$name"]?.jsonPrimitiveOrNull()?.contentOrNull?.toFloatOrNull()?.takeIf { it.isFinite() }
                val lufs = number("I")?.takeIf { it > -70 } ?: continue
                // Some versions say it in dB.
                val peak = number("sample_peak")?.let { if (it <= 0) 10f.pow(it / 20) else it } ?: 1f
                val seconds = (positionMs - heardFrom) / 1000f
                if (opened != at || seconds <= 0) continue
                reading = Reading(lufs, peak, seconds)
                item.tune?.let { raise(it, settled(it.level, it.filters)) }
            }
        }
    }

    /** The song is over, or another one is about to play. */
    private fun measured() {
        val r = heard ?: return; val id = _now.value.songId
        reading = null; earlier = null; measuring?.cancel()
        if (id != null) sound.measured(id, r.lufs, r.peak, r.seconds, durationMs)
    }

    /** A guess is corrected by what has been heard since. */
    private fun settled(level: Level, filters: List<Filter>): Float {
        val r = heard?.takeIf { !level.sure } ?: return level.gain
        return Sound.settle(level.gain, Sound.gain(Loudness(r.lufs, r.peak)) - Sound.reserve(filters), r.seconds)
    }

    private fun raise(t: Tune, gain: Float) {
        if (abs(gain - t.gain) < 0.05f) return
        t.gain = gain
        engineIfRunning { m -> if (t.shaped) m.command("af-command", "eq", "volume", "${gain}dB", "volume@gain") else m.set("replaygain-fallback", gain) }
    }

    private var next: Job? = null
    /** Something about the sound was changed while a song plays. */
    private fun retune() {
        val item = queue.getOrNull(index) ?: return; val old = item.tune ?: return
        if (phase != Phase.READY && phase != Phase.LOADING) return
        val filters = sound.filters(); val level = sound.level(item.id)
        if (filters === old.filters && level.gain == old.level.gain && level.sure == old.level.sure) return
        if (filters.isEmpty() == old.filters.isEmpty()) {
            val t = Tune(level, filters, old.measures); item.tune = t; t.gain = old.gain
            if (filters !== old.filters) engineIfRunning { m -> filters.forEachIndexed { i, f -> m.command("af-command", "eq", "g", String.format(Locale.ROOT, "%.3f", f.gain), "${if (i == 0) "lowshelf" else if (i == filters.lastIndex) "highshelf" else "equalizer"}@b$i") } }
            raise(t, settled(level, filters))
        } else {
            val t = Tune(level, filters); item.tune = t; from(positionMs); t.gain = settled(level, filters)
            engineIfRunning { m -> m.set("replaygain-fallback", t.outside); m.set("af", t.chain()) }
        }
        // The songs next to it get the same, once it stays like that.
        next?.cancel(); next = scope.launch { delay(600); if (phase == Phase.READY) { around = null; surround(); if (standby != null) { forget(); lookAhead() } } }
    }

    init { scope.launch { sound.changes.drop(1).collect { retune() } } }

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
        for (d in listOfNotNull(deck, leaving, standby)) d.kill()
    }

    /** For rendering screens without a player. */
    fun pretend(now: NowPlaying, positionMs: Long = 0) { _now.value = now; heardMs = positionMs }

    companion object {
        const val MISSING = "The player is missing. Install MB Music again."
        /** How long before it's needed the next song is made ready. */
        private const val AHEAD_MS = 6_000L
        /** How long it takes to get to another tempo. */
        private const val BEND_MS = 7_000L
        private const val SOON_MS = 1_500L
        /** The bass, on its own control. */
        private const val LOW = "lavfi=[lowshelf@low=f=160:t=q:w=0.7:g=0]"
        /** At the very end of a song mpv has passed on everything it has, and its volume can't be changed any more. */
        private const val TAIL_MS = 400L
    }
}
