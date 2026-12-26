package app.materialbox.music

import app.materialbox.music.connect.ConnectState.Status
import app.materialbox.music.player.findMpv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Two whole apps and a real sync server. Only runs with MB_SYNC_SERVER set to the start script of a built MaterialBox server. */
class ConnectRealTest {
    private val script = System.getenv("MB_SYNC_SERVER")
    private val data = Files.createTempDirectory("server").toString()
    private var server: Process? = null
    private val url = "http://127.0.0.1:18766"
    private val http = OkHttpClient()
    private val flac = javaClass.getResource("/tagged.flac")!!.readBytes()
    private lateinit var box: FakeTorBox
    private val apps = ArrayList<AppContainer>()

    @After fun end() { apps.forEach { it.close() }; server?.destroy(); server?.waitFor(); if (::box.isInitialized) box.close() }

    private suspend fun startServer() {
        server = ProcessBuilder(script).redirectErrorStream(true).redirectOutput(File.createTempFile("server", ".log")).apply { environment() += mapOf("MB_PORT" to "18766", "MB_DATA" to data) }.start()
        repeat(200) { if (runCatching { http.newCall(Request.Builder().url("$url/api/health").build()).execute().use { it.isSuccessful } }.getOrDefault(false)) return; delay(100) }
    }
    /** Signs in once, as if someone ran the command on the server. */
    private fun ownersCode() = ProcessBuilder(script, "code").redirectError(ProcessBuilder.Redirect.DISCARD).apply { environment() += mapOf("MB_DATA" to data) }.start().inputStream.bufferedReader().readText().trim()
    private fun post(path: String, body: String, token: String = "") = http.newCall(Request.Builder().url(url + path).header("Authorization", "Bearer $token").post(body.toRequestBody("application/json".toMediaType())).build()).execute().use { it.body.string() }
    private suspend fun <T> main(block: suspend () -> T): T = withContext(Dispatchers.Main) { block() }
    private suspend fun until(what: String, seconds: Int = 10, check: () -> Boolean) { repeat(seconds * 50) { if (main { check() }) return; delay(20) }; throw AssertionError("Timed out: $what. " + apps.joinToString { "${it.connect.state.value} ${it.own.now.value} ${it.connect.player.now.value} ${it.connect.problem.value}" }) }

    private suspend fun device(by: AppContainer? = null): AppContainer {
        val app = AppContainer(Files.createTempDirectory("mbm").toFile(), Services(box.url, box.url, box.url, box.url, box.url), playerOptions = listOf("--ao=null")).also { apps += it }
        main { app.signIn("tok"); app.settings.setFindCovers(false); app.settings.setEndless(false) }
        until("the library") { app.library.state.value.songs.size == 3 }
        // The first shows a code, which is typed on the second.
        val offer = by?.sync?.offerCode()
        val code = if (offer != null) app.sync.claimCode(url, offer.code) else app.sync.startCode(url)
        val done = app.scope.async { app.sync.awaitCode(code) }
        if (offer != null) by.sync.approve(offer.code, by.sync.awaitTyped(offer)!!)
        else post("/api/pair/approve", """{"code":"${code.code}"}""", Regex("\"token\":\"([^\"]+)").find(post("/api/recovery", """{"code":"${ownersCode()}"}"""))!!.groupValues[1])
        done.await(); app.sync.syncNow()
        until("connected") { app.connect.state.value.status == Status.ONLINE && app.connect.state.value.devices.isNotEmpty() }
        return app
    }

    @Test fun oneQueueOnTwoDevices() = runBlocking {
        assumeTrue("No server to test with", script != null && findMpv() != null)
        startServer()
        box = FakeTorBox { path, q, ex ->
            when {
                path.endsWith("/mylist") -> ok("""[{"id":1,"name":"Ivy Lane - Night Bus","download_type":"torrent","created_at":"2026","cached":true,"files":[${(0..2).joinToString(",") { """{"id":$it,"name":"Ivy Lane - Night Bus/0${it + 1} - ${"abc"[it]}.flac","size":${flac.size}}""" }}]}]""")
                path.endsWith("/requestdl") -> ok("\"${box.url}/cdn/${q["file_id"]}\"")
                path.startsWith("/cdn/") -> {
                    val from = ex.requestHeaders.getFirst("Range")?.substringAfter("bytes=")?.substringBefore('-')?.toInt() ?: 0
                    if (from >= flac.size) 416 to "" else { if (from > 0) ex.responseHeaders.add("Content-Range", "bytes $from-${flac.size - 1}/${flac.size}"); (if (from > 0) 206 else 200) to flac.copyOfRange(from, flac.size) }
                }
                else -> no(404, "NOT_FOUND")
            }
        }
        val a = device(); val b = device(by = a)
        until("both") { a.connect.state.value.devices.size == 2 && b.connect.state.value.devices.size == 2 }
        val ids = a.library.state.value.albums.single().songs.map { it.id }
        main { a.player.play(ids) }
        until("seen") { b.connect.state.value.elsewhere != null && b.player.now.value.playing }
        assertEquals(ids, b.player.now.value.queue); assertNull(b.own.now.value.songId)

        // Changed from the other one.
        main { b.player.repeat(2); b.player.skipTo(1); b.player.addToQueue(listOf(ids[0])) }
        until("changed") { a.own.now.value.run { index == 1 && queue.size == 4 && repeat == 2 } && b.player.now.value.queue.size == 4 }
        main { b.connect.setLevel(0.25f) }; until("quieter") { a.own.volume.value == 25 }

        // Moved over while it plays.
        until("a bit in") { a.own.now.value.playing && a.own.positionMs > 800 }
        main { b.connect.moveTo(b.connect.state.value.devices.single { it.self }.id) }
        until("moved") { b.own.now.value.playing && !a.own.now.value.playing && a.connect.state.value.elsewhere != null }
        assertEquals(1, b.own.now.value.index); assertTrue(main { b.own.positionMs } >= 700)

        // The server restarts, such as for an update. The music goes on.
        server!!.destroy(); server!!.waitFor(); until("noticed") { b.connect.state.value.status != Status.ONLINE }
        assertTrue(b.own.now.value.playing)
        startServer(); main { a.connect.visible(true); b.connect.visible(true) }
        until("back together", 30) { a.connect.state.value.run { elsewhere != null && status == Status.ONLINE && devices.size == 2 } && b.connect.state.value.status == Status.ONLINE && a.player.now.value.playing }
        delay(200)
        main { a.player.toggle() }; until("paused") { !b.own.now.value.playing && !a.player.now.value.playing }

        // Closed, so the other one goes on.
        val at = b.own.now.value.index
        b.close(); apps -= b; main { b.connect.stop() }; b.sync.signOut()
        until("alone", 15) { a.connect.state.value.elsewhere == null && a.own.now.value.queue.size == 4 }
        assertEquals(at, a.own.now.value.index); assertFalse(a.own.now.value.playing)
        main { a.player.toggle() }; until("goes on") { a.own.now.value.playing }
    }
}
