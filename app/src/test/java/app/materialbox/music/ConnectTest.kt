package app.materialbox.music

import app.materialbox.common.Account
import app.materialbox.music.connect.Connect
import app.materialbox.music.connect.ConnectDevice
import app.materialbox.music.connect.ConnectState.Status
import app.materialbox.music.connect.Heard
import app.materialbox.music.connect.Link
import app.materialbox.music.connect.Wire
import app.materialbox.music.data.Song
import app.materialbox.music.player.NowPlaying
import app.materialbox.music.player.Repeat
import app.materialbox.music.player.SleepTimer
import app.materialbox.music.player.Volume
import app.materialbox.common.SyncKey
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Several devices in one place, with the time under control. */
@OptIn(ExperimentalCoroutinesApi::class)
class ConnectTest {
    /** Behaves like MusicLive.kt on the server. */
    private class Hub(private val now: () -> Long) {
        class Conn(val id: String) { var name = id; val inbox = Channel<Heard>(Channel.UNLIMITED) }
        val conns = LinkedHashMap<String, Conn>()
        var host: String? = null; var queue: String? = null; var state: String? = null
        var heardAt = 0L; var goneAt: Long? = 0L
        val sent = ArrayList<String>()

        fun tell(c: Conn, full: Boolean) { c.inbox.trySend(Heard.Shared(host, state, queue.takeIf { full }, (goneAt ?: now()) - heardAt)) }
        fun tellDevices() = conns.values.forEach { me -> me.inbox.trySend(Heard.Devices(conns.values.map { ConnectDevice(it.id, it.name, it.id != "PC", it === me) })) }
        fun join(id: String) = Conn(id).also { conns[id] = it; if (host == id) goneAt = null; tellDevices(); tell(it, true) }
        fun leave(c: Conn) { if (conns[c.id] !== c) return; conns.remove(c.id); if (host == c.id) goneAt = now(); tellDevices() }
        fun heard(from: Conn, t: String, o: JsonObject) {
            fun text(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            sent += "${from.id} $t"
            if (t == "send") { conns[text("to")]?.inbox?.trySend(Heard.Message(from.id, text("body")!!)) ?: from.inbox.trySend(Heard.Gone(text("to")!!)); return }
            val allowed = when (t) { "claim" -> true; "state" -> host == from.id; else -> host == from.id || host !in conns }
            if (!allowed || (text("queue") ?: queue) == null) return tell(from, true)
            val q = text("queue"); queue = q ?: queue; state = text("state"); host = from.id.takeIf { t != "put" }
            heardAt = now(); goneAt = if (host == null) heardAt else null
            conns.values.filter { it !== from }.forEach { tell(it, q != null) }
        }
    }

    private inner class Device(private val test: TestScope, private val hub: Hub, val id: String, private val key: SyncKey, val dir: File = Files.createTempDirectory("connect").toFile(), last: Pair<List<String>, Int>? = null) {
        private val time = { test.testScheduler.currentTime }
        val own = FakePlayer(time)
        val volume = object : Volume { override val level = MutableStateFlow(0.5f); override fun set(to: Float) { level.value = to } }
        val problem = MutableStateFlow<String?>(null)
        val met = ArrayList<String>()
        val account = MutableStateFlow<Account?>(Account("server", "token $id", "me", key))
        /** The network. */
        val up = MutableStateFlow(true)
        private var conn: Hub.Conn? = null
        private val wire = object : Wire {
            override suspend fun run(account: Account, kind: String, status: (Status) -> Unit, refused: () -> Unit, heard: suspend (Heard) -> Unit) {
                try {
                    while (true) {
                        up.first { it }
                        val c = hub.join(id); conn = c; status(Status.ONLINE)
                        try { for (h in c.inbox) heard(h) } finally { conn = null; hub.leave(c) }
                        status(Status.OFFLINE); heard(Heard.Lost)
                    }
                } finally { status(Status.OFF) }
            }
            override fun say(what: String, about: JsonObjectBuilder.() -> Unit): Boolean { hub.heard(conn ?: return false, what, buildJsonObject(about)); return true }
            override fun nudge() = Unit
        }
        val connect = Connect(File(dir, "connect.json"), test.backgroundScope, if (id == "PC") Connect.DESKTOP else Connect.PHONE, own, SleepTimer(own, test.backgroundScope) { 1_000_000 + time() }, volume, problem, { Song(it, "Song $it", "Ivy Lane", "a", "Glass Hours", null, null, "FLAC", 1) }, { met += it.map { s -> s.id } }, {},
            wire = { wire }, clock = { 1_000_000 + time() }, nanos = { time() * 1_000_000 }, working = StandardTestDispatcher(test.testScheduler))
        init { last?.let { (songs, at) -> own.load(NowPlaying(songs), at.toLong(), false) }; own.ready.value = true; connect.visible(true); connect.start(account); test.runCurrent() }

        fun lose() { up.value = false; conn?.let { it.inbox.close(); hub.leave(it) } }
        val now get() = connect.player.now.value
        val sees get() = Triple(now.queue, now.index, now.playing)
        val elsewhere get() = connect.state.value.elsewhere?.id
    }

