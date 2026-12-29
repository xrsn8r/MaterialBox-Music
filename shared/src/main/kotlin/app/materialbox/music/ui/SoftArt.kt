package app.materialbox.music.ui

import app.materialbox.common.mix
import androidx.collection.LruCache
import coil3.compose.LocalPlatformContext
import coil3.PlatformContext
import androidx.compose.ui.Modifier
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Animatable
import app.materialbox.common.attempt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Heavily blurred artwork for page backgrounds, blurred once as a tiny image and stretched. It looks
 * like a live blur but costs nothing to draw, where a real one is redone for every frame.
 */
object SoftArt {
    private const val SIZE = 96
    private val cache = LruCache<String, ImageBitmap>(16)

    /** How far the colours run into each other, in pixels of the tiny picture. */
    private const val RADIUS = 7
    /** How large one cover is in a mix. */
    private const val FIELD = 24

    fun cached(url: String?): ImageBitmap? = url?.let { cache[it] }

    suspend fun load(context: PlatformContext, url: String): ImageBitmap? {
        cached(url)?.let { return it }
        val p = loadPixels(context, url, SIZE) ?: return null
        return withContext(Dispatchers.Default) {
            val h = (SIZE * p.height / p.width.coerceAtLeast(1)).coerceIn(1, SIZE * 3)
            Pixels(blur(p.scaled(SIZE, h).argb, SIZE, h, RADIUS), SIZE, h).toImage()
        }.also { cache.put(url, it) }
    }

    /** The [covers] run into each other in one picture, [columns] next to each other. With a [gap] colour they're apart, like lights. Null when none could be loaded. */
    suspend fun mix(context: PlatformContext, covers: List<String>, columns: Int, rows: Int, gap: Int? = null): ImageBitmap? {
        val key = mixKey(covers, columns, rows, gap); cached(key)?.let { return it }
        val parts = coroutineScope { covers.map { async { attempt { loadPixels(context, it, SIZE) }.getOrNull() } }.awaitAll() }.filterNotNull()
        if (parts.isEmpty()) return null
        return withContext(Dispatchers.Default) { mix(parts, columns, rows, gap).toImage() }.also { if (parts.size == covers.size) cache.put(key, it) }
    }

    internal fun mixKey(covers: List<String>, columns: Int, rows: Int, gap: Int?) = "$columns $rows $gap ${covers.joinToString(" ")}"

    /** Pure: every part gets a field, moved on by one in each round so the same ones aren't neighbours. With a [gap], every other field stays that colour. */
    fun mix(parts: List<Pixels>, columns: Int, rows: Int, gap: Int? = null): Pixels {
        val small = parts.map { it.scaled(FIELD, FIELD) }
        val w = columns * FIELD; val h = rows * FIELD
        val out = IntArray(w * h) { i ->
            val x = i % w; val y = i / w; val field = y / FIELD * columns + x / FIELD
            // From the top right, where the page has room for it.
            if (gap != null && (field / columns + field % columns) % 2 != (columns - 1) % 2) return@IntArray gap
            val n = if (gap == null) field else (field / columns * columns + columns - 1 - field % columns) / 2
            small[(n + n / small.size) % small.size].argb[y % FIELD * FIELD + x % FIELD]
        }
        return Pixels(blur(out, w, h, FIELD * 2 / 5), w, h)
    }

    /** Pure: three box blurs each way, which is close to a gaussian. Edges repeat. Alpha is dropped. */
    fun blur(pixels: IntArray, w: Int, h: Int, radius: Int): IntArray {
        var a = pixels
        repeat(3) { a = pass(pass(a, w, h, radius, 1, w), h, w, radius, w, 1) }
        return a
    }

    private fun pass(src: IntArray, length: Int, lines: Int, radius: Int, step: Int, stride: Int): IntArray {
        val out = IntArray(src.size)
        val n = radius * 2 + 1
        for (line in 0 until lines) {
            val start = line * stride
            var r = 0; var g = 0; var b = 0
            for (i in -radius..radius) {
                val p = src[start + i.coerceIn(0, length - 1) * step]
                r += p shr 16 and 0xFF; g += p shr 8 and 0xFF; b += p and 0xFF
            }
            for (i in 0 until length) {
                out[start + i * step] = (0xFF shl 24) or (r / n shl 16) or (g / n shl 8) or (b / n)
                val add = src[start + (i + radius + 1).coerceAtMost(length - 1) * step]
                val sub = src[start + (i - radius).coerceAtLeast(0) * step]
                r += (add shr 16 and 0xFF) - (sub shr 16 and 0xFF)
                g += (add shr 8 and 0xFF) - (sub shr 8 and 0xFF)
                b += (add and 0xFF) - (sub and 0xFF)
            }
        }
        return out
    }
}

/**
 * Fades [now] in on top of what was there before, which stays until it's covered. Fading one out and the
 * other in, as Crossfade does, gets darker halfway, and its layers cut off anything taller than itself.
 * Each [content] draws itself with the alpha it's given.
 */
@Composable
internal fun <T : Any> Dissolve(now: T?, millis: Int, modifier: Modifier = Modifier, content: @Composable BoxScope.(T, alpha: () -> Float) -> Unit) = Box(modifier) {
    val layers = remember { mutableStateListOf<Layer<T>>().apply { if (now != null) add(Layer(now, Animatable(1f))) } }
    LaunchedEffect(now) {
        if (now == null) { layers.clear(); return@LaunchedEffect }
        if (layers.lastOrNull()?.what != now) layers.add(Layer(now, Animatable(0f)))
        layers.last().alpha.animateTo(1f, tween(millis))
        layers.removeRange(0, layers.lastIndex)
    }
    layers.forEach { l -> key(l) { content(l.what) { l.alpha.value } } }
}

private class Layer<T>(val what: T, val alpha: Animatable<Float, AnimationVector1D>)

/** [SoftArt] for an image URL; null until it's ready. */
@Composable
fun rememberSoftArt(url: String?): ImageBitmap? {
    val context = LocalPlatformContext.current
    val art by produceState(SoftArt.cached(url), url) {
        if (url != null) attempt { SoftArt.load(context, url) }.getOrNull()?.let { value = it }
    }
    return art
}
