package app.materialbox.music

import app.materialbox.music.data.LyricLine
import app.materialbox.music.data.LrcLib
import app.materialbox.music.data.LyricWord
import app.materialbox.music.data.Lyrics
import app.materialbox.music.data.LyricsFinder
import app.materialbox.music.data.Ttml
import app.materialbox.music.data.Unison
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

    private var off = emptySet<String>()
    private fun finder(both: Boolean = false, answer: (String, Map<String, String>) -> Pair<Int, Any>) = FakeTorBox { p, q, _ -> answer(p, q) }.also { box?.close(); box = it }.url.let { url ->
        LyricsFinder(dir, if (both) listOf(LrcLib(OkHttpClient(), url), Unison(OkHttpClient(), "$url/unison")) else listOf(LrcLib(OkHttpClient(), url)), { now }) { off }
    }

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

    @Test fun readsWordTimes() {
        val l = Lyrics.timed("[00:01.00] <00:01.00> By <00:01.40> word  <00:02.00>")!!.lines.single()
        assertEquals("By word", l.text); assertEquals("A time after the last word is its end", listOf(LyricWord(1_000, "By "), LyricWord(1_400, "word", 2_000)), l.words)
        assertEquals(listOf(1_000L..1_400L, 1_400L..2_000L), l.sungAt(9_000))

        val t = Ttml.read("""<?xml version="1.0"?><tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata"><head><metadata><ttm:title>Not a line</ttm:title></metadata></head>
            <body dur="0:30"><div begin="5"><p begin="5.5" end="7.000"><span begin="5.5" end="6">Har</span><span begin="6">bour</span> <span begin="0:06.5">lights &amp;</span> <span begin="6.8">all</span><span ttm:role="x-bg"><span begin="6.9">(ooh)</span></span></p>
            <p begin="00:00:20.250" end="22s">Just a<br/>line</p><p begin="25" end="26"><span ttm:role="x-bg"><span begin="25">(ooh)</span></span></p></div></body></tt>""")!!
        assertEquals("The wait at the start and the pause between are shown, voices in the background aren't", listOf(0L to "", 5_500L to "Harbour lights & all", 7_000L to "", 20_250L to "Just a line"), t.lines.map { it.ms to it.text })
        assertEquals(listOf(LyricWord(5_500, "Har", 6_000), LyricWord(6_000, "bour "), LyricWord(6_500, "lights & "), LyricWord(6_800, "all")), t.lines[1].words)
        assertTrue(t.byWord); assertTrue(t.lines[3].words.isEmpty())
        assertNull(Ttml.read("<!DOCTYPE a [<!ENTITY x SYSTEM \"file:///etc/hosts\">]><tt><body><p begin=\"1\">&x;</p></body></tt>")); assertNull(Ttml.read("not xml"))
        assertEquals(listOf(62_345L, 62_300L, 3_723_000L, null), listOf("1:02.345", "62.3s", "01:02:03", "soon").map(Ttml::ms))
    }

    @Test fun twoSingersAtOnce() {
        val l = Ttml.read("""<tt xmlns:ttm="m"><head><metadata><ttm:agent type="person" xml:id="v1"/><ttm:agent type="person" xml:id="v2"/><ttm:agent type="group" xml:id="v9"/></metadata></head><body>
            <p begin="1" end="2" ttm:agent="v9">All</p><p begin="2" end="9" ttm:agent="v1"><span begin="2" end="3">Hold </span><span begin="7" end="9">on</span></p>
            <p begin="4" end="6" ttm:agent="v2">Over it</p><p begin="15" end="17.1" ttm:agent="v1">Later</p><p begin="17" end="18" ttm:agent="v1">Last</p></body></tt>""")!!
        assertEquals("The pause begins once both are done", listOf("All" to 1_000L, "Hold on" to 2_000L, "Over it" to 4_000L, "" to 9_000L, "Later" to 15_000L, "Last" to 17_000L), l.lines.map { it.text to it.ms })
        assertEquals("Whoever begins is on the left, and so is everyone together", listOf("Over it"), l.lines.filter { it.guest }.map { it.text }); assertTrue(l.duet)
        fun at(ms: Long) = l.singing(ms, 200).map { l.lines[it].text }
        assertEquals(listOf("Hold on"), at(3_000)); assertEquals(listOf("Hold on", "Over it"), at(5_000)); assertEquals(listOf("Hold on", "Over it"), at(8_700))
        assertEquals("A little too long isn't together", listOf("Last"), at(17_050)); assertEquals(emptyList<String>(), at(0))
        assertEquals("Its words keep their time", listOf(2_000L..3_000L, 7_000L..9_000L), l.lines[1].sungAt(l.until(1)))
        assertTrue("Still followed under another line", l.sungAround(8_000))
        assertFalse(Lyrics.timed("[00:01.00] One\n[00:02.00] Two")!!.duet)
    }

    @Test fun wordsWithoutAnEnd() {
        fun line(vararg w: LyricWord) = LyricLine(w[0].ms, w.joinToString("") { it.text }, w.toList())
        assertEquals("Until the next, but not through a long pause", listOf(0L..500L, 500L..1_700L, 5_000L..5_450L), line(LyricWord(0, "a "), LyricWord(500, "b "), LyricWord(5_000, "light")).sungAt(9_000))
        assertEquals("Never into the next line", listOf(0L..200L), line(LyricWord(0, "forever")).sungAt(200))
        assertEquals("One after the other, even when they overlap", listOf(0L..300L, 300L..300L, 300L..900L), line(LyricWord(0, "a ", 800), LyricWord(300, "b ", 700), LyricWord(250, "c", 900)).sungAt(1_000))
    }

    /** Earlier versions kept lyrics without the ends of the words. */
    @Test fun keptWordsAreLookedUpOnceMore() = runBlocking {
        var up = true; var asked = 0
        val f = finder(both = true) { p, _ -> asked++; when { !up -> 500 to "no"; p.startsWith("/unison/") -> 200 to """{"success":true,"data":[${unison("Rain", 240, "Nobody told the harbour lights").replace("begin='1.0'", "begin='1.0' end='1.1'")}]}"""; else -> 404 to "{}" } }
        suspend fun ends() = f.find("Ivy Lane", "Rain", "A", 240_000).lyrics!!.lines.first { it.words.isNotEmpty() }.words.first().end
        assertEquals(1_100L, ends())
        val file = dir.listFiles()!!.single(); val old = file.readText().replace("\"rules\":4", "\"rules\":3").replace(",\"end\":1100", ""); assertTrue(old != file.readText()); file.writeText(old)
        up = false; assertNull("Without a connection they're still shown", ends())
        up = true; assertEquals(1_100L, ends()); val n = asked; ends(); assertEquals("Only once", n, asked)
        // Those that only have times for lines have nothing to gain.
        file.writeText("""{"lyrics":{"lines":[{"ms":1000,"text":"Rain"}],"timed":true},"at":1,"rules":3}"""); f.find("Ivy Lane", "Rain", "A", 240_000); assertEquals(n, asked)
    }

    private fun unison(title: String, seconds: Int, words: String, last: Int = 3, score: Int = 1) =
        """{"id":7,"song":"$title","artist":"Ivy Lane","album":"","format":"ttml","syncType":"richsync","effectiveScore":$score,"matchScore":0.9,"lyrics":"<tt><body dur='0:$seconds.4'><p begin='1' end='2'>${words.split(" ").withIndex().joinToString(" ") { (i, w) -> "<span begin='1.$i'>$w</span>" }}</p><p begin='$last' end='${last + 1}'>$words again</p></body></tt>"}"""

    @Test fun asksSeveralCollections() = runBlocking {
        var lrc = 200 to "[${entry("Rain", 240, "Nobody told the harbour lights")}]"; var uni = 200 to """{"success":true,"data":[${unison("Rain", 241, "Nobody told the harbour lights")}]}"""
        val asked = ArrayList<String>()
        val f = finder(both = true) { p, _ -> asked += p; when { p == "/get" -> 404 to "{}"; p.startsWith("/unison/") -> uni; else -> lrc } }
        suspend fun of(album: String) = f.find("Ivy Lane", "Rain", album, 240_000)
        of("A").lyrics!!.let { assertEquals("The one that follows every word wins", "Unison", it.source); assertTrue(it.byWord) }

        uni = 200 to """{"success":true,"data":[${unison("Rain", 240, "Every single evening over water")}]}"""
        of("B").let { assertNull("They disagree", it.lyrics); assertTrue(it.unsure) }
        uni = 200 to """{"success":true,"data":[${unison("Rain", 240, "Every single evening over water", score = -2)}]}"""
        assertEquals("Voted down, so it doesn't count", "LRCLIB", of("C").lyrics!!.source)
        uni = 404 to "{}"
        assertEquals("LRCLIB", of("D").lyrics!!.source)

        // One that's down doesn't take the other with it, but what it might have had is asked for again.
        uni = 500 to "{}"; assertEquals("LRCLIB", of("E").lyrics!!.source)
        lrc = 200 to "[]"; assertNull(of("F").lyrics)
        uni = 200 to """{"success":true,"data":[${unison("Rain", 240, "Nobody told the harbour lights")}]}"""; assertEquals("Unison", of("F").lyrics!!.source)
        lrc = 500 to "{}"; uni = 500 to "{}"; assertTrue(runCatching { of("G") }.exceptionOrNull() is IOException)

        off = setOf("Unison"); asked.clear(); lrc = 200 to "[]"
        assertNull(of("H").lyrics); assertFalse(asked.any { "unison" in it })
        off = emptySet(); uni = 200 to """{"success":true,"data":[${unison("Rain", 240, "Nobody told the harbour lights")}]}"""
        assertEquals("Turned on later, it's asked after all", "Unison", of("H").lyrics!!.source)
        off = setOf("Unison", "LRCLIB"); assertNull(of("I").lyrics)
    }

    @Test fun searchesSeveralCollections() = runBlocking {
        val f = finder(both = true) { p, _ -> when {
            p == "/unison/lyrics/7" -> 200 to """{"success":true,"data":${unison("Rain", 240, "Nobody told the harbour lights")}}"""
            p.startsWith("/unison/") -> 200 to """{"success":true,"data":[{"id":7,"song":"Rain","artist":"Ivy Lane","duration":240,"format":"ttml","matchScore":0.9},{"id":8,"song":"Something","artist":"Else","matchScore":0.2}]}"""
            else -> 200 to "[${entry("Rain", 240, "Nobody told the harbour lights")},${entry("Rain (Live)", 300, "Every single evening over water")}]"
        } }
        val hits = f.search("Ivy Lane Rain", 240_000)
        assertEquals(listOf("Unison", "LRCLIB"), hits.map { it.lyrics.source }); assertTrue(hits.first().lyrics.byWord)
    }
}
