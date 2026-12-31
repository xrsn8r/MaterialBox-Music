package app.materialbox.music.ui

import kotlin.math.roundToInt
import kotlin.math.hypot
import kotlin.math.PI
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import app.materialbox.common.LocalPowerSave
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.toArgb
import coil3.compose.LocalPlatformContext
import com.materialkolor.hct.Hct
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What draws the next picture of an endless movement. Compose's own way stands still in tests. */
internal val LocalFrames = staticCompositionLocalOf<suspend ((Long) -> Unit) -> Unit> { { onFrame -> withInfiniteAnimationFrameNanos(onFrame) } }

/**
 * A clock that gets going and comes to rest slowly, in seconds, and starts over at [wrap]. It stands still in battery
 * saver, and for someone who turned animations off. It ticks about 15 times a second, which is enough for something
 * soft that moves by a pixel or so each time. Read it only while drawing.
 */
@Composable
private fun rememberDrift(on: Boolean, wrap: Float): State<Float> {
    val at = remember { mutableFloatStateOf(0f) }; val speed = remember { mutableFloatStateOf(0f) }
    val runs = on && !LocalPowerSave.current; val frame = LocalFrames.current
    LaunchedEffect(runs, wrap) {
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        var before = 0L
        while (runs || speed.floatValue > 0f) {
            frame { t ->
                val seconds = if (before == 0L) 0f else ((t - before) / 1e9f).coerceAtMost(0.1f); before = t
                speed.floatValue = eased(speed.floatValue, runs, seconds)
                at.floatValue = (at.floatValue + speed.floatValue * seconds) % wrap
            }
            delay(55)
        }
    }
    return at
}

/** Pure: how fast it goes [seconds] later. 1 is full speed. */
internal fun eased(speed: Float, on: Boolean, seconds: Float) = if (on) (speed + seconds / 0.9f).coerceAtMost(1f) else (speed - seconds / 1.4f).coerceAtLeast(0f)

/** The colours of a cover that stand out, as dark as white text on them needs. */
internal object BlobColors {
    const val COUNT = 6
    private val known = ConcurrentHashMap<String, List<Color>>()
    fun known(cover: String?) = cover?.let(known::get)

    suspend fun of(load: suspend (String, Int) -> Pixels?, cover: String): List<Color>? =
        known(cover) ?: load(cover, 96)?.let { p -> withContext(Dispatchers.Default) { of(p) } }?.also { known[cover] = it }

    /** Pure. The liveliest first; colours that are nearly the same count once. */
    fun of(art: Pixels): List<Color>? {
        // Pixels that are alike, averaged. The usual quantizer blends something small and bright into what's around it.
        val groups = HashMap<Int, IntArray>(); var solid = 0
        for (c in art.argb) if (c ushr 24 == 0xFF) {
            solid++
            val r = c shr 16 and 255; val g = c shr 8 and 255; val b = c and 255
            groups.getOrPut((r shr 5 shl 6) or (g shr 5 shl 3) or (b shr 5)) { IntArray(4) }.let { it[0]++; it[1] += r; it[2] += g; it[3] += b }
        }
        if (solid == 0) return null
        // A few stray pixels don't count.
        val found = groups.values.filter { it[0] * 250 >= solid }.ifEmpty { groups.values }
            .map { (n, r, g, b) -> Hct.fromInt((0xFF shl 24) or (r / n shl 16) or (g / n shl 8) or (b / n)) to n }
            .sortedByDescending { (c, n) -> (c.chroma + 6) * n.toDouble().pow(0.45) * if (c.tone < 8) 0.3 else 1.0 }.map { it.first }
        val picked = ArrayList<Hct>()
        for (c in found) if (picked.size < COUNT && picked.none { near(it, c) }) picked += c
        return full(picked)
    }

    /** For a song without a cover. */
    fun of(seed: Int): List<Color> = Hct.fromInt(seed).let { c -> full(listOf(c, Hct.from(c.hue + 40, c.chroma, c.tone), Hct.from(c.hue - 40, c.chroma, c.tone))) }

    private fun near(a: Hct, b: Hct): Boolean {
        val hue = abs(a.hue - b.hue).let { min(it, 360 - it) }
        return if (min(a.chroma, b.chroma) < 12) abs(a.chroma - b.chroma) < 12 && abs(a.tone - b.tone) < 14 else hue < 18
    }

    /** With too few colours, they come back a little lighter or darker. */
    private fun full(picked: List<Hct>) = List(COUNT) { i -> val c = picked[i % picked.size]; dark(c, if (i < picked.size) 0.0 else if (i % 2 == 0) 7.0 else -9.0) }

    private fun dark(c: Hct, by: Double): Color {
        // Dark yellow looks like mud, dark orange doesn't.
        val hue = if (c.chroma > 16 && c.hue in 72.0..112.0) 62.0 else c.hue
        val tone = if (c.chroma < 12) c.tone.coerceIn(16.0, 40.0) else c.tone.coerceIn(30.0, BRIGHTEST)
        return Color(Hct.from(hue, c.chroma * 1.15, (tone + by).coerceIn(12.0, BRIGHTEST)).toInt())
    }
    /** White on this can be read at any size. */
    private const val BRIGHTEST = 46.0
}

