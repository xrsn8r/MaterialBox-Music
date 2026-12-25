package app.materialbox.music

import app.materialbox.music.player.NowPlaying
import app.materialbox.music.player.Offline
import app.materialbox.music.player.Repeat
import app.materialbox.music.player.findMpv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The whole path of a song on a PC, with the real mpv: the link, the song server, playing, tags and downloads. */
class PlayerTest {
    private val flac = javaClass.getResource("/tagged.flac")!!.readBytes()
    private val dir = Files.createTempDirectory("mbm").toFile()
    @Volatile private var linksGiven = 0
    @Volatile private var closedUpTo = 0
    @Volatile private var limit = false
    @Volatile private var broken = false
    @Volatile private var cutOnce = false
    private val fromCdn get() = box.asked.count { "/cdn/" in it }
    private lateinit var box: FakeTorBox
    private lateinit var app: AppContainer
    private val player get() = app.own
    private val now get() = player.now.value
    private lateinit var ids: List<String>

    @Before fun begin() {
        assumeTrue("mpv isn't installed", findMpv() != null)
        box = FakeTorBox { path, q, ex ->
            when {
                path.endsWith("/mylist") -> ok("""[{"id":1,"name":"Ivy Lane - Night Bus","download_type":"torrent","created_at":"2026","cached":true,"files":[${(0..2).joinToString(",") { """{"id":$it,"name":"Ivy Lane - Night Bus/0${it + 1} - ${"abc"[it]}.flac","size":${flac.size}}""" }}]}]""")
                path.endsWith("/requestdl") -> if (limit) no(429, "DAILY_BANDWIDTH_LIMIT_EXCEEDED") else ok("\"${box.url}/cdn/${++linksGiven}/${q["file_id"]}\"")
                path.startsWith("/cdn/") -> {
                    val from = ex.requestHeaders.getFirst("Range")?.substringAfter("bytes=")?.substringBefore('-')?.toInt() ?: 0
                    when {
                        broken -> 200 to ByteArray(5000) { 7 }
                        path.split('/')[2].toInt() <= closedUpTo -> 403 to "closed"
                        from >= flac.size -> 416 to ""
                        cutOnce -> {
                            cutOnce = false
                            ex.sendResponseHeaders(200, flac.size.toLong())
                            ex.responseBody.write(flac, 0, flac.size / 3); ex.responseBody.flush(); ex.close()
                            200 to ""
                        }
                        else -> { if (from > 0) ex.responseHeaders.add("Content-Range", "bytes $from-${flac.size - 1}/${flac.size}"); (if (from > 0) 206 else 200) to flac.copyOfRange(from, flac.size) }
                    }
                }
                else -> no(404, "NOT_FOUND")
            }
        }
        app = container()
        runBlocking { main { app.signIn("tok"); app.settings.setFindCovers(false); app.settings.setEndless(false) } }
        runBlocking { until("the library") { app.library.state.value.songs.size == 3 } }
        ids = app.library.state.value.albums.single().songs.map { it.id }
    }

    private fun container() = AppContainer(dir, Services(box.url, box.url, box.url, box.url, box.url), playerOptions = listOf("--ao=null")).also { it.saveDesk(DeskPrefs(folder = File(dir, "Music").path)) }

    @After fun end() { if (::app.isInitialized) { app.close(); box.close() }; dir.deleteRecursively() }

    private suspend fun <T> main(block: suspend () -> T): T = withContext(Dispatchers.Main) { block() }
    private suspend fun until(what: String, seconds: Int = 10, check: () -> Boolean) { repeat(seconds * 50) { if (main { check() }) return; delay(20) }; throw AssertionError("Timed out: $what. $now, ${player.positionMs} ms, problem: ${app.playbackError.value}, links $linksGiven") }

    @Test fun aSongPlaysAndTheNextOneFollowsByItself() = runBlocking {
        main { player.play(ids) }
        assertTrue(main { now.loading })
        until("playing") { now.playing && player.positionMs in 200..2000 }
        assertEquals(4000L, now.durationMs)
        until("tags") { app.song(ids[0])?.title == "Harbour" }
        until("cover") { app.library.state.value.albums.singleOrNull()?.let { app.library.coverFile(it.id).exists() } == true }
        until("the next song") { now.songId == ids[1] && now.playing && player.positionMs > 100 }
        until("the last song") { now.songId == ids[2] && now.playing }
        until("the end", 8) { !now.playing && !now.loading && now.index == 2 }
        // Everything was heard, so nothing is loaded twice.
        val before = fromCdn
        main { player.toggle() }
        until("again") { now.songId == ids[0] && now.playing && player.positionMs > 100 }
        assertEquals(before, fromCdn)
        assertArrayEquals(flac, main { File(dir, "audio").listFiles()!!.first() }.readBytes())
    }