    private fun connecting(block: suspend TestScope.(Hub, (String) -> Device) -> Unit) = runTest {
        val hub = Hub { testScheduler.currentTime }; val key = SyncKey.new()
        block(hub) { Device(this, hub, it, key) }
    }
    private fun TestScope.pass(ms: Long = 500) { advanceTimeBy(ms); runCurrent() }

    @Test fun whatPlaysOnOneShowsOnTheOthers() = connecting { _, device ->
        val pc = device("PC"); val phone = device("Phone")
        pass(); assertNull(phone.elsewhere)
        pc.connect.player.play(listOf("a", "b", "c"), 1); pass(20_000)
        assertEquals("PC", phone.elsewhere)
        assertEquals(Triple(listOf("a", "b", "c"), 1, true), phone.sees)
        assertEquals("It goes on without being told", 20_000.0, phone.connect.player.positionMs.toDouble(), 300.0)
        assertEquals("Song b", phone.connect.songs.value["b"]?.title)
        assertTrue("Nothing plays here", phone.own.now.value.queue.isEmpty())
        assertEquals(0.5f, phone.connect.level.value)
        // One that opens the app later sees it too.
        val tablet = device("Tablet"); pass()
        assertEquals("PC", tablet.elsewhere); assertEquals(20_500.0, tablet.connect.player.positionMs.toDouble(), 300.0)
        assertEquals(setOf("PC", "Phone", "Tablet"), phone.connect.state.value.devices.map { it.id }.toSet())
    }

    @Test fun theSleepTimerFollowsTheMusic() = connecting { _, device ->
        val pc = device("PC"); val phone = device("Phone")
        pc.connect.player.play(listOf("a", "b", "c")); pass()
        val at = 1_000_000 + testScheduler.currentTime + 60_000
        phone.connect.setSleep(at); assertEquals("It answers right away", at, phone.connect.sleep.value); pass()
        assertEquals(at, pc.connect.sleep.value); assertEquals(at, phone.connect.sleep.value)
        // Moved to the phone, it stops there.
        phone.connect.moveTo("Phone"); pass(3_000)
        assertNull(phone.elsewhere); assertEquals(at, phone.connect.sleep.value); assertEquals(at, pc.connect.sleep.value)
        pass(30_000); assertTrue(phone.own.now.value.playing)
        pass(30_000); assertFalse(phone.own.now.value.playing); assertNull(phone.connect.sleep.value); assertNull(pc.connect.sleep.value)
        // And it can be turned off from anywhere.
        phone.connect.player.toggle(); pass(); pc.connect.setSleep(SleepTimer.END_OF_SONG); pass(); assertEquals(SleepTimer.END_OF_SONG, phone.connect.sleep.value)
        pc.connect.setSleep(null); pass(); assertNull(phone.connect.sleep.value)
    }

