package app.materialbox.music

import app.materialbox.music.player.Equalizer
import app.materialbox.music.player.Loudness
import app.materialbox.music.player.Sound
import app.materialbox.music.player.findMpv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** What the real mpv makes of the levels and the equalizer, from a recording of its output. */
class SoundTest {
    private val dir = Files.createTempDirectory("mbm").toFile()
    private val recording = File(dir, "out.wav")
    /** Tones: how loud, how high, and for how long. A tone in both channels is as many LUFS as its peak is in dB. */
    private val tones = listOf(Triple(-30.0, 1000, 3.0), Triple(-8.0, 1000, 3.0), Triple(-20.0, 60, 3.0))
    private lateinit var box: FakeTorBox
    private lateinit var app: AppContainer
    private val now get() = app.own.now.value
    private lateinit var ids: List<String>

    private fun tone(db: Double, hz: Int, seconds: Double): ByteArray {
        val n = (RATE * seconds).toInt(); val a = 10.0.pow(db / 20) * 32767
        val b = ByteBuffer.allocate(44 + n * 4).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 4).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(RATE).putInt(RATE * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(n * 4)
        repeat(n) { val v = (a * sin(2 * PI * hz * it / RATE)).toInt().toShort(); b.putShort(v); b.putShort(v) }
        return b.array()
    }

    private fun begin(vararg options: String) {
        val files = tones.map { (db, hz, s) -> tone(db, hz, s) }
        box = FakeTorBox { path, q, ex ->
            when {
                // Every song is an album of its own.
                path.endsWith("/mylist") -> ok("[" + files.indices.joinToString(",") { """{"id":${it + 1},"name":"Ivy Lane - Tone $it","download_type":"torrent","created_at":"2026","cached":true,"files":[{"id":0,"name":"Ivy Lane - Tone $it/01 - Tone $it.wav","size":${files[it].size}}]}""" } + "]")
                path.endsWith("/requestdl") -> ok("\"${box.url}/cdn/${q["torrent_id"]}\"")
                path.startsWith("/cdn/") -> {
                    val file = files[path.substringAfterLast('/').toInt() - 1]
                    val from = ex.requestHeaders.getFirst("Range")?.substringAfter("bytes=")?.substringBefore('-')?.toInt() ?: 0
                    if (from > 0) ex.responseHeaders.add("Content-Range", "bytes $from-${file.size - 1}/${file.size}")
                    (if (from > 0) 206 else 200) to file.copyOfRange(from, file.size)
                }
                else -> no(404, "NOT_FOUND")
            }
        }
        app = AppContainer(dir, Services(box.url, box.url, box.url, box.url, box.url), playerOptions = options.toList()).also { it.saveDesk(DeskPrefs(folder = File(dir, "Music").path)) }
        runBlocking {
            main { app.own.loudness.set(1f); app.signIn("tok"); app.settings.setFindCovers(false); app.settings.setEndless(false) }
            until("the library") { app.library.state.value.songs.size == tones.size }
        }
        ids = tones.indices.map { "torrent:${it + 1}:0" }
    }

    @Before fun check() = assumeTrue("mpv isn't installed", findMpv() != null)
    @After fun end() { if (::app.isInitialized) { app.close(); box.close() }; dir.deleteRecursively() }

    private suspend fun <T> main(block: suspend () -> T): T = withContext(Dispatchers.Main) { block() }
    private suspend fun until(what: String, seconds: Int = 15, check: () -> Boolean) { repeat(seconds * 50) { if (main { check() }) return; delay(20) }; throw AssertionError("Timed out: $what. $now, ${app.playbackError.value}") }

