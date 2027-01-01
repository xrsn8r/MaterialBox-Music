package app.materialbox.music

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.materialbox.music.ui.DriftingArt
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class DriftingArtTest {
    @get:Rule val compose = createComposeRule()

    /** A light cover with a dark border. The patches fade out before their border, so none of it may show as a line across the page. */
    @Test fun noLinesWhereThePatchesEnd() {
        val art = ImageBitmap(64, 64); Canvas(art).run {
            drawRect(0f, 0f, 64f, 64f, Paint().apply { color = Color.Black }); drawRect(1f, 1f, 63f, 63f, Paint().apply { color = Color.White })
        }
        compose.setContent { DriftingArt(art, playing = false, Modifier.size(411.dp, 914.dp), ColorFilter.colorMatrix(ColorMatrix())) }
        val page = compose.onRoot().captureToImage().asAndroidBitmap().copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        val pixels = IntArray(page.width * page.height).also { page.getPixels(it, 0, page.width, 0, 0, page.width, page.height) }
        System.getenv("MB_SHOTS")?.let { d -> java.io.File(d, "drifting-lines.png").outputStream().use { page.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        val darkest = pixels.minOf { it and 0xFF }
        assertTrue("A line of $darkest on a page of 255", darkest >= 246)
    }
}
