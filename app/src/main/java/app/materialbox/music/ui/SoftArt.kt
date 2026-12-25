package app.materialbox.music.ui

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
import app.materialbox.music.data.attempt
import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.scale
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Heavily blurred artwork for page backgrounds, blurred once as a tiny image and stretched. It looks
 * like a live blur but costs nothing to draw, where a real one is redone for every frame.
 */
object SoftArt {
    private const val SIZE = 96
    private val cache = LruCache<String, ImageBitmap>(16)

    /** How far the colours run into each other, in pixels of the tiny picture. */
    const val HEAVY = 7
    const val LIGHT = 2

    fun cached(url: String?, radius: Int = HEAVY): ImageBitmap? = url?.let { cache["$radius $it"] }

    suspend fun load(context: Context, url: String, radius: Int = HEAVY): ImageBitmap? {
        cached(url, radius)?.let { return it }
        val request = ImageRequest.Builder(context).data(url).size(SIZE).allowHardware(false).build()
        val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return null
        return withContext(Dispatchers.Default) {
            val source = result.image.toBitmap()
            val h = (SIZE * source.height / source.width.coerceAtLeast(1)).coerceIn(1, SIZE * 3)
            val small = source.scale(SIZE, h)
            val pixels = IntArray(SIZE * h)
            small.getPixels(pixels, 0, SIZE, 0, 0, SIZE, h)
            Bitmap.createBitmap(blur(pixels, SIZE, h, radius), SIZE, h, Bitmap.Config.ARGB_8888).asImageBitmap()
        }.also { cache.put("$radius $url", it) }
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
fun rememberSoftArt(url: String?, radius: Int = SoftArt.HEAVY): ImageBitmap? {
    val context = LocalContext.current
    val art by produceState(SoftArt.cached(url, radius), url, radius) {
        if (url != null) attempt { SoftArt.load(context, url, radius) }.getOrNull()?.let { value = it }
    }
    return art
}
