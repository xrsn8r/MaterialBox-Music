package app.materialbox.music.ui

import androidx.collection.LruCache
import coil3.compose.LocalPlatformContext
import coil3.PlatformContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import app.materialbox.music.data.attempt
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Turns a picture of a signature into only its strokes, in white and without the paper around them. They come
 * as black on transparent, black on white or white on black, and often with wide empty edges.
 */
object Ink {
    private const val SIZE = 900
    private val cache = LruCache<String, ImageBitmap>(8)

    fun cached(url: String?): ImageBitmap? = url?.let(cache::get)

    suspend fun load(context: PlatformContext, url: String): ImageBitmap? {
        cached(url)?.let { return it }
        val p = loadPixels(context, url, SIZE, agent = "MaterialBox-Music") ?: return null
        return withContext(Dispatchers.Default) {
            strokes(p.argb, p.width, p.height)?.let { Pixels(it.pixels, it.width, it.height).toImage() }
        }?.also { cache.put(url, it) }
    }

    class Strokes(val pixels: IntArray, val width: Int, val height: Int)

    /** Pure. Null when it doesn't look like a signature: nothing there, or a filled picture. */
    fun strokes(pixels: IntArray, w: Int, h: Int): Strokes? {
        if (w < 2 || h < 2) return null
        fun light(p: Int) = ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
        val clear = pixels.count { (it ushr 24) < 128 } > pixels.size / 50
        val corners = listOf(pixels[0], pixels[w - 1], pixels[(h - 1) * w], pixels[h * w - 1]).map(::light).sorted()
        val paper = (corners[1] + corners[2]) / 2
        val ink = IntArray(pixels.size) { i -> if (clear) pixels[i] ushr 24 else abs(light(pixels[i]) - paper) }
        if (!clear) {
            // Greyish ink becomes solid, and the noise of a scanned page disappears.
            val most = ink.max().coerceAtLeast(1)
            if (most < 60) return null
            for (i in ink.indices) ink[i] = ((ink[i] * 255 / most - 40) * 255 / 160).coerceIn(0, 255)
        }
        var left = w; var right = -1; var top = h; var bottom = -1; var filled = 0L
        for (y in 0 until h) for (x in 0 until w) if (ink[y * w + x] > 60) { filled++; if (x < left) left = x; if (x > right) right = x; if (y < top) top = y; if (y > bottom) bottom = y }
        if (right <= left || bottom <= top) return null
        val nw = right - left + 1; val nh = bottom - top + 1
        // Bands often have a logo in bold letters here, which is fine.
        if (filled > 0.85 * nw * nh) return null
        return Strokes(IntArray(nw * nh) { i -> (ink[(top + i / nw) * w + left + i % nw] shl 24) or 0xFFFFFF }, nw, nh)
    }
}

/** The strokes of the signature at [url]; null until they're there, or when there are none. */
@Composable
internal fun rememberInk(url: String?): ImageBitmap? {
    val context = LocalPlatformContext.current
    val ink by produceState(Ink.cached(url), url) { value = Ink.cached(url) ?: url?.let { attempt { Ink.load(context, it) }.getOrNull() } }
    return ink
}
