package app.materialbox.music

import app.materialbox.music.data.Download
import app.materialbox.music.data.RemoteFile
import app.materialbox.music.data.StartFresh
import app.materialbox.music.data.TorBox
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Deleting music from TorBox: only what was chosen, and never everything at once. */
class StartFreshTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val sent = CopyOnWriteArrayList<Pair<String, String>>()
    private val gone = CopyOnWriteArrayList<Pair<String, Long>>()
    @Volatile private var answer: (String, String) -> Pair<Int, Any>? = { _, _ -> null }
    private val box = FakeTorBox { path, _, ex -> val body = ex.requestBody.readBytes().decodeToString(); sent += path to body; answer(path, body) ?: ok("null") }
    private val fresh = StartFresh(scope, TorBox(OkHttpClient(), box.url) { "t" }, { gone += it }, 1)
    @After fun stop() { box.close(); scope.cancel() }

    private fun no(code: Int, error: String, detail: String) = code to """{"success":false,"error":"$error","detail":"$detail","data":null}"""
    private fun d(id: Long, name: String, vararg files: Pair<String, Long>, type: String = "torrent", locked: Boolean = false) = Download(type, id, name, files = files.mapIndexed { i, (n, s) -> RemoteFile(i.toLong(), n, s) }, airlocked = locked)
    private suspend fun done() = withTimeout(10_000) { while (fresh.state.value.left != null) delay(5) }

    @Test fun onlyWhatWasChosenGoesOneByOne() = runBlocking {
        fresh.delete(listOf(d(1, "A", "a.flac" to 9), d(2, "B", "b.mp3" to 9, type = "webdl"), d(3, "C", "c.mp3" to 9, type = "usenet"))); done()
        assertEquals(listOf("/torrents/controltorrent", "/webdl/controlwebdownload", "/usenet/controlusenetdownload"), sent.map { it.first })
        assertTrue("$sent", sent.all { "\"delete\"" in it.second && "\"all\":false" in it.second })
        assertEquals(listOf("torrent" to 1L, "webdl" to 2L, "usenet" to 3L).toSet(), gone.toSet()); assertEquals(3, fresh.state.value.deleted); assertNull(fresh.state.value.problem)
    }

    @Test fun oneThatFailsStaysAndTheRestGoesOn() = runBlocking {
        answer = { _, b -> if ("\"torrent_id\":2" in b) no(500, "DATABASE_ERROR", "Try later") else if ("\"torrent_id\":3" in b) no(404, "ITEM_NOT_FOUND", "Gone") else null }
        fresh.delete((1L..4L).map { d(it, "$it", "a.flac" to 9) }); done()
        assertEquals(setOf(1L, 3L, 4L), gone.map { it.second }.toSet()); assertEquals(1, fresh.state.value.kept); assertEquals(3, fresh.state.value.deleted); assertEquals("Try later", fresh.state.value.problem)
    }

    @Test fun withoutASignInItStopsAtOnce() = runBlocking {
        answer = { _, _ -> no(401, "BAD_TOKEN", "Sign in again") }
        fresh.delete((1L..4L).map { d(it, "$it", "a.flac" to 9) }); done()
        assertEquals(1, sent.size); assertTrue(gone.isEmpty()); assertEquals("Sign in again", fresh.state.value.problem)
    }

    @Test fun stoppingKeepsTheRest() = runBlocking {
        answer = { _, _ -> Thread.sleep(60); null }
        fresh.delete((1L..50L).map { d(it, "$it", "a.flac" to 9) }); withTimeout(5_000) { while (fresh.state.value.deleted < 2) delay(2) }; fresh.stop(); done()
        assertTrue(sent.size < 10); assertEquals("What's gone is forgotten here too", fresh.state.value.deleted, gone.size)
    }

    @Test fun somethingHeldInTheAirlockIsTakenOutFirst() = runBlocking {
        var out = false
        answer = { p, _ -> if (p.endsWith("/edittorrent")) { out = true; null } else if (!out) no(400, "AIRLOCKED", "It's in the Airlock") else null }
        fresh.delete(listOf(d(1, "A", "a.flac" to 9, locked = true))); done()
        assertEquals(listOf("controltorrent", "edittorrent", "controltorrent"), sent.map { it.first.substringAfterLast('/') }); assertEquals(1, fresh.state.value.deleted)
    }

    @Test fun whatCountsAsMusic() {
        val mb = 1024L * 1024
        val album = d(1, "Ivy Lane - Night Bus", "01 Harbour.flac" to 30 * mb, "cover.jpg" to mb)
        val film = d(2, "A Film 2020", "film.mkv" to 4000 * mb); val concert = d(3, "A concert", "show.mkv" to 4000 * mb, "extra.mp3" to 5 * mb)
        val book = d(4, "The Lamp (Unabridged)", "1.mp3" to 20 * mb); val chapters = d(5, "The Lamp", "Chapter 01.mp3" to 9 * mb, "Chapter 02.mp3" to 9 * mb)
        val long = d(6, "The Lamp", "part1.m4a" to 300 * mb); val program = d(7, "A program", "setup.exe" to 900 * mb)
        val s = StartFresh.sort(listOf(film, album, concert, book, chapters, long, program))
        assertEquals(listOf(album), s.music); assertEquals(setOf(book, chapters, long), s.unsure.toSet())
        assertEquals("With a scanned booklet", 1, StartFresh.sort(listOf(d(9, "Old record", "a.mp3" to 8 * mb, "scans/01.tif" to 300 * mb, "booklet.pdf" to 90 * mb))).music.size)
        assertEquals("Only pictures", StartFresh.Sorted(emptyList(), emptyList()), StartFresh.sort(listOf(d(10, "Photos", "a.jpg" to mb))))
        assertTrue("Lossless songs are large", d(8, "Long pieces", "one.flac" to 200 * mb) in StartFresh.sort(listOf(d(8, "Long pieces", "one.flac" to 200 * mb))).music)
    }
}
