package app.materialbox.music

import app.materialbox.music.data.Airlock
import app.materialbox.music.data.Download
import app.materialbox.music.data.RemoteFile
import app.materialbox.music.data.TorBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList

/** Keeping music in TorBox's Airlock. */
class AirlockTest {
    private class Item(val type: String, val id: Int, var name: String, val file: String, val extra: String = "", var locked: Boolean = false, var tags: String = "\"mine\"")

    private val scope = CoroutineScope(Dispatchers.Default)
    private val file = Files.createTempDirectory("lock").resolve("airlock.json").toFile()
    private val edits = CopyOnWriteArrayList<Pair<String, JsonObject>>()
    private var room = 100
    private var wipes = false
    @Volatile private var on = true
    private val items = mutableListOf(
        Item("torrent", 1, "Ivy Lane - Night Bus", "01 - Harbour.flac"), Item("webdl", 2, "Harbour.flac", "Harbour.flac"),
        Item("usenet", 3, "Saltwind - Tide", "Tide.mp3"), Item("torrent", 4, "Already there", "a.flac", locked = true),
        Item("torrent", 5, "A film", "theme.mp3", extra = """,{"id":2,"name":"film.mkv","size":9000}"""), Item("torrent", 6, "Another film", "film.mkv"),
    )
    private val box = FakeTorBox { path, _, ex ->
        if (path.endsWith("/mylist")) ok(items.joinToString(",", "[", "]") { """{"id":${it.id},"name":"${it.name}","download_type":"${it.type}","created_at":"2026-01-0${it.id}","cached":true,"airlocked":${it.locked},"tags":[${it.tags}],"files":[{"id":1,"name":"${it.file}","size":100}${it.extra}]}""" })
        else {
            assertEquals("PUT", ex.requestMethod); assertEquals("Bearer t", ex.requestHeaders.getFirst("Authorization"))
            val body = Json.parseToJsonElement(ex.requestBody.readBytes().decodeToString()).jsonObject
            edits += path to body
            val item = items.first { i -> i.id.toString() == body.entries.first { it.key.endsWith("_id") }.value.jsonPrimitive.content }
            when {
                "name" in body -> { item.name = body.getValue("name").jsonPrimitive.content; ok("null") }
                room == 0 -> no(429, "AIRLOCK_LIMIT_REACHED", "You have reached your Airlock storage limit.")
                else -> { room--; item.locked = body.getValue("airlocked").jsonPrimitive.boolean; if (wipes) item.name = ""; ok("null") }
            }
        }
    }
    private val torbox = TorBox(OkHttpClient(), box.url) { "t" }
    private fun airlock() = Airlock(file, scope, torbox, { on }, { on = false }, 1)
    private suspend fun Airlock.lookNow() { look(torbox.list().done); withTimeout(10_000) { while (state.value.moving) delay(10) } }
    @After fun stop() { box.close(); scope.cancel() }

    @Test fun musicIsPutThereOnceAndNothingElseIsTouched() = runBlocking {
        val a = airlock(); a.load(); a.lookNow()
        assertEquals("Newest first, films left alone", listOf("/usenet/editusenetdownload", "/webdl/editwebdownload", "/torrents/edittorrent"), edits.map { it.first })
        assertEquals(listOf(setOf("usenet_download_id", "airlocked"), setOf("webdl_id", "airlocked"), setOf("torrent_id", "airlocked")), edits.map { it.second.keys })
        assertEquals(4, a.state.value.kept); assertEquals(4, a.state.value.total); assertNull(a.state.value.problem)
        // Taken out again by hand: it stays out, also after a restart.
        items[0].locked = false; edits.clear()
        val b = airlock(); b.load(); b.lookNow(); assertTrue(edits.isEmpty()); assertEquals(3, b.state.value.kept)
        // Something new follows by itself.
        items += Item("webdl", 7, "Rain.flac", "Rain.flac"); b.lookNow(); assertEquals(1, edits.size); assertTrue(items.last().locked)
    }

    @Test fun nothingHappensWhileItsOff() = runBlocking {
        on = false; val a = airlock(); a.load(); a.lookNow(); delay(50)
        assertTrue(edits.isEmpty()); assertEquals(1, a.state.value.kept)
    }

    @Test fun aFullAirlockStopsAndCarriesOnLater() = runBlocking {
        room = 1; val a = airlock(); a.load(); a.lookNow()
        assertEquals("Your Airlock is full.", a.state.value.problem); assertEquals(2, a.state.value.kept); assertEquals(2, edits.size)
        room = 9; a.lookNow(); assertNull(a.state.value.problem); assertEquals(4, a.state.value.kept)
    }

    @Test fun ifTorBoxChangesMoreItStopsAndPutsItBack() = runBlocking {
        wipes = true; val a = airlock(); a.load(); a.lookNow()
        assertFalse(on); assertEquals(2, edits.size); assertEquals("Saltwind - Tide", items[2].name)
        assertTrue(a.state.value.problem!!.contains("switched off")); assertEquals(1, items.count { it.locked && it.id != 4 })
    }

    private suspend fun Airlock.emptyNow() { empty(); withTimeout(10_000) { while (state.value.left != null) delay(10) } }

    @Test fun emptyingTakesEverythingOutAndStaysOff() = runBlocking {
        val a = airlock(); a.load(); a.lookNow(); items[5].locked = true; a.lookNow()
        assertEquals("Films count too", 5, a.state.value.locked); assertEquals(items.filter { it.locked }.size, 5)
        edits.clear(); a.emptyNow()
        assertTrue(items.none { it.locked }); assertFalse(on); assertNull(a.state.value.problem)
        assertEquals(5, edits.size); assertTrue("Nothing else is sent", edits.all { (_, b) -> b.keys.size == 2 && !b.getValue("airlocked").jsonPrimitive.boolean })
        assertEquals(0, a.state.value.locked); assertEquals(0, a.state.value.kept); assertEquals(0L, a.state.value.bytes)
        a.lookNow(); assertEquals("Nothing goes back by itself", 5, edits.size)
        // Turned on again, all of the music may go in again.
        on = true; a.forget(); a.lookNow(); assertEquals(listOf(1, 2, 3, 4), items.filter { it.locked }.map { it.id })
    }

    @Test fun emptyingStopsWhenTorBoxChangesMore() = runBlocking {
        val a = airlock(); a.load(); a.lookNow(); edits.clear(); wipes = true; a.emptyNow()
        assertTrue("stopped" in a.state.value.problem!!); assertEquals("One edit, and the repair", 2, edits.size); assertTrue(items.none { it.name.isEmpty() })
        assertEquals("The repair doesn't put it back in", 3, items.count { it.locked })
    }

    @Test fun mostlyMusic() {
        fun d(vararg f: Pair<String, Long>) = Download("torrent", 1, "x", files = f.mapIndexed { i, (n, s) -> RemoteFile(i.toLong(), n, s) })
        assertTrue(Airlock.isMusic(d("a.flac" to 300, "scan.png" to 200))); assertTrue(Airlock.isMusic(d("a.mp3" to 0)))
        assertFalse(Airlock.isMusic(d("a.mp3" to 5, "film.mkv" to 900))); assertFalse(Airlock.isMusic(d("film.mkv" to 900)))
    }
}
