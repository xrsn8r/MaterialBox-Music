package app.materialbox.music

import app.materialbox.music.data.LyricLine
import app.materialbox.music.data.Lyrics
import app.materialbox.music.data.LyricsFinder
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.file.Files

class LyricsTest {
    private var box: FakeTorBox? = null
    private val dir = Files.createTempDirectory("lyrics").toFile()
    private var now = 1_800_000_000_000L
    @After fun stop() { box?.close() }

    private fun finder(answer: (String, Map<String, String>) -> Pair<Int, Any>) = LyricsFinder(OkHttpClient(), dir, FakeTorBox { p, q, _ -> answer(p, q) }.also { box?.close(); box = it }.url) { now }

    @Test fun readsTimedLines() {
        val l = Lyrics.timed("[ar:Someone]\n[00:01.50] First\n[00:03.5][01:00.250]Twice\n[00:05.00]\n[00:06.00] <00:06.00> Word <00:06.40> by  word\n[00:10.00]\n[00:10.10]\n[00:20.00] After a break\n[01:30.00]")!!
        assertEquals(listOf(1_500L to "First", 3_500L to "Twice", 6_000L to "Word by word", 10_000L to "", 20_000L to "After a break", 60_250L to "Twice"), l.lines.map { it.ms to it.text })
        assertTrue(l.timed); assertEquals(-1, l.at(1_000)); assertEquals(0, l.at(1_500)); assertEquals(3, l.at(15_000)); assertEquals(5, l.at(999_999))
    }

    @Test fun showsTheWaitBeforeTheFirstWords() {
        assertEquals(listOf(LyricLine(0, ""), LyricLine(12_000, "Now")), Lyrics.timed("[00:12.00] Now")!!.lines)
        assertEquals("An offset moves the lines earlier", 11_500L, Lyrics.timed("[offset:+500]\n[00:12.00] Now")!!.lines.last().ms)
        assertNull(Lyrics.timed("no times here")); assertNull(Lyrics.timed("[00:01.00]"))
        assertEquals(listOf("a", "", "b"), Lyrics.plain("\n a\n\nb \n\n")!!.lines.map { it.text })
    }

    @Test fun asksOnceAndKeepsIt() = runBlocking {
        val asked = ArrayList<Map<String, String>>()
        val f = finder { p, q -> asked += q; assertEquals("/get", p); 200 to """{"syncedLyrics":"[00:01.00] Rain","plainLyrics":"Rain"}""" }
        assertEquals("Rain", f.find("Ivy Lane feat. Saltwind", "Rain", "Night Bus", 240_400)!!.lines.single().text)
        assertEquals(mapOf("artist_name" to "Ivy Lane", "track_name" to "Rain", "album_name" to "Night Bus", "duration" to "240"), asked.single())
        f.find("Ivy Lane feat. Saltwind", "Rain", "Night Bus", 240_000); assertEquals(1, asked.size)
    }

    @Test fun picksTheSameRecording() = runBlocking {
        val live = """{"trackName":"Rain","artistName":"Ivy Lane","duration":310,"syncedLyrics":"[00:09.00] Live","plainLyrics":"Words"}"""
        val cover = """{"trackName":"Rain","artistName":"Somebody Else","duration":240,"syncedLyrics":"[00:01.00] Wrong"}"""
        val right = """{"trackName":"Rain (Remastered)","artistName":"Ivy Lane","duration":241,"syncedLyrics":"[00:01.00] Right"}"""
        var results = "[$live,$cover,$right]"
        val f = finder { p, q -> if (p == "/get") 404 to "{}" else { assertEquals("Rain", q["track_name"]); 200 to results } }
        assertEquals("Right", f.find("Ivy Lane", "Rain (2011 Remaster)", "", 240_000)!!.lines.single().text)
        results = "[$live,$cover]"
        val words = f.find("Ivy Lane", "Rain", "Another", 240_000)!!
        assertFalse("Times of another version would run off", words.timed); assertEquals("Words", words.lines.single().text)
        results = """[{"trackName":"Rain","artistName":"Ivy Lane","duration":240,"instrumental":true}]"""
        assertTrue(f.find("Ivy Lane", "Rain", "Third", 240_000)!!.instrumental)
    }

    @Test fun looksAgainLater() = runBlocking {
        var asked = 0; var code = 404
        val f = finder { p, _ -> asked++; if (p == "/get") code to "{}" else 200 to "[]" }
        assertNull(f.find("A", "B", "C", 0)); assertNull(f.find("A", "B", "C", 0)); assertEquals(2, asked)
        now += 8 * 86_400_000L; f.find("A", "B", "C", 0); assertEquals(4, asked)
        code = 500
        assertTrue(runCatching { f.find("A", "Other", "C", 0) }.exceptionOrNull() is IOException)
        code = 404; val before = asked; f.find("A", "Other", "C", 0); assertEquals("Trouble isn't remembered", before + 2, asked)
    }
}
