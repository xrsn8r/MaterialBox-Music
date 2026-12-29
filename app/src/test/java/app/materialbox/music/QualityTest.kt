package app.materialbox.music

import app.materialbox.music.data.AddonException
import app.materialbox.music.data.AddonOption
import app.materialbox.music.data.AddonStream
import app.materialbox.music.data.Addons
import app.materialbox.music.data.Begun
import app.materialbox.music.data.Quality
import app.materialbox.music.data.Settings
import app.materialbox.music.data.Quality.LOSSLESS
import app.materialbox.music.data.Quality.LOW
import app.materialbox.music.data.Quality.MEDIUM
import app.materialbox.music.data.Song
import app.materialbox.music.player.FileSound
import app.materialbox.music.ui.ClipGlow
import app.materialbox.music.ui.Pixels
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QualityTest {
    private fun file(name: String, kbps: Int? = null, rare: Boolean = false) = AddonStream(name, emptyMap(), Long.MAX_VALUE, name, name.startsWith("flac") || name.startsWith("alac"), kbps, rare)
    private fun Quality.of(vararg f: AddonStream) = order(f.toList()).map { it.url }

    @Test fun picksTheClosestFile() {
        val all = arrayOf(file("alac", rare = true), file("flac-hires", 2800), file("flac", 900), file("mp3-320", 320), file("aac-256", 256), file("mp3-128", 128), file("opus-64", 64), file("mp3-unknown"))
        assertEquals(listOf("flac-hires", "flac", "mp3-320", "aac-256", "mp3-128", "opus-64", "mp3-unknown", "alac"), LOSSLESS.of(*all))
        assertEquals(listOf("mp3-320", "aac-256", "mp3-128", "opus-64", "mp3-unknown", "flac", "flac-hires", "alac"), MEDIUM.of(*all))
        assertEquals(listOf("mp3-128", "opus-64", "aac-256", "mp3-320", "mp3-unknown", "flac", "flac-hires", "alac"), LOW.of(*all))
        assertEquals("Lossless comes first, also when it's listed last", listOf("flac", "mp3"), LOSSLESS.of(file("mp3", 320), file("flac")))
        assertEquals("Nothing else there", listOf("flac"), LOW.of(file("flac")))
    }

    @Test fun usesTheAddonsOwnNames() {
        assertEquals(listOf("LOW", "HIGH", "LOSSLESS"), Quality.entries.map { it.ask(emptyList()) })
        val own = listOf(AddonOption("27", "Hi-Res (24-bit FLAC)"), AddonOption("6", "CD (16-bit FLAC)"), AddonOption("5", "MP3 (320 kbps)"), AddonOption("1", "Data saver (96 kbps)"))
        assertEquals(listOf("1", "5", "27"), Quality.entries.map { it.ask(own) })
        assertEquals(listOf("b", "b", "a"), Quality.entries.map { it.ask(listOf(AddonOption("a"), AddonOption("b"))) })
    }

    @Test fun asksOlderAddonsAndStaysWithOneFile() = runBlocking {
        var settings = ""; var knows = true; val asked = ArrayList<String?>(); val dir = Files.createTempDirectory("quality").toFile()
        val box = FakeTorBox { path, q, _ -> when {
            path == "/manifest.json" -> 200 to """{"name":"Shelf","resources":["search","stream"]$settings}"""
            path == "/search" -> 200 to """{"tracks":[{"id":"1","title":"Rain"}]}"""
            else -> { asked += q["quality"]; if (!knows && q["quality"] != null) 400 to "" else 200 to """{"url":"https://cdn.example/${q["quality"]}"}""" }
        } }
        fun addons() = Addons(OkHttpClient(), dir, CoroutineScope(Dispatchers.IO))
        val a = addons(); val shelf = a.install("${box.url}/manifest.json"); val song = a.search(shelf, "x").songs.single(); a.remember(listOf(song))
        assertEquals("https://cdn.example/LOW", a.streams(song.id, LOW).single().url)
        val high = a.streams(song.id, MEDIUM).single(); assertEquals("https://cdn.example/HIGH", high.url)
        a.streams(song.id, LOW); assertEquals("Each is asked for once", listOf<String?>("LOW", "HIGH"), asked)
        assertEquals("The file it began with, whatever is chosen now", "https://cdn.example/HIGH", a.streams(song.id, LOW, fresh = true, only = high.what).single().url)
        a.setSavedAs(song.id, Begun(song.id, high.what)); assertEquals(Begun(song.id, "quality=HIGH"), a.savedAs(song.id))
        knows = false; asked.clear()
        val plain = a.streams(song.id, LOW, fresh = true).single(); assertEquals(listOf("LOW", null), asked); assertEquals("https://cdn.example/null", plain.url)
        asked.clear(); a.streams(song.id, LOSSLESS, fresh = true, only = plain.what); assertEquals(listOf<String?>(null), asked)
        // Its own names, also for an addon that was added before the app read them.
        knows = true; settings = ""","settings":[{"key":"quality","type":"select","options":[{"value":"max","label":"Best"},{"value":"tiny","label":"96 kbps"}]}]"""
        val list = java.io.File(dir, "addons.json"); list.writeText(list.readText().replace(Regex(""","qualities":\[]"""), ""))
        val later = addons(); later.load(); assertNull(later.installed.value.single().qualities)
        assertEquals("https://cdn.example/tiny", later.streams(song.id, LOW).single().url); assertEquals(2, later.installed.value.single().qualities!!.size)
        box.close(); dir.deleteRecursively(); Unit
    }

    /** An addon can have a smaller file at hand and give that, although it has a better one under another name. */
    @Test fun looksForTheLosslessOne() = runBlocking {
        var asked = ArrayList<String>(); val dir = Files.createTempDirectory("better").toFile(); var time = 1_000_000_000L
        var small = mapOf("max" to "aac/320kbps", "lossless" to "aac/320kbps", "hires" to "flac/Hi-Res")
        val options = listOf("max", "lossless", "hires", "high").joinToString(",") { """{"value":"$it"}""" }
        val box = FakeTorBox { path, q, _ -> val who = path.split("/")[1]; when {
            path.endsWith("/manifest.json") -> 200 to """{"name":"$who","resources":["search","stream"],"settings":[{"key":"quality","type":"select","options":[$options]}]}"""
            path.endsWith("/search") -> 200 to """{"tracks":[{"id":"1","title":"Rain","artist":"Ivy Lane","album":"Night Bus","duration":200}]}"""
            else -> { val quality = q["quality"]!!; asked += "$who $quality"
                val (codec, says) = (if (who == "crate") "flac/16bit" else small[quality] ?: "mp3/320kbps").split("/")
                200 to """{"url":"https://cdn.example/$who/$codec","codec":"$codec","quality":"$says"}""" }
        } }
        val a = Addons(OkHttpClient(), dir, CoroutineScope(Dispatchers.IO), now = { time })
        val shelf = a.install("${box.url}/shelf/manifest.json"); val song = a.search(shelf, "x").songs.single(); a.remember(listOf(song))
        val file = a.streams(song.id, LOSSLESS).single()
        assertTrue(file.lossless); assertEquals("https://cdn.example/shelf/flac", file.url); assertEquals("quality=hires#flac/Hi-Res", file.what)
        assertEquals(listOf("shelf max", "shelf lossless", "shelf hires"), asked)
        a.streams(song.id, LOSSLESS); a.streams(song.id, LOSSLESS, only = file.what); assertEquals("Remembered", 3, asked.size)
        // A smaller quality is only asked for once.
        asked.clear(); val less = a.streams(song.id, MEDIUM).single(); assertTrue(less.lossy); assertEquals(320, less.kbps); assertEquals(listOf("shelf high"), asked)
        // Halfway through a song, another file would sound like a jump or noise.
        small = small + ("hires" to "aac/320kbps")
        val e = runCatching { a.streams(song.id, LOSSLESS, fresh = true, only = file.what) }.exceptionOrNull(); assertTrue(e is AddonException && e.broken)
        // Only small files here: the other addon has the same song in full.
        time += 48 * 3_600_000L; asked.clear()
        assertEquals("Nobody else to ask", song.id, a.copy(song.id, LOSSLESS))
        a.install("${box.url}/crate/manifest.json"); val better = a.copy(song.id, LOSSLESS)
        assertTrue(better != song.id); assertTrue(a.streams(better, LOSSLESS).single().lossless)
        asked.clear(); assertEquals("It stays with that one", better, a.copy(song.id, LOSSLESS)); assertEquals(emptyList<String>(), asked)
        assertEquals("Turned down, nothing is compared", 0, asked.size)
        box.close(); dir.deleteRecursively(); Unit
    }

    @Test fun saysHowGoodAFileIs() {
        fun song(id: String, format: String, size: Long) = Song(id, "Rain", null, "a", "A", null, null, format, size)
        val mp3 = song("torrent:1:1", "MP3", 8_000_000)
        assertEquals("320 kbps", FileSound.of(mp3, 200_000, null)!!.label); assertEquals(2, FileSound.of(mp3, 200_000, null)!!.level)
        assertEquals("What was decoded counts", "Hi-Res lossless", FileSound.of(mp3, 200_000, FileSound("FLAC", true, hiRes = true))!!.label)
        assertEquals("The size fills the gap", 320, FileSound.of(mp3, 200_000, FileSound("MP3", false))!!.kbps)
        assertEquals("Lossless", FileSound.of(song("torrent:1:2", "FLAC", 1), 0, null)!!.label)
        val lent = song("addon:x:1", "FLAC", 8_000_000)
        assertNull("An addon's word isn't enough", FileSound.of(lent, 200_000, null)); assertEquals("AAC", FileSound.of(lent, 200_000, FileSound("AAC", false))!!.label)
        assertEquals("Lossless, bit-perfect", FileSound("FLAC", true, exact = true).label)
        assertEquals(245, FileSound.near(245)); assertEquals(1, FileSound("MP3", false, kbps = 128).level); assertNull(FileSound("MP3", false).level)
    }

    @Test fun aMovingCoverCarriesOnBelow() {
        // Red above, blue below.
        val frame = Pixels(IntArray(48 * 64) { if (it / 48 < 48) 0xFFFF0000.toInt() else 0xFF0000FF.toInt() }, 48, 64)
        val all = ClipGlow.spread(frame, 64, 108)
        fun red(y: Int): Int = (all[y * 48 + 24] shr 16) and 0xFF
        fun blue(y: Int): Int = all[y * 48 + 24] and 0xFF
        assertEquals(48 * 108, all.size); assertTrue(red(10) > 250); assertTrue("The same colour on both sides of its end", blue(62) > 240 && blue(66) > 240)
        assertTrue("Mirrored", red(100) > 200 && blue(100) < 60)
        assertEquals(0xFF804000.toInt(), ClipGlow.between(0xFF000000.toInt(), 0xFFFF8000.toInt(), 0.5f))
    }

    @Test fun eachDeviceKeepsItsOwnQuality() = assertEquals(emptyList<String>(), Settings.shared.filter { "quality" in it || it == "bit_perfect" })
}
