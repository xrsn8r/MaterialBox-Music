package app.materialbox.music

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.materialbox.music.data.LyricLine
import app.materialbox.music.data.LyricWord
import app.materialbox.music.data.Lyrics
import app.materialbox.music.ui.RESTING
import app.materialbox.music.ui.SungText
import app.materialbox.music.ui.Sweep
import app.materialbox.music.ui.follow
import app.materialbox.music.ui.sung
import java.io.File
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The light that glides over the words, drawn picture by picture. */
class LyricsSweepTest {
    private val line = LyricLine(1_000, "And the rain came down on the depot", listOf(
        LyricWord(1_000, "And ", 1_200), LyricWord(1_200, "the ", 1_350), LyricWord(1_350, "rain ", 2_800), LyricWord(3_100, "came ", 3_400),
        LyricWord(3_400, "down ", 3_900), LyricWord(3_900, "on ", 4_050), LyricWord(4_050, "the ", 4_200), LyricWord(4_200, "de", 4_500), LyricWord(4_500, "pot", 5_600),
    ))
    private val until = 6_500L

    private class Shown(val scene: ImageComposeScene, val at: androidx.compose.runtime.MutableFloatState, val light: androidx.compose.runtime.MutableFloatState, val text: SungText)
    private fun show(line: LyricLine, width: Int = 400): Shown {
        val at = mutableFloatStateOf(0f); val light = mutableFloatStateOf(1f); val text = SungText()
        val scene = ImageComposeScene(width * 2, 240, Density(2f)) {
            MaterialTheme { Box(Modifier.fillMaxSize().background(Color(0xFF101014)).padding(24.dp)) {
                Text(line.text, Modifier.sung(line, until, text, Color(0xFFE8D8C8), { light.floatValue }, { at.floatValue }), color = Color.White, style = MaterialTheme.typography.headlineMedium.copy(fontSize = 28.sp, lineHeight = 36.sp, textDirection = TextDirection.Content), onTextLayout = { text.layout = it })
            } }
        }
        repeat(3) { scene.render(it * 16_000_000L) }
        return Shown(scene, at, light, text)
    }
    private var frame = 10L
    private fun Shown.shoot(ms: Float, brightness: Float = 1f): Image { at.floatValue = ms; light.floatValue = brightness; scene.render(frame++ * 16_000_000L); return scene.render(frame++ * 16_000_000L) }

    /** The brightest spot of each part of a row, from left to right, 0 to 1. */
    private fun Image.row(text: TextLayoutResult, row: Int, parts: Int = 12): List<Float> {
        val b = Bitmap.makeFromImage(this); val top = 48 + text.getLineTop(row).toInt(); val bottom = 48 + text.getLineBottom(row).toInt(); val right = 48 + text.getLineRight(row).toInt()
        return (0 until parts).map { p -> var most = 0; for (x in 48 + (right - 48) * p / parts until 48 + (right - 48) * (p + 1) / parts) for (y in top until bottom) most = maxOf(most, b.getColor(x, y) and 0xFF); most / 255f }
    }