    @Test fun pauseSeekSkipAndRepeat() = runBlocking {
        main { player.play(ids, start = 1) }
        until("playing") { now.playing && player.positionMs > 100 }
        main { player.toggle() }
        val at = main { player.positionMs }
        delay(400)
        assertEquals(at.toDouble(), main { player.positionMs }.toDouble(), 60.0); assertFalse(now.playing)
        main { player.seekTo(2500) }
        main { player.toggle() }
        until("on from there") { now.playing && player.positionMs in 2600..3900 }
        main { player.next() }
        until("next") { now.songId == ids[2] && now.playing }
        main { player.previous() }
        until("previous") { now.songId == ids[1] && now.playing && player.positionMs > 50 }
        main { player.repeat(Repeat.ALL) }; assertEquals(Repeat.ALL, now.repeat)
        main { player.skipTo(2) }
        until("last") { now.songId == ids[2] && now.playing }
        main { player.seekTo(3500) }
        until("round to the first") { now.songId == ids[0] && now.playing }
        main { player.repeat(Repeat.ONE) }; assertEquals(Repeat.ONE, now.repeat)
        until("ready") { now.playing && player.positionMs > 200 }
        main { player.seekTo(3500) }
        delay(1500)
        assertEquals(ids[0], now.songId); assertTrue(now.playing); assertTrue(main { player.positionMs } < 2500)
    }

    @Test fun theQueueCanChangeWhilePlaying() = runBlocking {
        main { player.play(listOf(ids[0])) }
        until("playing") { now.playing && player.positionMs > 100 }
        main { player.addToQueue(listOf(ids[1])); player.playNext(listOf(ids[2])) }
        assertEquals(listOf(ids[0], ids[2], ids[1]), now.queue)
        main { player.seekTo(3500) }
        until("the one put next") { now.songId == ids[2] && now.playing }
        main { player.remove(1) }
        until("the one after it") { now.songId == ids[1] && now.playing && now.queue == listOf(ids[0], ids[1]) }
        main { player.shuffle(true) }; assertTrue(now.shuffle); assertEquals(ids[1], now.songId)
        main { player.stop() }
        assertNull(now.songId)
        delay(300); assertNull(now.songId)
    }

    @Test fun itTakesOverWhatPlayedElsewhere() = runBlocking {
        main { player.play(listOf(ids[0])) }; until("playing") { now.playing }
        val theirs = NowPlaying(ids, 1, shuffle = true, repeat = Repeat.ALL, order = listOf(2, 1, 0), added = setOf(ids[2]))
        main { player.load(theirs, 1500, play = true) }
        assertEquals(theirs.order, now.order); assertEquals(theirs.added, now.added); assertEquals(Repeat.ALL, now.repeat)
        until("on from there") { now.songId == ids[1] && now.playing && player.positionMs in 1600..3500 }
        until("in their order", 15) { now.songId == ids[0] && now.playing }
        main { player.load(theirs.copy(index = 2, order = null), 2000, play = false) }
        delay(500); assertFalse(now.playing); assertEquals(2, now.index); assertEquals(2000L, main { player.positionMs }); assertFalse(now.shuffle)
        main { player.toggle() }; until("when asked") { now.songId == ids[2] && now.playing && player.positionMs in 2100..3900 }
        main { player.load(NowPlaying(), 0, play = false) }; assertNull(now.songId)
    }

    @Test fun theVeryEndOfASong() = runBlocking {
        for (from in listOf(3_700L, 3_800L, 3_850L, 3_900L, 3_950L, 3_990L, 4_000L, 4_400L)) {
            main { player.load(NowPlaying(ids, 0), from, play = true) }
            until("the next one, from $from") { now.index == 1 && now.playing }
            assertNull(app.playbackError.value)
        }
        main { player.load(NowPlaying(ids, 2), 3_800, play = true) }
        until("the end") { !now.playing && !now.loading && now.index == 2 }
        assertNull(app.playbackError.value)
        main { player.toggle() }; until("from the start") { now.index == 0 && now.playing }
    }