    @Test fun everyDeviceChangesTheSameQueue() = connecting { hub, device ->
        val pc = device("PC"); val phone = device("Phone")
        pc.connect.player.play(listOf("a", "b", "c")); pass()
        val remote = phone.connect.player
        remote.addToQueue(listOf("d")); remote.playNext(listOf("n")); pass()
        assertEquals(listOf("a", "n", "b", "c", "d"), pc.own.now.value.queue); assertEquals(pc.own.now.value.queue, phone.now.queue)
        assertTrue("d" in pc.met)
        remote.arrange(listOf("d", "n", "c", "b")); pass(); assertEquals(listOf("a", "d", "n", "c", "b"), phone.now.queue); remote.arrange(listOf("n", "b", "c", "d")); pass()
        remote.next(); pass(); assertEquals(1, phone.now.index)
        remote.skipTo(3); assertEquals("It answers right away", 3, phone.now.index); pass(); assertEquals(3, pc.own.now.value.index); assertTrue(phone.now.playing)
        remote.remove(4); pass(); assertEquals(listOf("a", "n", "b", "c"), phone.now.queue)
        remote.seekTo(90_000); assertEquals(90_000L, remote.positionMs); pass(); assertEquals(90_500.0, pc.own.positionMs.toDouble(), 300.0); assertEquals(90_500.0, remote.positionMs.toDouble(), 300.0)
        remote.repeat(Repeat.ALL); remote.shuffle(true); pass()
        assertEquals(Repeat.ALL, pc.own.now.value.repeat); assertTrue(phone.now.shuffle); assertEquals(pc.own.now.value.order, phone.now.order)
        remote.toggle(); assertFalse(phone.now.playing); pass(); assertFalse(pc.own.now.value.playing); assertFalse(phone.now.playing); assertNull(phone.connect.problem.value)
        remote.toggle(); pass(); assertTrue(pc.own.now.value.playing)
        phone.connect.setLevel(0.2f); phone.connect.setLevel(0.3f); assertEquals(0.3f, phone.connect.level.value); pass(); assertEquals(0.3f, pc.volume.level.value)
        // News from the other device just after the slider moved doesn't take it back.
        pc.own.repeat(Repeat.ONE); pass(40); phone.connect.setLevel(0.6f); pass(60); assertEquals(Repeat.ONE, phone.now.repeat); assertEquals(0.6f, phone.connect.level.value); pass(); assertEquals(0.6f, pc.volume.level.value)
        // Songs that moved up meanwhile aren't mistaken for others.
        pc.own.remove(0); phone.connect.player.remove(0); pass(); assertEquals(listOf("n", "b", "c"), phone.now.queue)
        // A song that can't play says so everywhere.
        pc.problem.value = "Couldn't load this song."; pass(); assertEquals("Couldn't load this song.", phone.connect.problem.value)
        assertEquals("Only one of them talks about it", 0, hub.sent.count { it == "Phone claim" || it == "Phone state" || it == "Phone put" })
    }

    @Test fun theMusicMovesWithYou() = connecting { _, device ->
        val phone = device("Phone"); val pc = device("PC"); val tablet = device("Tablet")
        phone.connect.player.play(listOf("a", "b"), 1, false); phone.own.shuffle(true); pass(30_000)
        phone.connect.moveTo("PC"); assertEquals("PC", phone.connect.state.value.moving); pass()
        assertEquals("PC", phone.elsewhere); assertNull(phone.connect.state.value.moving); assertFalse("It's quiet here now", phone.own.now.value.playing)
        assertTrue(pc.own.now.value.playing); assertEquals(30_500.0, pc.own.positionMs.toDouble(), 400.0); assertEquals(phone.own.now.value.order, pc.own.now.value.order)
        // Taken back, by the device itself.
        phone.connect.moveTo("Phone"); pass()
        assertNull(phone.elsewhere); assertTrue(phone.own.now.value.playing); assertFalse(pc.own.now.value.playing); assertEquals("Phone", pc.elsewhere)
        // From one to another, by a third.
        tablet.connect.moveTo("PC"); pass()
        assertEquals("PC", tablet.elsewhere); assertEquals("PC", phone.elsewhere); assertTrue(pc.own.now.value.playing); assertFalse(phone.own.now.value.playing)
        // Paused, it stays paused.
        phone.connect.player.toggle(); pass(); phone.connect.moveTo("Phone"); pass()
        assertNull(phone.elsewhere); assertFalse(phone.own.now.value.playing); assertEquals("Phone", pc.elsewhere); assertNull(phone.connect.problem.value)
    }

    @Test fun nothingPlaysAndTheQueueIsStillShared() = connecting { hub, device ->
        val pc = device("PC"); val phone = device("Phone")
        pc.connect.player.play(listOf("a", "b", "c")); pass(5_000); pc.connect.player.toggle(); pass()
        assertEquals("PC", phone.elsewhere)
        // Closed. In a moment the phone can go on with it.
        pc.lose(); pass(7_000)
        assertNull(phone.elsewhere); assertEquals(Triple(listOf("a", "b", "c"), 0, false), phone.sees); assertEquals(5_000.0, phone.own.positionMs.toDouble(), 300.0)
        phone.connect.player.addToQueue(listOf("d")); pass()
        pc.up.value = true; pass(1_000)
        assertNull(phone.elsewhere); assertNull(pc.elsewhere); assertEquals(listOf("a", "b", "c", "d"), pc.now.queue)
        pc.connect.player.remove(1); pass(); assertEquals(listOf("a", "c", "d"), phone.now.queue)
        assertFalse(pc.own.now.value.playing || phone.own.now.value.playing)
        val quiet = hub.sent.size; pass(60_000); assertEquals("No talking back and forth", quiet, hub.sent.size)
        phone.connect.player.toggle(); pass(); assertEquals("Phone", pc.elsewhere); assertTrue(pc.now.playing)
    }

