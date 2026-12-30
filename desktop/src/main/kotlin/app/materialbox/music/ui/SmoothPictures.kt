package app.materialbox.music.ui

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.decode.DecodeUtils
import coil3.decode.Decoder
import coil3.size.Dimension
import coil3.size.Precision
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode

/**
 * Loads pictures for the whole app. Left to itself, the library skips pixels to make one smaller, which leaves jagged edges.
 * Each size is made on its own: a large one that's drawn small looks just as jagged.
 */
internal fun pictureLoader(context: PlatformContext) = ImageLoader.Builder(context).components { add(Smooth) }.precision(Precision.EXACT).build()

/** Halved until it's nearly there, so that every pixel counts. */
internal fun Image.shrunk(w: Int, h: Int): Bitmap {
    var from = this; var made: Image? = null
    while (from.width >= w * 2 && from.height >= h * 2) { val half = Image.makeFromBitmap(from.drawn((from.width + 1) / 2, (from.height + 1) / 2)); made?.close(); made = half; from = half }
    return from.drawn(w, h).also { made?.close() }
}

private fun Image.drawn(w: Int, h: Int) = Bitmap().also { b ->
    b.allocPixels(ImageInfo.makeN32Premul(w, h))
    Canvas(b).use { it.drawImageRect(this, Rect.makeWH(width.toFloat(), height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()), SamplingMode.LINEAR, null, true) }
    b.setImmutable()
}

private val Smooth = Decoder.Factory { result, options, _ ->
    // Drawings, and anything else that isn't made of pixels, go to the decoders after this one.
    val start = result.source.source().peek().let { p -> if (p.request(12)) p.readByteArray(12) else return@Factory null }
    if (!isPhoto(start)) return@Factory null
    Decoder {
        runInterruptible(Dispatchers.IO) {
            Image.makeFromEncoded(result.source.use { it.source().readByteArray() }).use { image ->
                fun Dimension.px(all: Int) = (this as? Dimension.Pixels)?.px ?: all
                val scale = DecodeUtils.computeSizeMultiplier(image.width, image.height, options.size.width.px(image.width), options.size.height.px(image.height), options.scale)
                    .let { if (options.precision == Precision.EXACT) it else it.coerceAtMost(1.0) }
                val bitmap = image.shrunk((image.width * scale).toInt().coerceAtLeast(1), (image.height * scale).toInt().coerceAtLeast(1))
                DecodeResult(bitmap.asImage(), isSampled = scale < 1.0)
            }
        }
    }
}

/** JPEG, PNG or WebP. */
private fun isPhoto(b: ByteArray): Boolean {
    fun at(i: Int, text: String) = text.indices.all { b[i + it] == text[it].code.toByte() }
    return (b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()) || at(1, "PNG") || (at(0, "RIFF") && at(8, "WEBP"))
}
