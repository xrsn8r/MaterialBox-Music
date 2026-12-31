package app.materialbox.music

import app.materialbox.music.data.Quality
import app.materialbox.music.player.NowPlaying
import app.materialbox.music.player.Offline
import app.materialbox.music.player.Piece
import app.materialbox.music.player.Repeat
import app.materialbox.music.player.Rhythm
import app.materialbox.music.player.SleepTimer
import app.materialbox.music.player.findMpv
import app.materialbox.music.player.isWindows
import app.materialbox.music.ui.ClipPictures
import java.io.File
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.SocketChannel
import java.nio.file.Files
import kotlin.math.pow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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

/** The whole path of a song on a PC, with the real mpv: the link, the song server, playing, tags and downloads. */
class PlayerTest {
    private val flac = javaClass.getResource("/tagged.flac")!!.readBytes()
    /** Songs with a beat instead, by the number of their file. */
    @Volatile private var beats: List<ByteArray>? = null
    private val dir = Files.createTempDirectory("mbm").toFile()
    @Volatile private var linksGiven = 0
    @Volatile private var closedUpTo = 0
    @Volatile private var limit = false
    @Volatile private var broken = false
    @Volatile private var cutOnce = false
    /** Files that aren't there any more. */
    @Volatile private var missing = emptySet<String>()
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
                    val flac = beats?.get(path.last().digitToInt()) ?: flac
                    val from = ex.requestHeaders.getFirst("Range")?.substringAfter("bytes=")?.substringBefore('-')?.toInt() ?: 0
                    when {
                        path.substringAfterLast('/') in missing -> 404 to "gone"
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
                path == "/junky/manifest.json" -> 200 to """{"name":"Junky","resources":["search","stream"]}"""
                path == "/junky/search" -> 200 to """{"tracks":[{"id":"1","title":"Borrowed","artist":"Guest","duration":4}]}"""
                path.startsWith("/junky/stream") -> if (junkyIsDown) 503 to "busy" else 200 to """{"url":"${box.url}/junk"}"""
                path == "/junk" -> 200 to ByteArray(5000) { 7 }
                path == "/crate/manifest.json" -> 200 to """{"sheem":1,"id":"com.example.crate","name":"Crate","resources":["stream","search"]}"""
                path == "/crate/search" -> 200 to """{"tracks":[{"id":"a/1","title":"Borrowed","artists":[{"name":"Guest"}],"duration":4}]}"""
                path == "/crate/stream" && sizes -> 200 to """{"streams":[{"url":"${box.url}/sized/flac","format":"flac"},{"url":"${box.url}/sized/320","format":"mp3","bitrate":320},{"url":"${box.url}/sized/128","format":"mp3","bitrate":128}]}"""
                path.startsWith("/sized/") -> { opened += path.removePrefix("/sized/"); 200 to flac }
                path == "/crate/stream" -> 200 to """{"streams":[{"url":"${box.url}/broken","format":"flac"},{"url":"${box.url}/cdn/9/0","format":"flac","label":"Copy"}]}"""
                path == "/broken" -> 500 to "no"
                else -> no(404, "NOT_FOUND")
            }
        }
        app = container()
        runBlocking { main { app.signIn("tok"); app.settings.setFindCovers(false); app.settings.setEndless(false) } }
        runBlocking { until("the library") { app.library.state.value.songs.size == 3 } }
        ids = app.library.state.value.albums.single().songs.map { it.id }
    }

    private fun container() = AppContainer(dir, Services(box.url, box.url, box.url, box.url, box.url), playerOptions = listOf("--ao=null")).also { it.saveDesk(DeskPrefs(folder = File(dir, "Music").path)) }

    @Volatile private var sizes = false
    private val opened = java.util.concurrent.CopyOnWriteArrayList<String>()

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

    @Test fun aSongStaysWithTheQualityItBeganWith() = runBlocking {
        sizes = true; suspend fun set(play: Quality, save: Quality) { main { app.settings.setQuality(play); app.settings.setDownloadQuality(save) }; until("settings") { app.settings.prefs.value?.let { it.quality == play && it.downloadQuality == save } == true } }
        set(Quality.LOW, Quality.MEDIUM)
        val found = app.addons.search(app.addons.install("${box.url}/crate/manifest.json"), "x").songs; val id = found.single().id
        main { app.addons.remember(found) }
        fun get(url: String, from: Int = 0) = (java.net.URI(url).toURL().openConnection() as java.net.HttpURLConnection).run { if (from > 0) setRequestProperty("Range", "bytes=$from-"); inputStream.use { it.readBytes() } }
        val url = app.server.url(id); get(url, 0).let { assertArrayEquals(flac, it) }; assertEquals(listOf("128"), opened.toList())
        main { app.download(found) }; until("the download") { app.offline.songs.value[id]?.done == true }
        assertEquals(listOf("128", "320"), opened.toList())
        assertTrue("Named after what it is", File(dir, "Music").walkTopDown().single { it.isFile }.extension == "flac")
        set(Quality.LOSSLESS, Quality.LOSSLESS); assertArrayEquals(flac.copyOfRange(500, flac.size), get(url, 500))
        assertEquals("What was played before is still here", listOf("128", "320"), opened.toList())
        main { app.offline.removeAll() }; until("gone") { !File(dir, "Music/Guest").exists() }
        get(app.server.url(id)); assertEquals("A new time, a new choice", "flac", opened.last())
    }

    @Test fun theNextVersionOfAnAddonsSongPlaysWhenTheFirstDoesNotOpen() = runBlocking {
        val found = app.addons.search(app.addons.install("${box.url}/crate/manifest.json"), "x").songs
        main { app.addons.remember(found); player.play(found.map { it.id }) }
        until("playing") { now.playing && player.positionMs > 100 }
        assertTrue(app.addons.stream(found.single().id).url.endsWith("/cdn/9/0"))
    }

    /** A cover that moves: every picture whole, the right way up, and starting over at the end. */
    @Test fun aClipIsPicturesOverAndOver() {
        val clip = File(dir, "clip.mp4").apply { writeBytes(PlayerTest::class.java.getResource("/bright.mp4")!!.readBytes()) }
        ClipPictures(findMpv()!!, clip, 64).use { c ->
            assertEquals(24.0, c.perSecond, 0.1)
            val p = ByteArray(64 * 64 * 4); val tops = ArrayList<Int>()
            fun blue(x: Int, y: Int) = p[(y * 64 + x) * 4].toInt() and 0xFF
            fun red(x: Int, y: Int) = p[(y * 64 + x) * 4 + 2].toInt() and 0xFF
            // Half a second long: red above, blue below, and it gets brighter.
            repeat(30) { c.next(p); assertTrue("$it: ${red(32, 60)} ${blue(32, 60)}", blue(32, 60) > 150 && red(32, 60) < 90); tops += red(32, 4) }
            assertTrue("$tops", tops[10] > tops[0] + 40); assertEquals("From the start again", tops[0].toDouble(), tops[12].toDouble(), 6.0)
        }
    }

    @Test fun whatASongTurnsOutToBe() = runBlocking {
        main { player.play(ids) }
        until("what it is") { now.sound != null }; assertEquals("FLAC", now.sound!!.codec); assertTrue(now.sound!!.lossless); assertFalse(now.sound!!.hiRes)
        // Also from an addon that says nothing about its files.
        val found = app.addons.search(app.addons.install("${box.url}/crate/manifest.json"), "x").songs
        main { app.addons.remember(found); player.play(found.map { it.id }) }
        assertNull("Not what the last one was", main { now.sound }); until("the addon's") { now.sound?.codec == "FLAC" }
        until("the next song") { !now.playing || now.songId != found.single().id || now.sound != null }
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
        // Mixed: shuffled no longer, and what plays isn't disturbed.
        main { player.play(ids, 0) }; until("playing again") { now.playing && player.positionMs > 200 }
        main { player.arrange(listOf(ids[2], ids[1])) }; assertEquals(listOf(ids[0], ids[2], ids[1]), now.queue); assertTrue(now.playing && !now.shuffle && player.positionMs > 200)
        main { player.seekTo(3500) }; until("in the new order") { now.songId == ids[2] && now.playing }
        main { player.stop() }
        assertNull(now.songId)
        delay(300); assertNull(now.songId)
    }

    /** Whatever goes wrong with one thing it's told, the player still listens to the next. */
    @Test fun aSongThatCannotEvenBeAskedForDoesNotStopThePlayer() = runBlocking {
        val odd = app.song(ids[0])!!.copy(id = "addon:x:1", albumId = "addon:x", streamUrl = "https://a b/%")
        main { app.addons.remember(listOf(odd)); player.play(listOf(odd.id)) }
        until("said so") { app.playbackError.value != null && !now.playing }
        main { player.play(ids) }; until("the next one plays") { now.playing && player.positionMs > 100 }
        assertNull(main { app.playbackError.value })
    }

    /** The PC can end mpv, and so can a driver that fails. */
    @Test fun itPlaysOnAfterItsPlayerWasEnded() = runBlocking {
        main { player.play(ids) }; until("playing") { now.playing && player.positionMs > 100 }
        ProcessHandle.current().descendants().filter { it.info().command().orElse("").contains("mpv") }.forEach { it.destroyForcibly() }
        until("it noticed") { !now.playing }
        main { player.toggle() }; until("goes on") { now.playing && player.positionMs > 100 && now.songId == ids[0] }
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

    /** What one mpv does right now, asked from outside of the app: its loudness, 0 to 1, and where it is. Null while it plays nothing. */
    private class Voice(val loud: Double, val at: Double)
    private fun voices(): Map<String, Voice?> = File(System.getProperty("java.io.tmpdir")).listFiles { f -> f.name.startsWith("mbmusic-mpv-${ProcessHandle.current().pid()}-") }.orEmpty().mapNotNull { f ->
        runCatching {
            SocketChannel.open(StandardProtocolFamily.UNIX).use { c ->
                c.connect(UnixDomainSocketAddress.of(f.path)); val lines = Channels.newInputStream(c).bufferedReader()
                fun ask(what: String): String? { Channels.newOutputStream(c).write("{\"command\":[\"get_property\",\"$what\"],\"request_id\":7}\n".toByteArray()); while (true) { val l = lines.readLine() ?: return null; if ("\"request_id\":7" in l) return Regex("\"data\":([^,}]+)").find(l)?.groupValues?.get(1) } }
                // The one that reads tags says nothing here.
                if (ask("options/audio-client-name") != "\"MB Music\"") null else f.name to if (ask("pause") == "true") null else ask("time-pos")?.toDoubleOrNull()?.let { Voice((ask("volume")!!.toDouble() / 100).pow(3), it) }
            }
        }.getOrNull()
    }.toMap()

    @Test fun songsAreMixedOnTheBeat() = runBlocking {
        fun song(bpm: Double): ByteArray {
            val x = Beats.track(bpm, 64.0, 0.4, rate = 44_100); val b = java.nio.ByteBuffer.allocate(44 + x.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt(36 + x.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(44_100).putInt(44_100 * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(x.size * 2)
            for (v in x) b.putShort((v * 32767).toInt().coerceIn(-32768, 32767).toShort())
            return b.array()
        }
        beats = listOf(song(124.0), song(100.0), song(120.0)); main { app.settings.setBeatMix(true); player.setVolume(100) }; until("set") { app.crossfade.on }
        val piece = app.hear(Piece(ids[0], 24_000, 45))!!; assertEquals(40.0, piece.size / 11_025.0, 0.02)
        val r = Rhythm.listen(piece); assertEquals(60_000 / 124.0, r.beatMs!!, 0.05); val bar = 240_000 / 124.0; val o = ((24_000 + r.barAtMs - 400) % bar + bar) % bar; assertTrue("$o", minOf(o, bar - o) < 15)
        main { player.play(listOf(ids[0], ids[2])) }; until("playing") { now.playing && player.positionMs > 100 }
        until("it knows how") { app.crossfade.mix(ids[0], now.durationMs, ids[2]) != null }
        val mix = main { app.crossfade.mix(ids[0], now.durationMs, ids[2])!! }; assertTrue("$mix", mix.onTheBeat); assertEquals(120 / 124.0, mix.speed, 0.001)
        main { player.seekTo(mix.atMs - 13_000) }; var last = 0L; val gave = System.nanoTime() + 25_000_000_000
        while (main { now.index } == 0) { last = main { player.positionMs }; assertTrue("$last of $mix", System.nanoTime() < gave); delay(20) }
        assertTrue("$last, not ${mix.atMs}", last in mix.atMs - 450..mix.atMs + 100)
        // On the beat well before they've changed places.
        val off = ArrayList<Double>(); val end = System.nanoTime() + (mix.overMs - 1_000) * 1_000_000; while (System.nanoTime() < end) { player.offBeatMs?.let { if (off.lastOrNull() != it) off += it }; delay(50) }
        println("OFF $mix ${off.map { it.toInt() }}"); assertTrue("$off", off.size > 20 && off.drop(off.size / 2).all { kotlin.math.abs(it) < 15 })
        delay(1_800); if (!isWindows) voices().values.filterNotNull().let { v -> assertEquals("One is left", 1, v.size); assertEquals("as loud as before", 1.0, v.single().loud, 0.001) }
        assertTrue(now.playing); assertNull(app.playbackError.value)
        main { app.settings.setBeatMix(false) }; until("off") { !app.crossfade.on }
    }

    @Test fun songsBlendIntoEachOther() = runBlocking {
        main { app.settings.setCrossfade(1); player.setVolume(100) }; until("set") { app.crossfade.on }
        val mixed = listOf(ids[0], ids[2], ids[1]); val turns = ArrayList<Long>()
        main { player.play(mixed) }; until("playing") { now.playing && player.positionMs > 100 }
        var loading = 0; var most = 0
        for (i in 1..2) {
            var last = 0L
            until("song $i") { if (now.loading) loading++; if (now.index < i) last = player.positionMs; now.index == i }
            turns += last; assertTrue("$i begins at its beginning", main { player.positionMs } < 400); assertTrue(now.playing)
            if (!isWindows) {
                val heard = ArrayList<List<Voice>>(); val end = System.nanoTime() + 900_000_000
                while (System.nanoTime() < end) { val all = voices(); val playing = all.values.filterNotNull(); if (playing.isNotEmpty()) heard += playing; if (playing.size == 2) most = maxOf(most, all.size); delay(20) }
                val both = heard.filter { it.size == 2 }; assertTrue("Both are heard: ${heard.map { it.size }}", both.size > 5)
                // Asked one after the other, so they're not from exactly the same moment.
                both.forEach { (a, b) -> assertEquals(1.0, a.loud * a.loud + b.loud * b.loud, 0.25) }
                val old = both.map { it.maxBy(Voice::at).loud }; val new = both.map { it.minBy(Voice::at).loud }
                assertTrue("$old", old == old.sortedDescending() && old.first() > 0.7 && old.last() < 0.5); assertTrue("$new", new == new.sorted() && new.first() < 0.6 && new.last() > 0.85)
                delay(400); voices().values.filterNotNull().let { v -> assertEquals("One is left", 1, v.size); assertEquals("as loud as before", 1.0, v.single().loud, 0.001) }
            }
        }
        turns.forEach { assertTrue("$turns", it in 2_400..2_750) }; assertEquals("Never loading", 0, loading); assertTrue("The next one isn't made ready while two play: $most", most <= 2)
        until("the end") { !now.playing && !now.loading && now.index == 2 }; assertNull(app.playbackError.value)
    }

    @Test fun whatIsPressedWhileSongsBlend() = runBlocking {
        main { app.settings.setCrossfade(1); player.setVolume(100) }; until("set") { app.crossfade.on }
        val mixed = listOf(ids[0], ids[2], ids[1])
        // They're short, so the second mpv has much less time to get ready than usual.
        suspend fun blending() {
            main { player.load(NowPlaying(mixed, 0), 300, play = true) }; until("blending") { now.index == 1 && player.positionMs in 200..500 }
            if (!isWindows) assertEquals("Both are heard", 2, voices().values.filterNotNull().size)
        }
        blending(); main { player.toggle() }; delay(300)
        val at = main { player.positionMs }; if (!isWindows) assertEquals("Both wait", listOf(null, null), voices().values.toList())
        delay(1_200); assertEquals(at.toDouble(), main { player.positionMs }.toDouble(), 60.0); assertFalse(now.playing)
        main { player.toggle() }; until("on it goes") { now.playing && player.positionMs in at + 100..3_000 }; delay(1_000); if (!isWindows) assertEquals("One plays, another may get ready", 1, voices().values.filterNotNull().size)
        // Skipping, seeking and stopping end it at once.
        blending(); main { player.next() }; until("the one after") { now.index == 2 && now.playing }; delay(200); if (!isWindows) assertEquals(1.0, voices().values.filterNotNull().single().loud, 0.001)
        blending(); main { player.seekTo(2_000) }; until("there") { now.playing && player.positionMs in 2_100..2_800 }; assertEquals(1, now.index); if (!isWindows) assertEquals(1.0, voices().values.filterNotNull().single().loud, 0.001)
        blending(); main { player.setVolume(50) }; delay(1_200); if (!isWindows) assertEquals(0.125, voices().values.filterNotNull().single().loud, 0.001); main { player.setVolume(100) }
        blending(); main { player.stop() }; delay(400); assertNull(now.songId); assertEquals(0L, main { player.positionMs })
        // The next song changes at the last moment, or there is none any more.
        main { player.load(NowPlaying(mixed, 0), 300, play = true) }; until("soon") { now.playing && player.positionMs > 2_100 }; main { player.playNext(listOf(ids[1])) }; until("the new one") { now.index == 1 && now.playing }; assertEquals(ids[1], now.songId)
        main { player.load(NowPlaying(mixed, 0), 300, play = true) }; until("soon") { now.playing && player.positionMs > 2_100 }; main { app.connect.setSleep(SleepTimer.END_OF_SONG) }
        until("its very end") { !now.playing }; assertTrue("$now ${main { player.positionMs }}", if (now.index == 0) main { player.positionMs } > 3_300 else main { player.positionMs } < 300)
        main { app.connect.setSleep(null) }
        // Songs of an album in their order don't blend.
        main { player.load(NowPlaying(ids, 0), 2_500, play = true) }; var last = 0L; until("the second song") { if (now.index == 0) last = player.positionMs; now.index == 1 }; assertTrue("$last", last > 3_200)
        assertNull(app.playbackError.value)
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

    @Test fun aSongThatIsGoneIsSkipped() = runBlocking {
        val skipped = java.util.concurrent.CopyOnWriteArrayList<String>()
        val listening = app.scope.launch { app.skipped.collect { skipped += it } }
        // Once as the first song, and once when mpv goes on to it by itself.
        missing = setOf("0")
        main { player.play(ids) }
        until("the second song") { now.songId == ids[1] && now.playing && player.positionMs > 100 }
        assertEquals(listOf(ids[0]), skipped.toList()); assertNull(app.playbackError.value)
        main { player.stop(); app.clearCache() }
        missing = setOf("1"); skipped.clear()
        main { player.play(ids) }
        until("the third song") { now.songId == ids[2] && now.playing && player.positionMs > 100 }
        assertEquals(listOf(ids[1]), skipped.toList())

        // Everything is gone: it stops, and says why.
        main { player.stop(); app.clearCache() }
        missing = setOf("0", "1", "2"); skipped.clear()
        main { player.play(ids) }
        until("the reason") { app.playbackError.value?.contains("404") == true && !now.playing && !now.loading }
        assertEquals(ids.take(2), skipped.toList())
        listening.cancel()
    }

    @Volatile private var junkyIsDown = false

    @Test fun anotherAddonStepsIn() = runBlocking {
        val junky = main { app.addons.install("${box.url}/junky/manifest.json").also { app.addons.install("${box.url}/crate/manifest.json") } }
        val song = main { app.addons.search(junky, "x").songs.single().also { app.addons.remember(listOf(it)) } }
        for (down in listOf(false, true)) {
            junkyIsDown = down
            main { app.addons.setStandIn(song.id, null); player.play(listOf(song.id)) }
            until("the other addon's") { now.playing && now.songId == song.id && player.positionMs > 100 }
            assertFalse(app.addons.standIn(song.id)!!.startsWith("addon:${junky.key}:")); assertNull(app.playbackError.value)
            main { player.stop(); app.clearCache() }
        }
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