/** Where a blob is around its place, how large it is and how it moves: across, down, and how quickly. All in parts of the page's width, or of its height for [y] and [down]. */
private class Blob(val x: Float, val y: Float, val size: Float, val across: Float, val down: Float, val pace: Float, val start: Float)
private val BLOBS = listOf(
    Blob(0.50f, 0.90f, 0.62f, 0.30f, 0.07f, 0.21f, 0f), Blob(0.12f, 0.66f, 0.46f, 0.22f, 0.12f, 0.27f, 1.7f), Blob(0.92f, 0.58f, 0.44f, 0.24f, 0.14f, 0.24f, 3.1f),
    Blob(0.20f, 0.10f, 0.52f, 0.26f, 0.10f, 0.23f, 4.4f), Blob(0.78f, 0.22f, 0.50f, 0.26f, 0.13f, 0.30f, 5.6f), Blob(0.48f, 0.37f, 0.36f, 0.34f, 0.12f, 0.36f, 2.5f),
)

/** How quickly they drift. At 1 the slowest takes half a minute to come back to where it was. */
private const val PACE = 0.25f

/** The background of the Tidal style: soft blobs in the cover's colours that drift over and past each other, very slowly, while music plays. */
@Composable
internal fun BlobBackdrop(cover: String?, seed: Int, playing: Boolean) {
    val context = LocalPlatformContext.current
    val found by produceState(BlobColors.known(cover), cover) { value = BlobColors.known(cover) ?: cover?.let { c -> BlobColors.of({ u, s -> loadPixels(context, u, s) }, c) } }
    val colors = found ?: remember(seed) { BlobColors.of(seed) }
    // They change where they are, one cover's into the next one's.
    val shown = colors.map { animateColorAsState(it, tween(1_400), label = "blob") }
    val page by animateColorAsState(remember(colors) { Hct.fromInt(colors[0].toArgb()).let { Color(Hct.from(it.hue, min(it.chroma, 22.0), 7.0).toInt()) } }, tween(1_400), label = "page")
    val at = rememberDrift(playing, 144_000f)
    Box(Modifier.fillMaxSize().drawBehind {
        drawRect(page)
        val t = at.value * PACE; val unit = min(size.width, size.height * 0.62f)
        // From the back to the front, the liveliest colour last.
        for (i in BLOBS.indices.reversed()) {
            val b = BLOBS[i]; val a = t * b.pace + b.start
            val center = Offset((b.x + b.across * sin(a)) * size.width, (b.y + b.down * cos(a * 1.31f + b.start)) * size.height)
            val r = unit * b.size * (1f + 0.1f * sin(a * 1.7f)); val c = shown[i].value
            // Never quite round, and always turning a little.
            withTransform({ rotate(a * 40f, center); scale(1.16f + 0.1f * sin(a * 1.3f), 0.92f, center) }) {
                drawCircle(Brush.radialGradient(0f to c, 0.42f to c.copy(alpha = 0.94f), 0.7f to c.copy(alpha = 0.5f), 0.88f to c.copy(alpha = 0.13f), 1f to c.copy(alpha = 0f), center = center, radius = r), r, center)
            }
        }
        // Calmer behind the buttons.
        drawRect(Brush.verticalGradient(0.55f to Night.copy(alpha = 0f), 1f to Night.copy(alpha = 0.5f)))
    })
}

/**
 * The blurred cover as a few soft patches of colour that turn and drift over each other, so slowly that you notice it only
 * when you look again. It fills the page wherever they are.
 */
@Composable
internal fun DriftingArt(art: ImageBitmap, playing: Boolean, modifier: Modifier, filter: ColorFilter) {
    val at = rememberDrift(playing, 144_000f)
    Box(modifier.fillMaxSize().clipToBounds().drawBehind {
        // Every pace fits the wrap a whole number of times, so nothing jumps.
        val t = at.value * TAU / 144_000f; val long = hypot(size.width, size.height)
        fun picture(turn: Float, side: Float, center: Offset, brush: Brush?) = withTransform({ rotate(turn, center) }) {
            val from = center - Offset(side / 2, side / 2); val box = Size(side, side)
            if (brush == null) drawImage(art, dstOffset = IntOffset(from.x.roundToInt(), from.y.roundToInt()), dstSize = IntSize(side.roundToInt(), side.roundToInt()), colorFilter = filter)
            else drawContext.canvas.run {
                saveLayer(Rect(from, box), Paint())
                drawImage(art, dstOffset = IntOffset(from.x.roundToInt(), from.y.roundToInt()), dstSize = IntSize(side.roundToInt(), side.roundToInt()), colorFilter = filter)
                drawRect(brush, from, box, blendMode = BlendMode.DstIn); restore()
            }
        }
        // Behind it all one that covers the page at any angle.
        val middle = Offset(size.width * (0.5f + 0.05f * sin(t * 1_900)), size.height * (0.5f + 0.04f * cos(t * 1_500)))
        picture((t * 480 * DEGREES) % 360f, long * 1.16f, middle, null)
        for (i in 0..1) {
            val a = t * (1_150 + 420 * i) + i * 2.4f; val side = long * (0.86f - 0.16f * i)
            val center = Offset(size.width * (0.5f + 0.34f * sin(a + i * PI.toFloat())), size.height * (0.32f + 0.4f * i + 0.12f * cos(a * 2)))
            picture((-t * (700 + 260 * i) * DEGREES + 130f * (i + 1)) % 360f, side, center, Brush.radialGradient(0f to Color.Black.copy(alpha = 0.85f), 0.45f to Color.Black.copy(alpha = 0.6f), 1f to Color.Transparent, center = center, radius = side / 2))
        }
    })
}

private const val TAU = (2 * PI).toFloat()
private const val DEGREES = (180 / PI).toFloat()