    @Test fun aLongPauseLetsAnyDeviceGoOn() = connecting { _, device ->
        val pc = device("PC"); val phone = device("Phone")
        pc.connect.player.play(listOf("a", "b")); pass(5_000); pc.connect.player.toggle(); pass(9 * 60_000L)
        assertEquals("PC", phone.elsewhere)
        pass(2 * 60_000L); assertNull(phone.elsewhere)
        phone.connect.player.toggle(); pass(); assertTrue(phone.own.now.value.playing); assertFalse(pc.own.now.value.playing); assertEquals("Phone", pc.elsewhere)
    }

    @Test fun losingTheConnectionDoesNotStopTheMusic() = connecting { _, device ->
        val phone = device("Phone"); val pc = device("PC")
        phone.connect.player.play(listOf("a", "b", "c")); pass()
        phone.lose(); pass(2_000); assertEquals("Not at once: it's often back in a second", "Phone", pc.elsewhere)
        phone.up.value = true; pass(1_000); assertEquals("Phone", pc.elsewhere); assertTrue(phone.own.now.value.playing); assertTrue(pc.now.playing)
        // Longer, and it went on to another song meanwhile.
        phone.lose(); pass(60_000); phone.own.next(); pass(); assertTrue(phone.own.now.value.playing); assertNull(pc.elsewhere)
        phone.up.value = true; pass(1_000); assertEquals("Phone", pc.elsewhere); assertEquals(1, pc.now.index); assertNull(phone.elsewhere)
        // The one that only watched loses it.
        pc.lose(); pass(7_000); assertNull(pc.elsewhere); assertEquals(listOf("a", "b", "c"), pc.now.queue); assertFalse(pc.own.now.value.playing)
        pc.connect.player.toggle(); pass(); assertTrue(pc.own.now.value.playing)
        // Both play now, so neither is interrupted until one of them stops.
        pc.up.value = true; pass(1_000)
        assertTrue(pc.own.now.value.playing && phone.own.now.value.playing); assertNull(pc.elsewhere); assertEquals("Phone", pc.connect.state.value.apart?.id)
        pc.connect.player.toggle(); pass(); assertEquals("Phone", pc.elsewhere); assertTrue(phone.own.now.value.playing)
    }

    @Test fun theNewestQueueWins() = connecting { _, device ->
        val phone = device("Phone"); val pc = device("PC")
        phone.connect.player.play(listOf("a", "b")); pass(); phone.connect.player.toggle(); pass()
        phone.lose(); pc.lose(); pass(10_000)
        phone.own.play(listOf("x", "y")); pass(1_000); phone.own.toggle(); pass()
        pc.up.value = true; pass(1_000); assertEquals(listOf("a", "b"), pc.now.queue)
        phone.up.value = true; pass(1_000); assertEquals(listOf("x", "y"), phone.now.queue); assertEquals(listOf("x", "y"), pc.now.queue); assertEquals("Phone", pc.elsewhere)
        // An empty new device doesn't empty it.
        val tablet = device("Tablet"); pass(); assertEquals(listOf("x", "y"), tablet.now.queue); assertEquals(listOf("x", "y"), pc.now.queue)
    }

    @Test fun headphonesGoOnWithTheSharedQueue() = connecting { _, device ->
        val pc = device("PC"); val phone = device("Phone")
        phone.own.load(NowPlaying(listOf("old")), 0, false); pass()
        pc.connect.player.play(listOf("a", "b"), 1); pass(10_000)
        assertEquals(listOf("a", "b"), phone.now.queue)
        // The button doesn't go through the app's screens.
        phone.own.toggle(); pass()
        assertNull(phone.elsewhere); assertEquals(Triple(listOf("a", "b"), 1, true), phone.sees); assertEquals(10_500.0, phone.own.positionMs.toDouble(), 400.0); assertFalse(pc.own.now.value.playing)
    }