    @Test fun theLightGlidesThroughEachWord() {
        val s = show(line); val text = s.text.layout!!
        assertEquals("It has two rows, so both are tested", 2, text.lineCount)
        val pictures = listOf(900f, 1_100f, 1_700f, 2_300f, 2_950f, 3_600f, 4_100f, 4_900f, 5_500f, 6_300f).map { it to s.shoot(it) }
        val shots = System.getenv("MB_SHOTS")
        if (shots != null) pictures.forEach { (ms, p) -> File(shots, "sung-${"%04d".format(ms.toInt())}.png").writeBytes(p.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        val by = pictures.toMap()
        assertTrue("Not sung yet: ${by.getValue(900f).row(text, 0)}", (by.getValue(900f).row(text, 0) + by.getValue(900f).row(text, 1)).all { it in 0.4f..0.55f })
        by.getValue(2_300f).row(text, 0).let { r -> assertTrue("Half of it: $r", r.first() > 0.95f && r.last() < 0.55f && r.count { it in 0.55f..0.95f } <= 4) }
        assertTrue("The second row waits", by.getValue(2_300f).row(text, 1).all { it < 0.55f })
        by.getValue(4_900f).let { assertTrue("The first row is done", it.row(text, 0).all { v -> v > 0.95f }); assertTrue(it.row(text, 1).last() < 0.95f) }
        assertTrue("All of it", (by.getValue(6_300f).row(text, 0) + by.getValue(6_300f).row(text, 1)).all { it > 0.95f })
        // On its way in and out, a line that isn't sung looks like any other.
        val resting = s.shoot(900f, RESTING).row(text, 0); val coming = s.shoot(900f, RESTING + 0.02f).row(text, 0)
        assertTrue("$resting $coming", resting.zip(coming).all { (a, b) -> b in a * 0.93f..a * 1.07f })
        s.scene.close()
    }

    @Test fun nothingJumps() {
        for (l in listOf(line, line.copy(words = line.words.map { it.copy(end = null) }), line.copy(words = line.words.map { it.copy(end = it.ms + 5_000) }))) {
            val s = show(l); val text = s.text.layout!!; val sweep = Sweep.of(l, until, text, 28f); s.scene.close()
            assertEquals(null, sweep.piece(999f)); assertEquals(0f, sweep.glow(999f), 0f)
            var x = -28f; var row = 0; var glow = 0f; var most = 0f
            for (ms in 1_000..7_500) {
                val p = sweep.piece(ms.toFloat())!!; val now = sweep.x(p, ms.toFloat()); val g = sweep.glow(ms.toFloat())
                if (p.row != row) { assertEquals("It left the row behind", text.getLineRight(row) + 28f, x, 1.5f); row = p.row; x = text.getLineLeft(row) - 28f }
                assertTrue("$ms: from $x to $now", now >= x - 0.01f && now - x < 1.5f); assertTrue("$ms: glow from $glow to $g", abs(g - glow) < 0.02f)
                x = now; glow = g; most = maxOf(most, g)
            }
            assertEquals("Across all of it", text.getLineRight(1) + 28f, x, 0.5f); assertEquals("The glow is gone", 0f, glow, 0f); assertTrue("$most", most in 0.5f..1f)
        }
        // A long note glows more than short words.
        val s = show(line); val sweep = Sweep.of(line, until, s.text.layout!!, 28f); s.scene.close()
        assertTrue(sweep.glow(2_075f) > 0.95f); assertTrue(sweep.glow(3_390f) < 0.6f); assertTrue("Rests in a pause", sweep.glow(3_080f) < 0.35f)
    }

    /** The player's position comes in uneven steps, but what's seen moves evenly, and stays with the music. */
    @Test fun itMovesEvenly() = runBlocking {
        val words = Lyrics(listOf(line, LyricLine(until, "Last train")), timed = true); val at = mutableFloatStateOf(0f)
        val random = Random(3); var real = 1_000.0; var jitter = 0L; var asked = 0
        val clock = BroadcastFrameClock()
        val job = launch(clock) { follow(words, at) { asked++; (real + jitter).toLong() } }
        suspend fun frame(ms: Double, now: Long) { real += ms; jitter = random.nextLong(-25, 25); yield(); clock.sendFrame(now); yield() }
        var now = 1_000_000_000L; val steps = ArrayList<Float>()
        repeat(120) { now += 16_666_667; val before = at.floatValue; frame(16.667, now); if (it > 2) steps += at.floatValue - before }
        assertTrue("$steps", steps.all { it in 10f..24f }); assertEquals(real, at.floatValue.toDouble(), 25.0)
        // On a screen with 120 pictures a second it moves with every other one.
        val moved = (1..120).count { now += 8_333_333; val before = at.floatValue; frame(8.333, now); at.floatValue != before }; assertTrue("$moved", moved in 55..65)
        // Someone jumps to another place in the line.
        real = 2_000.0; repeat(3) { now += 16_666_667; frame(16.667, now) }; assertEquals(real, at.floatValue.toDouble(), 40.0)
        // Nothing to draw in the pause before the next line, so it rests.
        assertTrue(words.sungAround(900) && words.sungAround(5_600) && !words.sungAround(6_350) && !words.sungAround(8_000) && !words.sungAround(300))
        job.cancel()
    }

    @Test fun scriptsFromTheRight() {
        val words = listOf("שלום ", "לכל ", "העולם"); val l = LyricLine(0, words.joinToString(""), words.mapIndexed { i, w -> LyricWord(i * 500L, w, i * 500L + 500) })
        val s = show(l); val text = s.text.layout!!; val sweep = Sweep.of(l, until, text, 28f); s.scene.close()
        val at = (0..1_500 step 50).map { sweep.x(sweep.piece(it.toFloat())!!, it.toFloat()) }
        assertEquals("It goes left: $at", at.sortedDescending(), at); assertTrue(at.first() > text.getLineRight(0) && at.last() < text.getLineLeft(0))
    }
}
