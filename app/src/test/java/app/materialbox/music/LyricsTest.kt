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

    private fun entry(title: String, seconds: Int, words: String, last: Int = 3, artist: String = "Ivy Lane", album: String = "Night Bus") =
        """{"trackName":"$title","artistName":"$artist","albumName":"$album","duration":$seconds,"syncedLyrics":"[00:01.00] $words\n[%02d:%02d.00] $words again","plainLyrics":"$words\n$words again"}""".format(last / 60, last % 60)

    @Test fun asksOnceAndKeepsIt() = runBlocking {
        val asked = ArrayList<Map<String, String>>()
        val f = finder { p, q -> asked += q; if (p == "/get") 200 to entry("Rain", 240, "Rain") else 200 to "[]" }
        assertEquals("Rain", f.find("Ivy Lane feat. Saltwind", "Rain", "Night Bus", 240_400).lyrics!!.lines.first().text)
        assertEquals(mapOf("artist_name" to "Ivy Lane", "track_name" to "Rain", "album_name" to "Night Bus", "duration" to "240"), asked.first())
        val n = asked.size
        f.find("Ivy Lane feat. Saltwind", "Rain", "Night Bus", 240_000); assertEquals(n, asked.size)
    }

    @Test fun picksTheSameRecording() = runBlocking {
        val live = entry("Rain", 310, "Slower words of a live take"); val cover = entry("Rain", 240, "Wrong", artist = "Somebody Else"); val right = entry("Rain (Remastered)", 241, "Right")
        var results = "[$live,$cover,$right]"
        val f = finder { p, _ -> if (p == "/get") 404 to "{}" else 200 to results }
        assertEquals("Right", f.find("Ivy Lane", "Rain (2011 Remaster)", "", 240_000).lyrics!!.lines.first().text)
        results = "[$live,$cover]"
        f.find("Ivy Lane", "Rain", "Another", 240_000).let { assertNull(it.lyrics); assertTrue("Only of another version", it.unsure) }
        results = """[{"trackName":"Rain","artistName":"Ivy Lane","duration":240,"instrumental":true}]"""
        assertTrue(f.find("Ivy Lane", "Rain", "Third", 240_000).lyrics!!.instrumental)
        results = "[$cover]"
        f.find("Ivy Lane", "Rain", "Fourth", 240_000).let { assertNull(it.lyrics); assertFalse("Somebody else's don't count", it.unsure) }
    }

    /** An older song called almost the same, whose words were filed under the new one: they carry on after it ends. */
    @Test fun wordsOfAnotherSongAreLeftOut() = runBlocking {
        val old = "Every single evening over water"; val new = "Nobody told the harbour lights"
        val wrong = entry("Back Again", 193, old, last = 209); val older = entry("Bäck again", 211, old, last = 208); val right = entry("Back Again (feat. Moss)", 193, new, last = 177)
        var everything = "[$wrong,$right]"
        val f = finder { p, q -> if (p == "/get") 200 to wrong else if ("q" in q) 200 to everything else 200 to "[$older,$wrong]" }
        assertEquals("The right ones only turn up in the second search", new, f.find("Ivy Lane", "Back Again", "A", 193_000).lyrics!!.lines.first().text)
        everything = "[$wrong]"
        f.find("Ivy Lane", "Back Again", "B", 193_000).let { assertNull(it.lyrics); assertTrue(it.unsure) }
        everything = "[${entry("Back Again", 193, old, last = 180)},$right]"
        f.find("Ivy Lane", "Back Again", "C", 193_000).let { assertNull("Both could be right, so neither is shown", it.lyrics); assertTrue(it.unsure) }

        // By hand: each text once, the one that fits first, and what was picked stays.
        everything = "[$older,$wrong,$right]"
        val hits = f.search("Ivy Lane Back Again", 193_000)
        assertEquals(listOf(new, old), hits.map { it.lyrics.lines.first().text }); assertEquals(listOf(true, false), hits.map { it.lyrics.timed })
        assertEquals("$new / $new again", hits[0].start)
        f.choose("Ivy Lane", "Back Again", "C", hits[0].lyrics); assertEquals(1, f.changes.value)
        now += 90 * 86_400_000L
        assertEquals(new, f.find("Ivy Lane", "Back Again", "C", 193_000).lyrics!!.lines.first().text)
        f.choose("Ivy Lane", "Back Again", "C", null)
        f.find("Ivy Lane", "Back Again", "C", 193_000).let { assertNull(it.lyrics); assertFalse(it.unsure) }
    }

    @Test fun looksAgainLater() = runBlocking {
        var asked = 0; var code = 404
        val f = finder { p, _ -> if (p == "/get") { asked++; code to "{}" } else 200 to "[]" }
        repeat(2) { assertNull(f.find("A", "B", "C", 0).lyrics) }; assertEquals(1, asked)
        now += 8 * 86_400_000L; f.find("A", "B", "C", 0); assertEquals(2, asked)
        code = 500
        assertTrue(runCatching { f.find("A", "Other", "C", 0) }.exceptionOrNull() is IOException)
        code = 404; f.find("A", "Other", "C", 0); assertEquals("Trouble isn't remembered", 4, asked)
    }
}
