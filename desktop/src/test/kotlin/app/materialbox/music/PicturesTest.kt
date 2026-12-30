package app.materialbox.music

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.materialbox.music.ui.CoverImage
import app.materialbox.music.ui.pictureLoader
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.IRect
import org.jetbrains.skia.Image
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers are drawn far smaller than they are. Fine lines have to blend into grey then, instead of leaving specks. */
@OptIn(ExperimentalTestApi::class)
class PicturesTest {
    /** Lines of one black and one white pixel, 1000 across. */
    private val lines = Bitmap().apply {
        allocN32Pixels(1000, 1000)
        for (x in 0 until 1000) erase(if (x % 2 == 0) -0x1000000 else -1, IRect.makeXYWH(x, 0, 1, 1000))
    }.let { Image.makeFromBitmap(it).encodeToData(EncodedImageFormat.PNG)!!.bytes }

    /** The most two pixels differ, from 0 to 255. */
    private fun specks(loader: ImageLoader, size: Int): Int = runBlocking {
        val b = (loader.execute(ImageRequest.Builder(PlatformContext.INSTANCE).data(lines).size(size).build()) as SuccessResult).image.toBitmap()
        (0 until b.width).map { b.getColor(it, b.height / 2) and 0xFF }.let { it.max() - it.min() }
    }

    @Test fun smallCoversAreSmooth() {
        val before = ImageLoader(PlatformContext.INSTANCE); val now = pictureLoader(PlatformContext.INSTANCE)
        val all = listOf(38, 163, 243).map { Triple(it, specks(before, it), specks(now, it)) }
        all.forEach { (size, was, isNow) -> println("specks at $size: $was before, $isNow now") }
        assertTrue("$all", all.all { it.third < 60 })
    }

    /** The small one may not be drawn from what was loaded for the large one. */
    @Test fun theSameCoverInTwoSizes() = runDesktopComposeUiTest(400, 260) {
        SingletonImageLoader.setSafe(::pictureLoader)
        setContent { Row { CoverImage(lines, Modifier.size(243.dp)); CoverImage(lines, Modifier.size(38.dp)) } }
        Thread.sleep(800); waitForIdle(); Thread.sleep(300); waitForIdle()
        val p = onRoot().captureToImage().toPixelMap()
        val small = (245 until 279).map { (p[it, 20].red * 255).toInt() }
        println("small: ${small.min()} to ${small.max()}")
        assertTrue("$small", small.max() - small.min() < 60 && small.min() > 60)
    }
}
