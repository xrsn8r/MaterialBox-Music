package app.materialbox.music

import app.materialbox.music.data.Addon
import app.materialbox.music.data.Addons
import app.materialbox.music.data.Entry
import app.materialbox.music.data.History
import app.materialbox.music.data.Liked
import app.materialbox.music.data.Playlist
import app.materialbox.music.data.Playlists
import app.materialbox.music.data.Song
import app.materialbox.music.data.Spotify
import app.materialbox.common.Handover
import app.materialbox.music.sync.MusicSync
import app.materialbox.common.SyncException
import app.materialbox.common.SyncKey
import app.materialbox.music.sync.SyncedAddons
import app.materialbox.music.sync.SyncedHistory
import app.materialbox.music.sync.SyncedLikes
import app.materialbox.music.sync.SyncedPlaylists
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class SyncTest {
    /** With MB_SYNC_SERVER set to the start script of a built MaterialBox server, each test runs against a fresh one instead. */
    private val serverData = Files.createTempDirectory("server").toString()
    private val real: Process? = System.getenv("MB_SYNC_SERVER")?.let { script ->
        ProcessBuilder(script).redirectErrorStream(true).redirectOutput(File.createTempFile("server", ".log"))
            .apply { environment() += mapOf("MB_PORT" to "$PORT", "MB_DATA" to serverData) }.start()
    }
    /** Signs in once, as if someone ran the command on the server. */
    private fun ownersCode() = if (real == null) FakeSync.CODE else ProcessBuilder(System.getenv("MB_SYNC_SERVER"), "code").redirectError(File.createTempFile("code", ".log")).apply { environment() += mapOf("MB_DATA" to serverData) }.start().inputStream.bufferedReader().readText().trim()
    private val fake = FakeSync()
    private val url = if (real != null) "http://127.0.0.1:$PORT" else fake.url
    private val http = OkHttpClient()
    @Before fun ready() { if (real != null) for (i in 1..200) { if (runCatching { http.newCall(okhttp3.Request.Builder().url("$url/api/health").build()).execute().use { it.isSuccessful } }.getOrDefault(false)) break; Thread.sleep(100) } }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun close() { scope.cancel(); fake.close(); real?.destroy(); real?.waitFor() }

    private fun song(id: String, title: String) = Song(id, title, "Ivy Lane", "a", "Glass Hours", null, null, "FLAC", 1)
    private fun entry(track: String, song: Song? = null) = Entry(track, "s", track, listOf("Saltwind"), 1_000, song, looked = true)
    private val addon = Addon("0123456789ab", "Records", "https://records.example/PRIVATE-KEY/manifest.json")

    private inner class Phone(val dir: File = Files.createTempDirectory("sync").toFile()) {
        val liked = Liked(File(dir, "liked.json"), scope)
        val playlists = Playlists(File(dir, "playlists.json"), scope, Spotify(http, "http://127.0.0.1:1"), { emptyMap() }) { emptyList() }
        val addons = Addons(http, File(dir, "addons"), scope)
        val history = History(File(dir, "history"), scope, { true })
        val sync = MusicSync(http, File(dir, "sync.json"), scope, "Phone · MB Music", listOf(SyncedLikes(liked), SyncedPlaylists(playlists), SyncedAddons(addons), SyncedHistory(history)))
        suspend fun start() = apply { liked.load(); playlists.load(); addons.load(); history.load(); sync.start(emptyFlow<Unit>(), liked.unreadable || playlists.unreadable || addons.unreadable || history.unreadable) }
        fun likes() = liked.songs.value.map { it.title }
    }

    /** Signs in with a code, which a second sign-in approves. */
    private suspend fun Phone.signIn(by: Phone? = null) {
        val code = sync.startCode(url)
        val done = scope.async { sync.awaitCode(code) }
        if (by != null) assertTrue(by.sync.approve(code.code, by.sync.waiting(code.code))) else approveFromTheWeb(code.code)
        done.await()
        assertTrue(sync.state.value.signedIn)
    }

    /** The web page can approve a device too, but knows nothing about keys. */
    private fun approveFromTheWeb(code: String) {
        val token = Regex("\"token\":\"([^\"]+)").find(post("/api/recovery", """{"code":"${ownersCode()}"}"""))!!.groupValues[1]
        post("/api/pair/approve", """{"code":"$code"}""", token)
    }

    /** The phone shows a code, the PC types it, and gets the key without anyone typing that. */
    /** What "Continue as" does: MaterialBox gives a code that needs nobody's approval, and says whose profile it has open. */
    private fun codeFromMaterialBox(): String {
        val token = Regex("\"token\":\"([^\"]+)").find(post("/api/recovery", """{"code":"${ownersCode()}"}"""))!!.groupValues[1]
        return Regex("\"code\":\"([^\"]+)").find(post("/api/pair/offer", """{"direct":true}""", token))!!.groupValues[1]
    }
    private fun post(path: String, body: String, token: String = "") =
        http.newCall(okhttp3.Request.Builder().url(url + path).header("Authorization", "Bearer $token").method("POST", body.toRequestBody("application/json".toMediaType())).build()).execute().use { it.body.string() }

    @Test fun continuesWithTheAccountOfMaterialBox() = runBlocking {
        val phone = Phone().start(); phone.liked.toggle(song("1", "Harbour"))
        withTimeout(20_000) { phone.sync.joinWithCode(url, codeFromMaterialBox(), "me", "") }
        val state = phone.sync.state.value
        assertTrue(state.signedIn); assertNotNull(state.profile); assertFalse(state.locked)
        phone.sync.sync(); assertNotNull(phone.sync.state.value.key)
    }

    @Test fun aLockedProfileStillNeedsItsPin() = runBlocking {
        assumeTrue(real == null)
        fake.profiles = """[{"id":"kid","name":"Kid","color":1},{"id":"me","name":"Me","color":2,"locked":true,"avatar":"fox"}]"""
        val phone = Phone().start()
        assertTrue("PIN" in withTimeout(20_000) { runCatching { phone.sync.joinWithCode(url, codeFromMaterialBox(), "me", "9999") } }.exceptionOrNull()!!.message!!)
        assertFalse("A wrong PIN leaves nobody signed in", phone.sync.state.value.signedIn)
        withTimeout(20_000) { phone.sync.joinWithCode(url, codeFromMaterialBox(), "me", "1234") }
        assertEquals("me" to "fox", phone.sync.state.value.profile.let { it?.id to it?.avatar })
        fake.profiles = """[{"id":"me","name":"New name","color":2,"locked":true}]"""
        phone.sync.refreshProfile(); assertEquals("New name", phone.sync.state.value.profile?.name)
    }

    @Test fun aCodeFromThePhoneBringsTheKeyAlong() = runBlocking {
        val phone = Phone().start(); phone.signIn(); phone.sync.sync()
        val pc = Phone().start(); val code = phone.sync.offerCode()
        assertTrue("wrong" in runCatching { pc.sync.claimCode(url, "AAAA-AAAA") }.exceptionOrNull()!!.message!!)
        val claimed = pc.sync.claimCode(url, code.code); val done = scope.async { pc.sync.awaitCode(claimed) }
        assertTrue(phone.sync.approve(code.code, phone.sync.awaitTyped(code)!!)); done.await()
        assertEquals(phone.sync.state.value.key, pc.sync.state.value.key)
    }

    @Test fun asksTheServerForMovingCovers() = runBlocking {
        assumeTrue(real == null)
        val phone = Phone().start()
        suspend fun trouble() = runCatching { phone.sync.movingCover("Ivy Lane", "Harbour & Co") }.exceptionOrNull()?.message.orEmpty()
        assertTrue("Sign in" in trouble()); phone.signIn()
        assertTrue("An older server", "update" in trouble())
        fake.cover = 503 to """{"error":"x"}"""; assertTrue("turned on" in trouble())
        fake.cover = 502 to """{"error":"The cover finder isn't answering right now"}"""; assertEquals("The cover finder isn't answering right now", trouble())
        fake.cover = 404 to """{"error":"No moving cover"}"""; assertNull(phone.sync.movingCover("Ivy Lane", "Harbour & Co"))
        fake.cover = 200 to """{"url":"https://mvod.itunes.apple.com/a.m3u8","artist":"Ivy Lane","album":"Harbour & Co"}"""
        assertEquals("https://mvod.itunes.apple.com/a.m3u8", phone.sync.movingCover("Ivy Lane", "Harbour & Co")!!.url); assertTrue("Harbour & Co" in fake.seenText)
    }

    @Test fun keysLockAndAreTypedLoosely() {
        val key = SyncKey.new(); val sealed = key.seal("Harbour", "liked")
        assertEquals("Harbour", key.open(sealed, "liked"))
        assertNull("Moved to another place", key.open(sealed, "addon"))
        assertNull("Another key", SyncKey.new().open(sealed, "liked"))
        assertEquals(key, SyncKey.parse(" " + key.toString().lowercase().replace("-", " ")))
        assertNull(SyncKey.parse("ABCD")); assertNull(SyncKey.parse("0".repeat(24)))
        val waiting = Handover(); val box = Handover.seal(key, waiting.publicKey)!!
        assertEquals(key, waiting.open(box)); assertNull(Handover().open(box)); assertNull(Handover.seal(key, "nonsense"))
    }

    /** From the first sign-in to changes going both ways; the server never sees anything readable. */
    @Test fun twoDevicesStayTheSame() = runBlocking {
        val a = Phone().start()
        a.liked.toggle(song("t:1", "Harbour")); a.liked.toggle(song("t:2", "Rain"))
        a.addons.merge(listOf(addon), emptySet())
        a.playlists.merge { listOf(Playlist("p", "Late trains", entries = (1..45).map { entry("t$it", song("t:$it", "Song $it")) }, pinned = true, made = 5)) }
        a.signIn(); a.sync.sync()
        assertNull(a.sync.state.value.error); assertNotNull(a.sync.state.value.key)

        val b = Phone().start(); b.liked.toggle(song("t:3", "Lanterns"))
        b.signIn(by = a); b.sync.sync()
        assertEquals("The key came along", a.sync.state.value.key, b.sync.state.value.key)
        assertEquals(setOf("Lanterns", "Rain", "Harbour"), b.likes().toSet()); assertEquals("In the order they were starred", listOf("Rain", "Harbour"), b.likes() - "Lanterns")
        assertEquals(a.playlists.all.value, b.playlists.all.value); assertEquals(listOf(addon), b.addons.installed.value)

        a.sync.sync(); assertEquals(b.likes(), a.likes())
        // Each changes something else in the same playlist, and both changes stay.
        a.playlists.choose("p", "t1", song("t:99", "Chosen")); b.playlists.remove("p", "t2"); b.liked.toggle(song("t:1", "Harbour")); b.addons.turn(addon.key, false)
        b.sync.sync(); a.sync.sync(); b.sync.sync()
        assertEquals(a.playlists.all.value, b.playlists.all.value)
        assertEquals(44, a.playlists.all.value.single().entries.size); assertEquals("Chosen", b.playlists.all.value.single().entries.first().song?.title)
        assertEquals(listOf("Lanterns", "Rain"), a.likes()); assertFalse(a.addons.installed.value.single().on)

        b.playlists.delete("p"); b.addons.remove(addon.key); b.sync.sync(); a.sync.sync()
        assertTrue(a.playlists.all.value.isEmpty()); assertTrue(a.addons.installed.value.isEmpty())
        for (word in listOf("Harbour", "Late trains", "PRIVATE-KEY", "records.example", "t:1", a.sync.state.value.key!!, a.sync.state.value.key!!.replace("-", ""))) assertFalse(word, word in fake.seenText)
    }

    @Test fun listeningAndYourOwnPlaylistsGoAlong() = runBlocking {
        val a = Phone().start(); repeat(60) { a.history.played(song("t:$it", "Song $it")) }
        val list = a.playlists.make("Mine", (1..4).map { song("t:$it", "Song $it") }); a.playlists.move(list, a.playlists.all.value[0].entries[3].track, 0)
        a.signIn(); a.sync.sync(); assertNull(a.sync.state.value.error)
        val b = Phone().start(); repeat(3) { b.history.played(song("t:9", "Song 9")) }; b.signIn(by = a); b.sync.sync(); a.sync.sync()
        fun Phone.plays() = history.pages.value.sumOf { it.plays.size }
        assertEquals(63, a.plays()); assertEquals(63, b.plays()); assertEquals(a.playlists.all.value, b.playlists.all.value); assertTrue(b.playlists.all.value[0].arranged)
        assertEquals(a.history.pages.value.sortedBy { it.id }, b.history.pages.value.sortedBy { it.id })
        if (real == null) { fake.seenText.setLength(0); a.sync.sync(); assertFalse("Nothing to send", "\"kind\"" in fake.seenText) }
        b.history.clear(); a.history.played(song("t:1", "Song 1")); b.sync.sync(); a.sync.sync(); b.sync.sync()
        assertEquals(a.plays(), b.plays()); assertTrue(a.plays() <= 11)
    }

    /** Nothing changed, so nothing is sent; and a restart doesn't make everything look new or gone. */
    @Test fun aRestartChangesNothing() = runBlocking {
        val a = Phone().start(); a.liked.toggle(song("t:1", "Harbour")); a.signIn(); a.sync.sync()
        // Its files are written on the side.
        val end = System.currentTimeMillis() + 5_000; while (!File(a.dir, "liked.json").exists() && System.currentTimeMillis() < end) Thread.sleep(10)
        fake.seenText.setLength(0)
        val again = Phone(a.dir).start(); again.sync.sync()
        assertEquals(listOf("Harbour"), again.likes()); assertNull(again.sync.state.value.error)
        if (real == null) assertFalse("Nothing to send", "\"kind\"" in fake.seenText)
        // A damaged file isn't mistaken for "everything was removed".
        File(a.dir, "liked.json").writeText("[{oops")
        val hurt = Phone(a.dir).start(); assertTrue(hurt.likes().isEmpty()); hurt.sync.sync()
        assertEquals("Fetched again", listOf("Harbour"), hurt.likes())
    }

    @Test fun withoutTheKeyItAsksForItOrStartsOver() = runBlocking {
        val a = Phone().start(); a.liked.toggle(song("t:1", "Harbour")); a.signIn(); a.sync.sync()
        val b = Phone().start(); b.liked.toggle(song("t:2", "Rain")); b.signIn(); b.sync.sync()
        assertTrue(b.sync.state.value.locked); assertNull(b.sync.state.value.key); assertEquals(listOf("Rain"), b.likes())
        for (wrong in listOf("ABCD", SyncKey.new().toString())) assertTrue(runCatching { b.sync.unlock(wrong) }.exceptionOrNull() is SyncException)
        assertTrue(b.sync.state.value.locked)
        b.sync.unlock(a.sync.state.value.key!!)
        assertFalse(b.sync.state.value.locked); assertEquals(setOf("Rain", "Harbour"), b.likes().toSet())

        // Another one starts over with what it has. The others notice, and don't mix keys.
        val c = Phone().start(); c.liked.toggle(song("t:3", "Lanterns")); c.signIn(); c.sync.sync(); c.sync.startOver()
        assertFalse(c.sync.state.value.locked); assertEquals(listOf("Lanterns"), c.likes())
        a.sync.sync(); assertTrue(a.sync.state.value.locked); assertEquals("Nothing is lost here", setOf("Harbour"), a.likes().toSet())
        a.sync.unlock(c.sync.state.value.key!!); c.sync.sync()
        assertEquals(setOf("Harbour", "Lanterns"), a.likes().toSet()); assertEquals(a.likes().toSet(), c.likes().toSet())
    }

    /** Signing out in the middle of a sync, then in again: it still syncs by itself. */
    /** The page with the key closes as soon as the key is right, which must not stop the sync it started. */
    @Test fun closingThePageDoesNotStopASync() = runBlocking {
        assumeTrue(real == null)
        val a = Phone().start(); a.liked.toggle(song("t:1", "Harbour")); a.signIn(); a.sync.sync()
        val b = Phone().start(); b.signIn(); b.sync.sync(); assertTrue(b.sync.state.value.locked)
        fake.slowMs = 700; val before = fake.syncs
        val page = launch(Dispatchers.IO) { b.sync.unlock(a.sync.state.value.key!!) }
        while (b.sync.state.value.locked || fake.syncs < before + 2) delay(5)
        page.cancelAndJoin()
        withTimeout(10_000) { while (b.sync.state.value.syncing || b.likes().isEmpty()) delay(20) }
        assertNull(b.sync.state.value.error); assertEquals(listOf("Harbour"), b.likes()); assertTrue(b.sync.state.value.last > 0)

        // One that is really stopped isn't a problem with the server.
        val asked = fake.syncs; val own = launch(Dispatchers.IO) { b.sync.sync() }
        withTimeout(10_000) { while (fake.syncs == asked) delay(5) }
        own.cancelAndJoin(); assertNull(b.sync.state.value.error); assertFalse(b.sync.state.value.syncing)
    }

    @Test fun signingOutDuringASync() = runBlocking {
        assumeTrue(real == null)
        fun soon(what: String, done: () -> Boolean) { val end = System.currentTimeMillis() + 10_000; while (!done()) { assertTrue(what, System.currentTimeMillis() < end); Thread.sleep(10) } }
        val a = Phone().start(); a.liked.toggle(song("t:1", "Harbour"))
        fake.slowMs = 1_500; a.signIn(); soon("Syncs by itself") { fake.syncs > 0 }
        a.sync.signOut(); assertFalse(a.sync.state.value.signedIn); assertFalse(a.sync.state.value.syncing)
        fake.slowMs = 0; val before = fake.syncs
        a.signIn(); soon("Still syncs by itself") { fake.syncs > before && (a.sync.state.value.last > 0 || a.sync.state.value.locked) }
    }

    @Test fun saysWhatsWrong() = runBlocking {
        assumeTrue(real == null)
        val a = Phone().start(); a.liked.toggle(song("t:1", "Harbour"))
        suspend fun problem(block: suspend () -> Unit) = runCatching { block() }.exceptionOrNull()?.message.orEmpty()
        assertTrue("https" in problem { a.sync.startCode("http://sync.example.com") })
        assertEquals("That passkey didn't work", problem { a.sync.signInWithPasskey(url) { "{}" } })
        a.sync.signInWithPasskey(url) { options -> assertTrue("challenge" in options); """{"ok":1}""" }
        fake.tooOld = true; assertTrue("too old" in problem { a.sync.sync() }); assertTrue("too old" in a.sync.state.value.error!!); fake.tooOld = false
        a.sync.sync(); assertNull(a.sync.state.value.error)
        // A server that was reset gets everything again.
        fake.reset(); a.sync.sync(); assertEquals(listOf("Harbour"), a.likes())
        val b = Phone().start(); b.signIn(by = a); b.sync.sync(); assertEquals(listOf("Harbour"), b.likes())
        fake.signOutEveryone(); assertTrue("signed out" in problem { a.sync.sync() })
        assertFalse(a.sync.state.value.signedIn); assertEquals("The music stays", listOf("Harbour"), a.likes())
        // More than one profile: it asks which, and a locked one needs its PIN.
        fake.profiles = """[{"id":"me","name":"Me"},{"id":"kid","name":"Kid","locked":true}]"""
        a.sync.signInWithPasskey(url) { """{"ok":1}""" }
        assertNull(a.sync.state.value.profile); val kid = a.sync.profiles().last()
        assertEquals("Wrong PIN", problem { a.sync.choose(kid, "0000") }); assertNull(a.sync.state.value.profile)
        a.sync.choose(kid, "1234"); assertEquals("Kid", a.sync.state.value.profile?.name)
    }

    private companion object { const val PORT = 18_765 }
}