    /** However the player's news and what's pressed get mixed up, in the end the app shows what mpv does. */
    @Test fun quickHandsDoNotConfuseIt() = runBlocking {
        val random = kotlin.random.Random(7)
        repeat(25) { round ->
            repeat(random.nextInt(1, 4)) {
                when (random.nextInt(4)) {
                    0 -> main { player.play(ids, start = random.nextInt(3)) }
                    1 -> main { player.next() }
                    2 -> main { player.previous() }
                    else -> main { player.load(NowPlaying(ids, 0), random.nextLong(3_600, 4_050), play = true) }
                }
                delay(random.nextLong(0, 260))
            }
            main { player.load(NowPlaying(ids, 0), random.nextLong(3_600, 4_050), play = true) }
            until("the next one, round $round") { now.index == 1 && now.playing && player.positionMs in 100..3_500 }
            assertNull(app.playbackError.value)
        }
    }

    @Test fun itComesBackWhereItWas() = runBlocking {
        main { player.play(ids, start = 1) }
        until("playing") { now.playing && player.positionMs > 700 }
        main { player.setVolume(35); app.saveDesk(app.desk.value.copy(width = 900)) ; app.close() }
        app = container()
        until("the queue") { now.queue == ids && now.index == 1 }
        assertFalse(now.playing); assertEquals(35, player.volume.value)
        val at = main { player.positionMs }; assertTrue("$at", at in 600..3000)
        main { player.toggle() }
        until("playing on") { now.playing && player.positionMs in at + 50..3990 }
    }

    @Test fun linksThatClosedAreAskedForAgain() = runBlocking {
        closedUpTo = 1
        main { player.play(ids) }
        until("playing") { now.playing && player.positionMs > 100 }
        assertTrue(linksGiven >= 2)
        assertNull(app.playbackError.value)
    }

    @Test fun aBrokenConnectionIsPickedUpAgain() = runBlocking {
        cutOnce = true
        main { player.play(listOf(ids[0])) }
        until("the end", 12) { !now.playing && !now.loading && player.positionMs >= 3900 }
        assertArrayEquals(flac, File(dir, "audio").listFiles()!!.single().readBytes())
    }

    @Test fun problemsAreExplained() = runBlocking {
        limit = true
        main { player.play(ids) }
        until("TorBox's limit") { app.playbackError.value?.contains("limit", ignoreCase = true) == true && !now.playing && !now.loading }
        limit = false
        main { player.toggle() }
        until("playing after all") { now.playing && app.playbackError.value == null }
        main { player.stop(); app.clearCache() }
        broken = true
        main { player.play(listOf(ids[2])) }
        until("a file that isn't music") { app.playbackError.value == "This PC can't play this file." && !now.loading }
    }

    @Test fun downloadsAreOrdinaryFiles() = runBlocking {
        main { app.download(ids.mapNotNull(app::song)) }
        until("downloads") { app.offline.songs.value.let { m -> m.size == 3 && m.values.all { it.done } } }
        val files = File(dir, "Music").walkTopDown().filter { it.isFile }.toList()
        assertEquals(3, files.size)
        assertTrue(files.toString(), files.all { it.invariantSeparatorsPath.contains("Ivy Lane/Night Bus/0") && it.extension == "flac" && it.length() == flac.size.toLong() })
        val before = fromCdn
        main { player.play(ids) }
        until("playing from the disk") { now.playing && player.positionMs > 100 }
        assertEquals(before, fromCdn)
        main { app.offline.removeAll() }
        until("gone") { !File(dir, "Music/Ivy Lane").exists() }
    }

    /** Windows is strict about files that something has open. */
    @Test fun aDownloadCanGoWhileItsBeingRead() = runBlocking {
        main { app.download(listOfNotNull(app.song(ids[0]))) }
        until("the download") { app.offline.songs.value[ids[0]]?.done == true }
        val file = File(dir, "Music").walkTopDown().single { it.isFile }
        file.appendBytes(ByteArray(30_000_000)) // too big to be handed over in one go
        java.net.URI(app.server.url(ids[0])).toURL().openStream().use { song ->
            assertEquals(1, song.readNBytes(1).size)
            main { app.offline.remove(listOf(ids[0])) }
            until("gone") { !file.exists() }
            assertTrue("The rest can still be read", song.readAllBytes().size > 30_000_000)
        }
        until("its folders too") { !File(dir, "Music/Ivy Lane").exists() }
    }

    @Test fun namesWindowsAccepts() {
        assertEquals("What_ _Live_", Offline.clean("What? \"Live\""))
        assertEquals("_CON", Offline.clean("CON")); assertEquals("_aux.flac", Offline.clean("aux.flac"))
        assertEquals("Wait", Offline.clean("Wait... "))
        assertEquals("_", Offline.clean(" .. "))
    }
}
