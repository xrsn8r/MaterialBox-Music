package app.materialbox.music.ui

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

/** [SoftArt] for an image URL; null until it's ready. */
@Composable
fun rememberSoftArt(url: String?, radius: Int = SoftArt.HEAVY): ImageBitmap? {
    val context = LocalContext.current
    val art by produceState(SoftArt.cached(url, radius), url, radius) {
        if (url != null) attempt { SoftArt.load(context, url, radius) }.getOrNull()?.let { value = it }
    }
    return art
}
