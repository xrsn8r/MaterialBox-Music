package app.materialbox.music.connect

import app.materialbox.common.attempt
import app.materialbox.common.Account
import app.materialbox.music.data.Song
import app.materialbox.common.writeWhole
import app.materialbox.music.player.MusicPlayer
import app.materialbox.music.player.NowPlaying
import app.materialbox.music.player.OwnPlayer
import app.materialbox.music.player.SleepTimer
import app.materialbox.music.player.Volume
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.put

/** What the screens show about Connect. */
data class ConnectState(
    val status: Status = Status.OFF,
    /** Every device that has the app open, this one included. */
    val devices: List<ConnectDevice> = emptyList(),
    /** The other device that plays, when this one is its remote control. */
    val elsewhere: ConnectDevice? = null,
    /** Another device that plays the shared queue while this one plays something of its own. */
    val apart: ConnectDevice? = null,
    /** The device the music is on its way to. */
    val moving: String? = null,
) {
    enum class Status { /** Not signed in to a sync server, or without its key. */ OFF, CONNECTING, ONLINE, OFFLINE, OLD_SERVER }
}

/**
 * One queue for all your devices. At most one of them plays it: the host. The others show what it plays and ask it
 * to do things, so every change is made in one place. While nothing plays there's no host, each device has a copy,
 * and the first to press play goes on with it.
 *
 * Everything here happens on the main thread.
 */