    /** Peaks in dB of the recording of each tone, taken from its middle. */
    private suspend fun record(): List<Double> = tones.mapIndexed { i, (_, _, seconds) ->
        recording.delete()
        main { app.own.play(listOf(ids[i])) }
        until("the end of $i") { now.songId == ids[i] && !now.playing && !now.loading && now.durationMs > 0 && app.own.positionMs >= now.durationMs - 20 }
        main { app.own.stop() }
        until("the recording of $i") { recording.length() >= seconds * RATE * 4 }
        val b = ByteBuffer.wrap(recording.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        var at = 12; while (String(b.array(), at, 4) != "data") at += 8 + b.getInt(at + 4)
        val bits = b.getShort(34).toInt(); val each = bits / 8 * b.getShort(22); at += 8
        // Plain numbers are kind 1, and the longer header names the kind further on.
        val float = b.getShort(20).toInt() == 3 || b.getShort(20).toInt() != 1 && b.getShort(44).toInt() == 3
        val from = (seconds * 0.4 * RATE).toInt(); val to = (seconds * 0.9 * RATE).toInt()
        val sum = (from until to).sumOf { f ->
            val p = at + f * each
            val v = if (float) (if (bits == 64) b.getDouble(p) else b.getFloat(p).toDouble()) else if (bits == 16) b.getShort(p) / 32768.0 else b.getInt(p) / 2147483648.0
            v * v
        }
        20 * log10(sqrt(sum / (to - from) * 2))
    }

    private suspend fun know() = main { tones.forEachIndexed { i, (db) -> app.sound.learn(ids[i], Loudness(db.toFloat(), 10.0.pow(db / 20).toFloat())) } }
    private fun near(what: String, vararg wanted: Double, got: List<Double>) = wanted.forEachIndexed { i, w -> assertEquals("$what, tone $i: $got", w, got[i], 0.4) }

    @Test fun knownSongsPlayEquallyLoud() = runBlocking {
        begin("--ao=pcm", "--ao-pcm-file=$recording"); know()
        // The quiet one is raised by no more than 12 dB.
        near("even", -18.0, -14.0, -14.0, got = record())
    }

    @Test fun withoutEvenVolumeSongsStayAsTheyAre() = runBlocking {
        begin("--ao=pcm", "--ao-pcm-file=$recording"); know()
        main { app.settings.setEvenVolume(false) }; until("off") { app.settings.prefs.value?.evenVolume == false }
        near("as they are", -30.0, -8.0, -20.0, got = record())
    }

    @Test fun theEqualizerWorksOnTopOfIt() = runBlocking {
        begin("--ao=pcm", "--ao-pcm-file=$recording"); know()
        main { app.sound.set(Equalizer(true, listOf(6f, 0f, 0f, -4f, 0f, 0f, 0f))) }
        // Everything is a bit quieter, to make room for the 6 dB of bass.
        val room = Sound.reserve(app.sound.filters()); assertEquals(3.5, room.toDouble(), 0.5)
        near("equalizer", -18.0 - 4 - room, -14.0 - 4 - room, -14.0 + 6 - room, got = record())
    }

    @Test fun aSongIsMeasuredWhileItPlaysAndTheEqualizerCanChange() = runBlocking {
        begin("--ao=null")
        main { app.own.play(listOf(ids[1], ids[0])) }
        until("playing") { now.playing && app.own.positionMs > 300 }
        main { app.sound.set(Equalizer(true, listOf(6f, 0f, 0f, -4f, 0f, 0f, 0f))) }; delay(300)
        main { app.sound.set(Equalizer(true, listOf(3f, 0f, 0f, 0f, 0f, 0f, 0f))) }; delay(200)
        assertTrue(app.sound.level(ids[1]).measure)
        until("the next song") { now.songId == ids[0] && now.playing && app.own.positionMs > 100 }
        until("the end") { !now.playing && !now.loading }
        app.sound.level(ids[1]).let { assertTrue("The first one: $it", it.sure); assertEquals(-14 + 8 - 1.7, it.gain.toDouble(), 0.4) }
        val level = app.sound.level(ids[0])
        assertTrue("$level", level.sure)
        // Raised as far as allowed, and 1.5 dB less for the equalizer.
        assertEquals(12 - 1.7, level.gain.toDouble(), 0.4)
        until("saved") { File(dir, "loudness.json").let { it.exists() && ids[0] in it.readText() } }
    }

    private companion object { const val RATE = 48_000 }
}
