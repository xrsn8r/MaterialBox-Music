package app.materialbox.music

import app.materialbox.music.data.Listen
import app.materialbox.music.data.ListenBrainz
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.Play
import app.materialbox.music.data.Song
import app.materialbox.music.player.NowPlaying
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenBrainzTest {
    private val got = CopyOnWriteArrayList<JsonObject>()
    private var code = 200
    private val box = FakeTorBox { path, _, ex ->
        val known = ex.requestHeaders.getFirst("Authorization") == "Token good"
        when (path) {
            "/1/validate-token" -> if (known) 200 to """{"code":200,"message":"Token valid.","valid":true,"user_name":"alex"}""" else 200 to """{"code":200,"message":"Token invalid.","valid":false}"""
            "/1/submit-listens" -> {
                val body = Json.parseToJsonElement(ex.requestBody.readBytes().decodeToString()).jsonObject
                val bad = body.titles().any { it == "Bad" }
                if (!known) 401 to "{}" else if (code != 200) code to "{}" else if (bad) 400 to "{}" else { got += body; 200 to """{"status":"ok"}""" }
            }
            else -> 404 to "{}"
        }
    }
    private fun JsonObject.listens() = getValue("payload").jsonArray.map { it.jsonObject }
    private fun JsonObject.about() = getValue("track_metadata").jsonObject
    private fun JsonObject.titles() = listens().map { it.about().getValue("track_name").jsonPrimitive.content }
    private fun JsonObject.type() = getValue("listen_type").jsonPrimitive.content
    private fun sent() = got.filter { it.type() != "playing_now" }.flatMap { it.titles() }

    // One thread, like the app's own.
    private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher(); private val scope = CoroutineScope(thread)
    private val file = File(Files.createTempDirectory("brainz").toFile(), "listens.json")
    private var token: String? = "good"
    private fun brainz(vararg again: Long) = ListenBrainz(OkHttpClient(), box.url, file, scope, "1.2.3", again.toList()) { token }
    private fun play(title: String, at: Long = 1_800_000_000_000L, artist: String? = "Ivy Lane", album: String = "a:x") = Play(at, Song(title, title, artist, album, "Night Bus", null, null, "", 0, 200_000))
    private fun until(what: String, done: () -> Boolean) { val end = System.currentTimeMillis() + 8_000; while (!done()) { assertTrue(what, System.currentTimeMillis() < end); Thread.sleep(10) } }
    private fun <T> onMain(what: suspend () -> T) = runBlocking { withContext(thread) { what() } }
    @After fun stop() { scope.cancel(); thread.close(); box.close() }

    @Test fun knowsWhoseTokenItIs() = runBlocking {
        val b = brainz(); assertEquals("alex", b.check("good"))
        for (wrong in listOf("other", "", "two words", "line\nbreak", "ünusual")) assertTrue(wrong, runCatching { b.check(wrong) }.exceptionOrNull()?.message.orEmpty().contains("token"))
    }

    @Test fun tellsWhatWasHeard() {
        val b = brainz(); onMain { b.heard(play("Rain")) }; until("sent") { sent() == listOf("Rain") }
        val l = got.single().also { assertEquals("single", it.type()) }.listens().single()
        assertEquals("When it began", 1_800_000_000L - 100, l.getValue("listened_at").jsonPrimitive.content.toLong())
        val about = l.about(); assertEquals("Ivy Lane", about.getValue("artist_name").jsonPrimitive.content); assertEquals("Night Bus", about.getValue("release_name").jsonPrimitive.content)
        val more = about.getValue("additional_info").jsonObject; assertEquals("200000", more.getValue("duration_ms").jsonPrimitive.content); assertEquals("1.2.3", more.getValue("submission_client_version").jsonPrimitive.content)
        until("nothing is left") { !file.exists() && b.state.value.waiting == 0 }
        assertNull("Nobody to thank for it", Listen.of(play("Unknown", artist = null))); assertNull("Singles have no album", Listen.of(play("Loose", album = MusicParser.LOOSE))!!.album)
    }

    @Test fun waitsForAConnection() {
        code = 503; val a = brainz(); onMain { a.heard(play("One", 1_000_000)); a.heard(play("Two", 2_000_000)) }
        until("kept") { file.exists() && "Two" in file.readText() }; Thread.sleep(100); assertEquals(2, a.state.value.waiting); assertNull("It's not your problem", a.state.value.problem); assertEquals(emptyList<String>(), sent())
        // The app was closed, and it goes on the next time.
        code = 200; val b = brainz(); onMain { b.load() }; until("together") { sent() == listOf("One", "Two") }; assertEquals("import", got.single().type())
        // By itself, too.
        got.clear(); code = 503; val c = brainz(200, 200); onMain { c.heard(play("Three")) }; Thread.sleep(100); code = 200; until("a moment later") { sent() == listOf("Three") }
    }

    @Test fun oneItDoesNotLikeIsLeftOut() {
        val b = brainz(); onMain { b.add(listOf("A", "Bad", "B", "C").mapIndexed { i, t -> play(t, 1_000_000L * (i + 1)) }) }
        until("the others") { b.state.value.waiting == 0 }; assertEquals(listOf("A", "B", "C"), sent())
    }

    @Test fun earlierListeningIsSentInParts() {
        val b = brainz(); val all = (1..450).map { play("s$it", it * 1_000_000L) }
        assertEquals(451, onMain { b.add(all + play("more") + play("nobody", artist = null)) }); until("all of them") { sent().size == 451 }
        assertEquals(listOf(200, 200, 51), got.map { it.listens().size })
        // ListenBrainz tells them apart by their time, so that has to be the same again.
        assertEquals(Listen.of(all[0]), Listen.of(all[0].copy()))
    }

    @Test fun aTokenThatNoLongerWorks() {
        token = "old"; val b = brainz(50); onMain { b.heard(play("Rain")) }
        until("says so") { b.state.value.problem != null }; assertEquals("Nothing is lost", 1, b.state.value.waiting); assertFalse("old" in b.state.value.problem!!)
        token = "good"; onMain { b.heard(play("Snow")) }; until("fine again") { sent().size == 2 && b.state.value.problem == null }
        token = null; onMain { b.heard(play("Quiet")); b.forget() }; until("gone") { !file.exists() }; Thread.sleep(100); assertEquals(2, sent().size)
    }

    @Test fun showsWhatIsOn() {
        val b = brainz(); val now = MutableStateFlow(NowPlaying()); val songs = listOf("skipped", "Rain").associateWith { play(it).song }
        scope.launch { b.follow(now, songs::get) }
        now.value = NowPlaying(listOf("skipped", "Rain"), 0, playing = true); Thread.sleep(300); now.value = NowPlaying(listOf("skipped", "Rain"), 1, playing = true)
        until("on") { got.isNotEmpty() }
        got.single().let { assertEquals("playing_now", it.type()); assertEquals(listOf("Rain"), it.titles()); assertFalse("listened_at" in it.listens().single()) }
    }
}