class Connect internal constructor(
    private val file: File, private val scope: CoroutineScope, private val kind: String,
    private val own: OwnPlayer, private val timer: SleepTimer, private val volume: Volume?, private val ownProblem: StateFlow<String?>,
    private val song: (String) -> Song?,
    /** Songs from another device, before they're played here. */
    private val meet: (List<Song>) -> Unit,
    private val refused: () -> Unit,
    /** New songs were put on here, by you or from another device. */
    private val played: () -> Unit = {},
    wire: (quiet: () -> Boolean) -> Wire,
    private val clock: () -> Long = System::currentTimeMillis, private val nanos: () -> Long = System::nanoTime,
    private val working: CoroutineDispatcher = Dispatchers.Default,
) {
    @Serializable private data class Kept(val profile: String? = null, val at: Long = 0)

    /** The shared queue as last heard, and when that was. */
    private inner class Shared(val host: String?, val queue: SharedQueue, val state: SharedState, val ageMs: Long, val heard: Long = nanos()) {
        val positionMs get() = if (!state.playing) state.positionMs else (state.positionMs + ageMs + (nanos() - heard) / 1_000_000).let { if (state.durationMs > 0) it.coerceAtMost(state.durationMs) else it }
        fun with(state: SharedState) = Shared(host, queue, state, 0)
    }
    /** The part of the queue that counts as changing it. */
    private data class Core(val queue: List<String>, val index: Int, val order: List<Int>?, val repeat: Int, val added: Set<String>, val jumps: Int)
    private fun NowPlaying.core() = Core(queue, index, order, repeat, added, jumps)
    private val NowPlaying.busy get() = playing || loading

    private val visible = MutableStateFlow(kind != PHONE)
    private val glancing = MutableStateFlow(false)
    private val link = wire { !visible.value && !glancing.value && kind == PHONE }
    private val _state = MutableStateFlow(ConnectState())
    val state: StateFlow<ConnectState> = _state
    private val _songs = MutableStateFlow<Map<String, Song>>(emptyMap())
    /** What the shared songs are called, for those this device doesn't know. */
    val songs: StateFlow<Map<String, Song>> = _songs
    private val _problem = MutableStateFlow<String?>(null)
    /** Why the music isn't playing, here or on the other device. */
    val problem: StateFlow<String?> = _problem
    private val _level = MutableStateFlow<Float?>(null)
    /** How loud the other device plays. Null when it can't say. */
    val level: StateFlow<Float?> = _level
    private val _sleep = MutableStateFlow<Long?>(null)
    /** When the sleep timer stops the music, wherever it plays. See [SleepTimer.at]. */
    val sleep: StateFlow<Long?> = _sleep

    private val disk = working.limitedParallelism(1)
    private var seals: Seals? = null
    private var kept = Kept()
    /** The first news since connecting has arrived. */
    private var met = false
    private var devices = emptyList<ConnectDevice>()
    private val me get() = devices.firstOrNull { it.self }?.id
    private var shared: Shared? = null
    /** This device plays the shared queue. */
    private var hosting = false
    /** This device plays something of its own, as another was already playing when it connected. */
    private var apart = false
    /** The host this device is a remote control for. */
    private var remote: ConnectDevice? = null
    /** The player's queue when it last matched the shared one. */
    private var base: Core? = null
    private var busyBefore = false
    private var started = false

    // ---- Life

    /** [accounts] is null while there's nothing to connect to. Call it once everything is read from storage. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun start(accounts: Flow<Account?>) {
        scope.launch {
            kept = withContext(disk) { runCatching { Json.decodeFromString(Kept.serializer(), file.readText()) }.getOrDefault(Kept()) }
            // Songs coming back from last time aren't a change.
            withTimeoutOrNull(5_000) { own.ready.first { it } }
            base = own.now.value.core(); busyBefore = own.now.value.busy; started = true
            // A phone in a pocket only stays connected while it plays, or for a while after.
            val stay = combine(visible, glancing, own.now.map { it.busy }.distinctUntilChanged()) { seen, glance, busy -> (seen || glance) to busy }.transformLatest { (seen, busy) ->
                if (!seen && !busy) delay(if (hosting) STAY_MS else LEAVE_MS)
                emit(seen || busy)
            }.distinctUntilChanged()
            combine(accounts, stay) { a, on -> signedIn = a != null; a.takeIf { on } }.distinctUntilChanged().collectLatest { a ->
                if (a == null) return@collectLatest
                if (kept.profile != a.profile) { keep(Kept(a.profile, 0)) }
                seals = Seals(a.key); stopped = false
                try {
                    link.run(a, kind, { s -> _state.update { it.copy(status = s) } }, refused, ::hear)
                } finally { leave() }
            }
        }
    }

    /** Whether the app is on screen. */
    fun visible(on: Boolean) { visible.value = on; if (on) link.nudge() }

    private var signedIn: Boolean? = null
    private var glance: Job? = null
    /** For a button outside the app: finds out what the other devices do before it's obeyed, unless that takes too long. */
    suspend fun reach() {
        if (met || signedIn == false) return
        glancing.value = true; glance?.cancel()
        glance = scope.launch { delay(GLANCE_MS); glancing.value = false }
        withTimeoutOrNull(REACH_MS) { while (!met && signedIn != false) delay(25) }
    }

    /** On the way out, so that emptying this player doesn't empty the shared queue. */
    fun stop() { stopped = true; leave(adopt = false) }
    private var stopped = false

    /** Goes on alone, with a copy of the shared queue. */
    private fun leave(adopt: Boolean = true) {
        goodbye?.cancel(); goodbye = null
        val s = shared; val was = remote != null
        met = false; hosting = false; apart = false; remote = null; far = null; moving = null; devices = emptyList(); shared = null; onServer = null; sent = null
        if (adopt && was && s != null) copy(s)
        publish()
    }

    private fun keep(new: Kept) {
        if (new == kept) return
        kept = new
        scope.launch(disk) { runCatching { file.writeWhole(Json.encodeToString(Kept.serializer(), new).toByteArray()) } }
    }
    private fun stamp(at: Long = clock()) = keep(kept.copy(at = at))

    // ---- What others say

    private var goodbye: Job? = null

    private suspend fun hear(h: Heard) {
        if (stopped) return
        when (h) {
            is Heard.Devices -> {
                devices = h.all
                done.keys.retainAll(h.all.mapTo(HashSet()) { it.id })
                val host = remote
                if (host != null && h.all.none { it.id == host.id }) parting() else if (host != null) { goodbye?.cancel(); goodbye = null }
                // The other player is gone, so what plays here is what's shared from now on.
                if (met && apart) decide(false)
                publish()
            }
            is Heard.Shared -> {
                val s = seals ?: return
                val (queue, state) = withContext(working) { h.queue?.let(s::queue) to h.state?.let(s::state) }
                val first = !met; val songs = queue ?: shared?.queue
                epoch++; met = true; serverHost = h.host
                shared = if (state == null || songs == null) null else Shared(h.host, songs, state, h.ageMs)
                onServer = shared?.queue; sent = null
                if (first) offering = false
                if (h.host == moving) moving = null
                if (queue != null) _songs.value = queue.songs.associateBy { it.id }
                // It has followed what was asked of it, so there's no more need to guess.
                if (shared?.host != remote?.id || (state?.done?.get(me) ?: 0) >= asked) far = null
                goodbye?.cancel(); goodbye = null
                decide(first)
                publish()
            }
            is Heard.Message -> { val s = seals ?: return; val m = me ?: return; withContext(working) { s.ask(h.body, h.from, m) }?.let { obey(h.from, it) } }
            is Heard.Gone -> { say("${devices.firstOrNull { it.id == h.device }?.name ?: "That device"} isn't connected any more."); publish() }
            Heard.Lost -> {
                // Often it's back in a second, such as when a phone goes from Wi-Fi to mobile data.
                met = false
                parting()
                publish()
            }
        }
    }

    /** The host is out of sight. Unless that's over soon, its queue can go on here. */
    private fun parting() {
        if (goodbye?.isActive == true) return
        goodbye = scope.launch { delay(GRACE_MS); if (met) decide(false) else { val s = shared; if (remote != null && s != null) { remote = null; copy(s) }; devices = emptyList() }; publish() }
    }

    /** Who plays, after something was heard. */
    private fun decide(first: Boolean) {
        val s = shared; val mine = own.now.value; val busy = mine.busy || settling?.play == true
        val other = devices.firstOrNull { !it.self && it.id == s?.host }
        when {
            s != null && s.host == me && (hosting || busy) -> { hosting = true; apart = false; remote = null; changed() }
            other != null -> {
                hosting = false
                if (busy && first && s!!.state.busy) apart = true
                else if (busy && first && !apart) return claim()
                else if (busy && !apart) own.pause()
                if (!busy) apart = false
                remote = other.takeIf { !apart }
                // It went along with the music.
                if (remote != null) timer.set(null)
            }
            busy -> claim()
            else -> {
                hosting = false; apart = false; remote = null
                when {
                    s == null -> if (mine.queue.isNotEmpty()) offer()
                    // The order in which the server heard things counts. Only what happened out of its sight is told apart by time.
                    !first || mine.queue.isEmpty() || s.state.at > kept.at -> copy(s)
                    // The last to play it knows best where it stopped.
                    s.state.at < kept.at || s.host == me -> offer()
                    else -> copy(s)
                }
            }
        }
    }

    /** Takes over the shared queue without playing it. */
    private fun copy(s: Shared) {
        stamp(s.state.at)
        val at = s.positionMs
        if (s.queue.sameAs(own.now.value) && s.state.index == own.now.value.index && s.state.repeat == own.now.value.repeat && abs(at - own.positionMs) < NEAR_MS) { base = own.now.value.core(); return }
        load(s, at, play = false)
    }

    // ---- The player here

    /** Until this player has caught up with what it was given, its news is old. */
    private class Settling(val from: Shared, val positionMs: Long, val play: Boolean, val job: Job)
    private var settling: Settling? = null

    private fun load(s: Shared, positionMs: Long, play: Boolean) {
        meet(s.queue.songs)
        settling?.job?.cancel()
        settling = Settling(s.with(s.state.copy(positionMs = positionMs, playing = false, loading = play)), positionMs, play, scope.launch { delay(SETTLE_MS); settled() })
        own.load(NowPlaying(s.queue.ids, s.state.index, shuffle = s.queue.order != null, repeat = s.state.repeat, added = s.queue.added, order = s.queue.order), positionMs, play)
        ownChanged()
    }

    private fun settled() { settling?.job?.cancel(); settling = null; base = own.now.value.core(); busyBefore = own.now.value.busy; publish(); changed() }

    private fun ownChanged() {
        val now = own.now.value
        settling?.let { s ->
            if (now.queue == s.from.queue.ids && now.index == s.from.state.index && now.order == s.from.queue.order && now.busy == s.play) settled() else show()
            return
        }
        val started = now.busy && !busyBefore; val different = now.core() != base
        busyBefore = now.busy
        if (different) { base = now.core(); if (remote == null) stamp() }
        when {
            !met -> Unit
            hosting -> changed()
            // Started here by other means, such as the buttons on headphones: what's shared goes on here.
            started && remote != null -> if (shared?.queue?.songs.isNullOrEmpty()) claim() else take(there!!.positionMs, true)
            started && !apart -> claim()
            apart -> if (!now.busy) decide(false)
            remote == null && different -> offer()
        }
        publish()
    }

    /** Call it before songs that were chosen for this device are put in its player from outside the app, such as in the car. Otherwise the shared queue would go on instead. */
    fun playHere() { if (remote != null) claim() }

    /** This device plays from now on. */
    private fun claim() { hosting = true; apart = false; remote = null; far = null; stamp(); changed(); publish() }
    /** Nobody plays, but the queue is a different one now. */
    private fun offer() { offering = true; changed() }

    private var resting: Job? = null
    /** After a long pause any device may go on with the queue, so pressing play never starts one that was left behind. */
    private fun rest() {
        if (!hosting || own.now.value.busy || settling?.play == true) { resting?.cancel(); resting = null }
        else if (resting == null) resting = scope.launch { delay(REST_MS); resting = null; if (hosting) { hosting = false; if (met) offer(); publish() } }
    }

    // ---- Telling the others

    private val outbox = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private var waiting = false
    private var offering = false
    /** Goes up with everything that's heard, to notice news that came in while something was being sealed. */
    private var epoch = 0
    private var serverHost: String? = null
    private var onServer: SharedQueue? = null
    private var sent: Shared? = null
    private val done = HashMap<String, Long>()

    private fun changed() {
        if (waiting || !met || !(hosting || offering)) return
        waiting = true
        // Changes often come in twos and threes.
        outbox.trySend { delay(if (sent == null) 0 else TOGETHER_MS); waiting = false; tell() }
    }

    private suspend fun tell() {
        while (met && (hosting || offering)) {
            val s = seals ?: return; val m = me ?: return
            val what = if (!hosting) "put" else if (serverHost == m) "state" else "claim"
            val now = settling?.from
            val mine = own.now.value; val before = onServer
            val queue = now?.queue ?: if (before?.sameAs(mine) == true) before else SharedQueue(mine.queue.map { song(it) ?: unknown(it) }, mine.added, mine.order)
            val state = (now?.state ?: SharedState(mine.index, own.positionMs, mine.durationMs, mine.playing, mine.loading, mine.repeat))
                .copy(volume = volume?.level?.value, problem = ownProblem.value, at = kept.at, done = done.toMap(), sleep = timer.at.value)
            sent?.let { if (what == "state" && queue === before && same(it, state)) return }
            val at = epoch
            val (a, b) = withContext(working) { s.seal(state) to if (queue === before) null else s.seal(queue) }
            // Something came in meanwhile, which may have changed whose turn it is.
            if (at != epoch) continue
            if ((b?.length ?: 0) > MAX_QUEUE) { say("This queue is too long to share with your other devices."); offering = false; return }
            if (!link.say(what) { put("state", a); b?.let { put("queue", it) } }) return
            offering = false
            serverHost = if (hosting) m else null; onServer = queue
            sent = Shared(serverHost, queue, state, 0)
            // What this device shows once another one takes over, until there's news from it.
            shared = sent
            return
        }
    }

    /** Nothing that others couldn't work out themselves. */
    private fun same(before: Shared, now: SharedState) =
        before.state.copy(positionMs = 0, at = 0) == now.copy(positionMs = 0, at = 0) && abs(before.positionMs - now.positionMs) < NEAR_MS

    private fun unknown(id: String) = Song(id, "Unknown song", null, "", "", null, null, "", 0)

    // ---- Doing what others ask

    private fun obey(from: String, ask: Ask) {
        val now = own.now.value
        val there = now.queue.getOrNull(ask.index) == ask.song
        if (ask.what != Ask.What.TAKE && !hosting) return
        if (ask.songs.isNotEmpty()) { _songs.update { it + ask.songs.associateBy { s -> s.id } }; meet(ask.songs) }
        val ids = ask.songs.map { it.id }
        when (ask.what) {
            Ask.What.TAKE -> { done[from] = ask.n; if (!hosting) take(ask.ms, ask.on); return }
            Ask.What.PLAY -> { own.play(ids, ask.index, ask.on); played() }
            Ask.What.ARRANGE -> own.arrange(ids)
            Ask.What.PLAY_NEXT -> own.playNext(ids)
            Ask.What.ADD -> own.addToQueue(ids)
            Ask.What.REMOVE -> if (there) own.remove(ask.index)
            Ask.What.SKIP -> if (there) own.skipTo(ask.index)
            Ask.What.PLAYING -> if (now.busy != ask.on) own.toggle()
            Ask.What.NEXT -> own.next()
            Ask.What.PREVIOUS -> own.previous()
            Ask.What.SEEK -> if (now.songId == ask.song) own.seekTo(ask.ms)
            Ask.What.SHUFFLE -> own.shuffle(ask.on)
            Ask.What.REPEAT -> own.repeat(ask.to)
            Ask.What.VOLUME -> volume?.set(ask.level)
            Ask.What.SLEEP -> timer.set(ask.ms.takeIf { ask.on })
        }
        done[from] = ask.n
        changed()
    }

    /** Goes on here with what was playing elsewhere. */
    private fun take(positionMs: Long, play: Boolean) {
        val s = shared?.takeIf { it.queue.songs.isNotEmpty() } ?: return
        if (remote != null || !hosting) s.state.sleep?.takeIf { it == SleepTimer.END_OF_SONG || it > clock() }?.let(timer::set)
        hosting = true; apart = false; remote = null; far = null
        stamp()
        load(s, positionMs, play)
        changed(); publish()
    }

    // ---- Asking others

    /** What the host will say in a moment, so buttons and sliders answer right away. */
    private var far: Shared? = null
    private var asked = 0L
    private val there get() = far ?: shared

    private fun ask(what: Ask.What, to: String? = remote?.id, guess: ((SharedState) -> SharedState)? = null, fill: (Ask) -> Ask = { it }) {
        val s = seals; val m = me; val name = devices.firstOrNull { it.id == to }?.name
        if (!met || s == null || m == null || to == null || name == null) return say("No connection to your other devices right now.")
        val n = maxOf(clock(), asked + 1); asked = n
        val ask = fill(Ask(n, what))
        if (guess != null) there?.let { t -> far = t.with(guess(t.state.copy(positionMs = t.positionMs))); publish() }
        outbox.trySend {
            val body = withContext(working) { s.seal(ask, m, to) }
            if (body.length > MAX_QUEUE) say("That's too much at once for ${name}.")
            else if (!link.say("send") { put("to", to); put("body", body) }) say("No connection to your other devices right now.")
        }
        if (what == Ask.What.TAKE) { moving = to; publish() }
        scope.launch {
            delay(GUESS_MS); if (asked == n && far != null) { far = null; publish() }
            delay(ANSWER_MS - GUESS_MS)
            val answered = if (what == Ask.What.TAKE) shared?.host == to || hosting else remote?.id != to || (shared?.state?.done?.get(m) ?: 0) >= n
            if (moving == to) { moving = null; publish() }
            if (asked == n && !answered) say("$name isn't answering.")
        }
    }

    /** Plays the shared queue on [device], from where it is now. */
    fun moveTo(device: String) {
        val s = there; val mine = own.now.value
        when {
            device == me -> if (remote != null && s != null) take(s.positionMs, s.state.busy)
            device == remote?.id -> Unit
            mine.queue.isEmpty() && remote == null -> Unit
            else -> {
                val at = if (remote != null) s?.positionMs ?: 0 else own.positionMs; val busy = if (remote != null) s?.state?.busy == true else mine.busy
                // The other device has to know the latest queue first.
                if (remote == null) { if (apart) claim() else if (!hosting) offering = true; outbox.trySend { tell() } }
                ask(Ask.What.TAKE, device) { it.copy(ms = at, on = busy) }
            }
        }
    }

    private var sliding: Job? = null
    /** Where the slider was put, until the other device has been told. News from there mustn't change it meanwhile. */
    private var wished: Float? = null
    /** How loud the other device plays. */
    fun setLevel(to: Float) {
        wished = to
        there?.let { t -> far = t.with(t.state.copy(positionMs = t.positionMs, volume = to)); publish() }
        // A slider moves faster than anyone needs to hear about it.
        if (sliding?.isActive != true) sliding = scope.launch { delay(TOGETHER_MS); wished?.let { v -> wished = null; ask(Ask.What.VOLUME, guess = { it.copy(volume = v) }) { it.copy(level = v) } } }
    }

    /** Stops the music at a time or after the song. Null turns that off. */
    fun setSleep(at: Long?) {
        if (remote == null) timer.set(at) else ask(Ask.What.SLEEP, guess = { it.copy(sleep = at) }) { it.copy(ms = at ?: 0, on = at != null) }
    }

    // ---- What the screens see

    private var note: String? = null
    private var noted: Job? = null
    private var moving: String? = null
    private fun say(text: String) { note = text; noted?.cancel(); noted = scope.launch { delay(NOTE_MS); note = null; show() }; show() }

    private val _now = MutableStateFlow(own.now.value)
    private var jumps = 0

    private fun publish() {
        _state.update { s -> s.copy(devices = devices, elsewhere = remote, apart = if (apart) devices.firstOrNull { it.id == shared?.host } else null, moving = moving) }
        rest()
        show()
    }

    private fun show() {
        val t = if (remote != null) there else settling?.from
        _problem.value = note ?: if (remote != null) t?.state?.problem else ownProblem.value
        _level.value = if (remote != null) wished ?: t?.state?.volume else null
        _sleep.value = if (remote != null) t?.state?.sleep else timer.at.value
        if (t == null) { _now.value = own.now.value; return }
        val s = t.state; val before = _now.value
        // A jump is only told apart from playing on by where it was a moment ago.
        val jumped = shown?.let { it !== t && abs(it.positionMs - t.positionMs) > NEAR_MS } == true
        if (jumped) jumps++
        shown = t
        val ids = if (before.queue == t.queue.ids) before.queue else t.queue.ids
        _now.value = NowPlaying(ids, s.index, s.playing, s.loading, t.queue.order != null, s.repeat, s.durationMs, (ids.size - 1 - s.index).coerceIn(0, NowPlaying.ENOUGH), s.busy, t.queue.added, order = t.queue.order, jumps = jumps)
    }
    private var shown: Shared? = null

    /** Controls whichever device plays. */
    val player: MusicPlayer = object : MusicPlayer {
        override val now: StateFlow<NowPlaying> = _now
        override val positionMs get() = (if (remote != null) there?.positionMs else settling?.positionMs) ?: own.positionMs
        /** Whatever is pressed now counts, even while songs from elsewhere are still being loaded. */
        private fun mine(): OwnPlayer { if (settling != null) settled(); return own }
        private fun known(ids: List<String>) = ids.map { song(it) ?: unknown(it) }
        private fun at(index: Int): (Ask) -> Ask = { it.copy(index = index, song = there?.queue?.ids?.getOrNull(index)) }

        override fun play(songs: List<String>, start: Int, shuffle: Boolean) = if (remote == null) { mine().play(songs, start, shuffle); played() } else ask(Ask.What.PLAY) { it.copy(songs = known(songs), index = start, on = shuffle) }
        override fun playNext(songs: List<String>) = if (remote == null) mine().playNext(songs) else ask(Ask.What.PLAY_NEXT) { it.copy(songs = known(songs)) }
        override fun addToQueue(songs: List<String>) = if (remote == null) mine().addToQueue(songs) else ask(Ask.What.ADD) { it.copy(songs = known(songs)) }
        override fun arrange(songs: List<String>) = if (remote == null) mine().arrange(songs) else ask(Ask.What.ARRANGE) { it.copy(songs = known(songs)) }
        override fun remove(index: Int) = if (remote == null) mine().remove(index) else ask(Ask.What.REMOVE, fill = at(index))
        override fun toggle() {
            val on = there?.state?.busy != true
            if (remote == null) mine().toggle() else ask(Ask.What.PLAYING, guess = { it.copy(playing = false, loading = on) }) { it.copy(on = on) }
        }
        override fun next() = if (remote == null) mine().next() else ask(Ask.What.NEXT)
        override fun previous() = if (remote == null) mine().previous() else ask(Ask.What.PREVIOUS)
        override fun skipTo(index: Int) = if (remote == null) mine().skipTo(index) else ask(Ask.What.SKIP, guess = { it.copy(index = index, positionMs = 0, durationMs = 0, playing = false, loading = true) }, fill = at(index))
        override fun seekTo(ms: Long) { if (remote == null) mine().seekTo(ms) else { val id = now.value.songId; ask(Ask.What.SEEK, guess = { it.copy(positionMs = ms) }) { it.copy(ms = ms, song = id) } } }
        override fun shuffle(on: Boolean) = if (remote == null) mine().shuffle(on) else ask(Ask.What.SHUFFLE) { it.copy(on = on) }
        override fun repeat(to: Int) = if (remote == null) mine().repeat(to) else ask(Ask.What.REPEAT, guess = { it.copy(repeat = to) }) { it.copy(to = to) }
    }

    /** For rendering screens without a server. */
    fun pretend(state: ConnectState, now: NowPlaying, level: Float? = null, problem: String? = null, sleep: Long? = null) { _state.value = state; _now.value = now; _level.value = level; _problem.value = problem; _sleep.value = sleep }

    // Last, as these run right away and need everything above.
    init {
        scope.launch { own.now.collect { if (started) ownChanged() else show() } }
        scope.launch { ownProblem.collect { show(); changed() } }
        scope.launch { timer.at.collect { show(); changed() } }
        volume?.let { v -> scope.launch { v.level.collect { changed() } } }
        // One that fails mustn't keep the rest from being sent.
        scope.launch { for (x in outbox) attempt { x() } }
    }

    companion object {
        const val PHONE = "phone"
        const val DESKTOP = "desktop"
        private const val NEAR_MS = 1_500L
        private const val TOGETHER_MS = 80L
        private const val GRACE_MS = 6_000L
        private const val SETTLE_MS = 5_000L
        private const val GUESS_MS = 2_500L
        private const val ANSWER_MS = 6_000L
        private const val NOTE_MS = 6_000L
        private const val GLANCE_MS = 10_000L
        private const val REACH_MS = 1_500L
        private const val LEAVE_MS = 3_000L
        /** Android keeps a paused player for ten minutes. */
        private const val STAY_MS = 9 * 60_000L
        private const val REST_MS = 10 * 60_000L
        private const val MAX_QUEUE = 1_500_000
    }
}
