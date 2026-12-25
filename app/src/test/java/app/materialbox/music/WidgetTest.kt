package app.materialbox.music

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.compose.ui.graphics.asImageBitmap
import app.materialbox.music.ui.ArtworkColors
import app.materialbox.music.ui.SoftArt
import app.materialbox.music.widget.WidgetState
import app.materialbox.music.widget.WidgetUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The widget as a launcher draws it, at the sizes it can have. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class WidgetTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val picture = Bitmap.createBitmap(384, 384, Bitmap.Config.ARGB_8888).also { b ->
        Canvas(b).apply {
            drawRect(0f, 0f, 384f, 384f, Paint().apply { shader = LinearGradient(0f, 0f, 384f, 384f, 0xFF1B2A49.toInt(), 0xFFE07A3F.toInt(), Shader.TileMode.CLAMP) })
            drawCircle(130f, 240f, 80f, Paint().apply { color = 0xFFE07A3F.toInt() })
        }
    }

    private fun soft(b: Bitmap) = Bitmap.createScaledBitmap(b, 96, 96, true).let { s ->
        val p = IntArray(96 * 96).also { s.getPixels(it, 0, 96, 0, 0, 96, 96) }
        Bitmap.createBitmap(SoftArt.blur(p, 96, 96, 7), 96, 96, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    private fun drawn(name: String, w: Int, h: Int, state: WidgetState, cover: Bitmap? = picture): View {
        val seed = 0xFFE07A3F.toInt()
        val views = WidgetUpdater.views(context, state, cover, cover?.let { WidgetUpdater.backdrop(soft(it)) }, ArtworkColors.scheme(seed, false), ArtworkColors.scheme(seed, true))
        val dp = context.resources.displayMetrics.density
        val parent = FrameLayout(context)
        val apply = RemoteViews::class.java.methods.first { it.name == "apply" && it.parameterCount == 4 && it.parameterTypes[3] == SizeF::class.java }
        val view = apply.invoke(views, context, parent, null, SizeF(w.toFloat(), h.toFloat())) as View
        parent.addView(view, ViewGroup.LayoutParams((w * dp).toInt(), (h * dp).toInt()))
        parent.measure(View.MeasureSpec.makeMeasureSpec((w * dp).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((h * dp).toInt(), View.MeasureSpec.EXACTLY))
        parent.layout(0, 0, parent.measuredWidth, parent.measuredHeight)
        System.getenv("MB_SHOTS")?.let { dir ->
            val out = Bitmap.createBitmap(parent.width, parent.height, Bitmap.Config.ARGB_8888); parent.draw(Canvas(out).apply { drawColor(Color.GRAY) })
            File(dir, "widget-$name.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return view
    }

    private fun View.inside(id: Int): Boolean { val v = findViewById<View>(id); val at = IntArray(2); v.getLocationInWindow(at); return v.width > 0 && at[0] >= 0 && at[0] + v.width <= width && at[1] >= 0 && at[1] + v.height <= height }

    @Test fun everySize() {
        val s = WidgetState("Rain on the Depot", "Ivy Lane", playing = true)
        val small = drawn("small", 130, 60, s); assertNull(small.findViewById<View>(R.id.title)); assertTrue(small.inside(R.id.toggle))
        val row = drawn("row", 360, 64, s); assertTrue(row.inside(R.id.next) && row.inside(R.id.title) && row.inside(R.id.cover))
        val square = drawn("square", 170, 170, s); assertNull(square.findViewById<View>(R.id.next)); assertTrue(square.inside(R.id.toggle))
        for ((n, h) in listOf("large" to 120, "tall" to 190)) { val v = drawn(n, 360, h, s); assertTrue(n, listOf(R.id.cover, R.id.title, R.id.artist, R.id.previous, R.id.toggle, R.id.next).all { v.inside(it) }) }
        assertEquals("Pause", row.findViewById<View>(R.id.toggle).contentDescription)
        assertNotNull(drawn("long", 330, 120, WidgetState("A Very Long Title That Never Seems to Want to End", "Ivy Lane · Desk-pc"), cover = null))
    }

    /** White text has to stay readable even on a white cover. */
    @Test fun aWhiteCoverIsDarkened() {
        val white = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val b = WidgetUpdater.backdrop(white.asImageBitmap())
        for (x in listOf(0, 20, 48, 95)) assertTrue(Color.luminance(b.getPixel(x, 48)) < 0.15f)
        drawn("white", 360, 64, WidgetState("Rain on the Depot", "Ivy Lane", playing = true), white)
    }

    @Test fun withoutMusic() {
        val v = drawn("empty", 360, 120, WidgetState(), cover = null)
        assertEquals("Tap to choose some music", v.findViewById<TextView>(R.id.artist).text.toString())
        for (b in listOf(R.id.previous, R.id.toggle, R.id.next)) assertEquals(View.GONE, v.findViewById<View>(b).visibility)
    }

    @Test @Config(qualifiers = "+night") fun atNight() { drawn("night", 360, 120, WidgetState("Rain on the Depot", "Ivy Lane")); drawn("night-row", 360, 64, WidgetState("Rain on the Depot", "Ivy Lane")) }
}
