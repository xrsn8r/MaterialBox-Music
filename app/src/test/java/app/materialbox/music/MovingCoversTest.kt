package app.materialbox.music

import app.materialbox.music.data.Clips
import app.materialbox.music.data.FoundClips
import app.materialbox.music.data.MovingCovers
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MovingCoversTest {
    private val video = javaClass.classLoader!!.getResource("clip.mp4")!!.readBytes()
    private val fetched = ArrayList<String>()
    private val list = """
        #EXTM3U
        #EXT-X-I-FRAME-STREAM-INF:AVERAGE-BANDWIDTH=10,CODECS="avc1.64001f",URI="frames.m3u8"

        #EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=783413,VIDEO-RANGE=SDR,CODECS="avc1.64001f",RESOLUTION=436x582
        small.m3u8
        #EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=2500000,VIDEO-RANGE=SDR,CODECS="hvc1.2.20000000.L123.B0",RESOLUTION=1078x1438
        other-format.m3u8
        #EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=2885797,BANDWIDTH=9000000,VIDEO-RANGE=SDR,CODECS="avc1.64001f",RESOLUTION=830x1106
        right.m3u8
        #EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=10125420,VIDEO-RANGE=SDR,CODECS="avc1.640020",RESOLUTION=1080x1440
        huge.m3u8
    """.trimIndent()
    private val pieces = "#EXTM3U\n#EXT-X-MAP:URI=\"v.mp4\",BYTERANGE=\"896@0\"\n#EXTINF:1,\n#EXT-X-BYTERANGE:10@896\nv.mp4\n#EXTINF:1,\nv.mp4\n#EXT-X-ENDLIST\n"
    private val site = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            val path = x.requestURI.path; synchronized(fetched) { fetched += path }
            val body = when (path.substringAfterLast('/')) { "list.m3u8" -> list.toByteArray(); "right.m3u8" -> pieces.toByteArray(); "v.mp4" -> video; else -> null }
            x.sendResponseHeaders(if (body == null) 404 else 200, body?.size?.toLong() ?: -1); body?.let(x.responseBody::write); x.close()
        }
        start()
    }
    private val at = "http://127.0.0.1:${site.address.port}"
    @After fun close() = site.stop(0)

    private val dir = Files.createTempDirectory("moving").toFile()
    private val asked = ArrayList<String>()
    private var clock = 1_000_000_000_000L
    private var answer: (String) -> FoundClips? = { FoundClips("$at/a/list.m3u8", null, "Ivy Lane", it) }
    private fun covers(most: Long = 1_000_000) = MovingCovers(OkHttpClient(), dir, most, { clock }, { it.host == "127.0.0.1" }) { artist, album -> asked += "$artist/$album"; answer(album) }
    private fun MovingCovers.get(album: String, load: Boolean = true, artist: String = "Ivy Lane") = runBlocking { find(artist, album, true) { load } }

    @Test fun picksAVersionEveryPhoneCanPlay() {
        assertEquals("right.m3u8", Clips.pick(list)); assertNull(Clips.pick("<html>"))
        assertEquals("huge.m3u8", Clips.pick(list.lines().takeLast(2).joinToString("\n")))
        assertEquals("v.mp4", Clips.file(pieces))
        assertNull(Clips.file(pieces.replace("1,\nv.mp4\n#EXT-X-END", "1,\nw.mp4\n#EXT-X-END"))); assertNull(Clips.file(pieces + "#EXT-X-KEY:METHOD=AES-128"))
    }

    /** The times the pieces of a video begin at. */
    private fun times(f: File) = RandomAccessFile(f, "r").use { r ->
        val b = ByteArray(r.length().toInt()).also(r::readFully); val text = String(b, Charsets.ISO_8859_1)
        generateSequence(text.indexOf("tfdt")) { i -> text.indexOf("tfdt", i + 1).takeIf { it >= 0 } }.map { i -> r.seek(i + 4L); if (r.readInt() ushr 24 == 1) r.readLong() else r.readInt().toLong() }.toList()
    }

    @Test fun aClipStartsAtItsBeginning() {
        val f = File(dir, "x.mp4").apply { writeBytes(video) }
        val before = times(f); assertTrue(before.size > 1 && before[0] > 0)
        assertTrue(Clips.fromStart(f)); assertEquals(before.map { it - before[0] }, times(f)); assertEquals(video.size.toLong(), f.length())
        assertTrue("Doing it twice changes nothing", Clips.fromStart(f)); assertEquals(0L, times(f)[0])
        for (bad in listOf(ByteArray(0), "<html>not a video</html>".toByteArray(), video.copyOf(video.size / 2))) assertFalse(Clips.fromStart(f.apply { writeBytes(bad) }))
    }

    @Test fun downloadsAClipOnceAndRemembersIt() {
        val c = covers(); assertNull(c.seen("Ivy Lane", "Harbour", true))
        assertNull("Not on mobile data", c.get("Harbour", load = false)); assertTrue(asked.isEmpty())
        val f = c.get("Harbour"); assertNotNull(f); assertEquals(0L, times(f!!)[0]); assertEquals(f, c.seen("Ivy Lane", "Harbour", true))
        assertEquals(listOf("/a/list.m3u8", "/a/right.m3u8", "/a/v.mp4"), fetched)
        assertEquals("After a restart, without a connection", f, covers().get("Harbour", load = false)); assertEquals(1, asked.size); assertEquals(3, fetched.size)
        c.clear(); assertNull(c.seen("Ivy Lane", "Harbour", true)); assertEquals(0L, c.bytes)
    }

    @Test fun mostAlbumsHaveNone() {
        answer = { null }
        val c = covers(); assertNull(c.get("Harbour (Deluxe Edition)")); assertEquals(listOf("Ivy Lane/Harbour (Deluxe Edition)", "Ivy Lane/Harbour"), asked)
        c.get("Harbour (Deluxe Edition)"); covers().get("Harbour (Deluxe Edition)"); assertEquals("Not asked again", 2, asked.size)
        clock += 15L * 24 * 60 * 60 * 1000; c.get("Harbour (Deluxe Edition)"); assertEquals("Until two weeks later", 4, asked.size)
        c.get("Harbour (Ivy's Version)"); assertEquals("Not the first recording's", 5, asked.size)
        assertNull(c.get("", artist = "Ivy Lane")); assertEquals(5, asked.size); assertNull(c.problem.value)
    }

    @Test fun anotherAlbumsClipIsWorseThanNone() {
        answer = { FoundClips("$at/a/list.m3u8", null, "Saltwind", it) }; assertNull(covers().get("Harbour"))
        answer = { FoundClips("$at/a/list.m3u8", null, "Ivy Lane", "Night Bus") }; assertNull(covers().get("Glass Hours")); assertTrue(fetched.isEmpty())
        answer = { FoundClips("https://example.com/list.m3u8") }; assertNull("Only from where these clips are", covers().get("Small Weather")); assertTrue(fetched.isEmpty())
    }

    @Test fun troubleIsSaidOnceAndTriedLater() {
        answer = { throw IOException("Turned off") }
        val c = covers(); c.get("Harbour"); c.get("Night Bus"); assertEquals(1, asked.size); assertEquals("Turned off", c.problem.value)
        answer = { FoundClips("$at/a/list.m3u8") }; clock += 6 * 60 * 1000; assertNotNull(c.get("Harbour")); assertNull(c.problem.value)
    }

    @Test fun theOldestMakeRoom() {
        answer = { FoundClips("$at/$it/list.m3u8") }
        val c = covers(most = video.size * 2L); val a = c.get("A")!!; clock += 5_000; val b = c.get("B")!!; clock += 5_000; c.get("A"); clock += 5_000
        covers(most = video.size * 2L).get("A"); clock += 5_000; val d = c.get("D")!!
        assertTrue(a.exists()); assertFalse(b.exists()); assertTrue(d.exists()); assertEquals(2, dir.list()!!.count { it.endsWith(".mp4") })
    }
}