    @Test fun whatIsPickedInTheCarPlays() = connecting { _, device ->
        val pc = device("PC"); val phone = device("Phone")
        pc.connect.player.play(listOf("a", "b"), 1); pass(); assertNotNull(phone.elsewhere)
        // The car puts songs in this player itself. They play, instead of what the other device had.
        phone.connect.playHere(); phone.own.load(NowPlaying(listOf("c", "d"), 1), 0, true); pass()
        assertNull(phone.elsewhere); assertEquals(Triple(listOf("c", "d"), 1, true), phone.sees); assertFalse(pc.own.now.value.playing); assertEquals(listOf("c", "d"), pc.now.queue)
    }

    @Test fun signedOutOrWithAnotherKey() = connecting { hub, device ->
        val pc = device("PC"); val phone = device("Phone")
        pc.connect.player.play(listOf("a", "b")); pass()
        phone.connect.moveTo("nobody"); assertNotNull(phone.connect.problem.value); pass(7_000); assertNull(phone.connect.problem.value)
        // Signing out empties this player, but not everyone's queue.
        pc.connect.stop(); pc.own.load(NowPlaying(), 0, false); pc.account.value = null; pass(7_000)
        assertEquals(listOf("a", "b"), phone.now.queue); assertEquals(Status.OFF, pc.connect.state.value.status); assertTrue(pc.connect.state.value.devices.isEmpty())
        pc.connect.player.play(listOf("z")); pass(); assertEquals(listOf("a", "b"), phone.now.queue)
        val stranger = Device(this, hub, "Stranger", SyncKey.new()); pass(); assertTrue(stranger.now.queue.isEmpty())
    }

    /** The connection itself: servers that don't know Connect, or don't know this device any more. */
    @Test fun serversThatDoNotLetItIn() = runBlocking {
        var answer = 404
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply { createContext("/") { it.sendResponseHeaders(answer, -1); it.close() }; start() }
        for ((code, status, asked) in listOf(Triple(404, Status.OLD_SERVER, 0), Triple(401, Status.OFFLINE, 1), Triple(503, Status.OFFLINE, 0))) {
            answer = code
            val seen = Channel<Status>(Channel.UNLIMITED); var refused = 0
            val link = Link(OkHttpClient(), { true }, { false })
            val job = launch(Dispatchers.Default) { link.run(Account("http://127.0.0.1:${server.address.port}", "tok", "me", SyncKey.new()), "phone", { seen.trySend(it) }, { refused++ }) {} }
            withTimeout(5_000) { assertEquals(Status.CONNECTING, seen.receive()); assertEquals("$code", status, seen.receive()) }
            assertFalse(link.say("state")); delay(50); job.cancelAndJoin(); assertEquals(asked, refused); assertEquals(Status.OFF, seen.receive())
        }
        server.stop(0)
    }

    @Test fun aPhoneInAPocketLeaves() = connecting { hub, device ->
        val phone = device("Phone"); val pc = device("PC")
        phone.connect.visible(false); pass(5_000); assertFalse("Phone" in hub.conns)
        phone.connect.visible(true); pass(); assertTrue("Phone" in hub.conns)
        phone.connect.player.play(listOf("a")); phone.connect.visible(false); pass(60_000); assertEquals("Phone", pc.elsewhere)
        phone.connect.player.toggle(); pass(60_000); assertEquals("Phone", pc.elsewhere)
        pc.connect.player.toggle(); pass(); assertTrue("Still there to be asked", phone.own.now.value.playing); phone.own.toggle()
        pass(11 * 60_000L); assertFalse("Phone" in hub.conns); assertNull(pc.elsewhere); assertEquals(listOf("a"), pc.now.queue)
    }

    @Test fun aWidgetTapReachesTheOneThatPlays() = connecting { hub, device ->
        val phone = device("Phone"); val pc = device("PC")
        phone.connect.visible(false); pass(5_000); assertFalse("Phone" in hub.conns)
        pc.connect.player.play(listOf("a", "b")); pass()
        val tap = launch { phone.connect.reach(); phone.connect.player.toggle() }
        pass(1_000); assertTrue(tap.isCompleted)
        assertFalse("The PC was asked to pause", pc.own.now.value.playing); assertFalse(phone.own.now.value.playing)
        pass(15_000); assertFalse("And off again", "Phone" in hub.conns)
        // Without a network it doesn't take long to give up.
        phone.up.value = false
        val alone = launch { phone.connect.reach() }
        pass(1_600); assertTrue(alone.isCompleted)
    }
}
