package app.materialbox.music

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.materialbox.music.ui.PageBar
import app.materialbox.music.ui.PageTone
import app.materialbox.music.ui.Pixels
import app.materialbox.music.ui.withoutGuests
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageToneTest {
    private fun art(colour: (x: Int, y: Int) -> Long) = Pixels(IntArray(96 * 96) { colour(it % 96, it / 96).toInt() }, 96, 96)
    private fun contrast(a: Color, b: Color) = (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)
    private fun ColorScheme.canBeRead() = contrast(onSurface, background) >= 7 && contrast(onSurfaceVariant, background) >= 3.8f && contrast(onPrimary, primary) >= 7

    @Test fun takesTheColourTheCoverEndsIn() {
        // A dark thing in the middle of a white cover, on a floor that isn't quite even.
        val white = PageTone.of(art { x, y -> if (x in 20..75 && y in 30..60) 0xFF101010 else if ((x + y) % 3 == 0) 0xFFECECEC else 0xFFF4F4F4 })!!
        assertTrue("$white", white.luminance() > 0.8f); assertTrue(PageTone.isLight(white))
        val red = PageTone.of(art { _, y -> if (y < 60) 0xFFFFFFFF else 0xFF8A1420 })!!
        assertTrue("$red", red.red > red.green * 2 && !PageTone.isLight(red))
        assertEquals(Color.Black, PageTone.of(art { _, _ -> 0xFF000000 })); assertNull(PageTone.of(art { _, _ -> 0 }))
    }

    @Test fun theClockMatchesTheCoverUntilThePageIsBehindIt() {
        val art = art { _, y -> if (y < 40) 0xFF101018 else 0xFFF4F4F4 }
        val page = PageTone.of(art)!!; assertFalse(PageTone.lightTop(art))
        assertFalse(PageBar(page, PageTone.lightTop(art), clear = true).light); assertTrue(PageBar(page, PageTone.lightTop(art), clear = false).light)
    }

    @Test fun aCollageEndsInItsLowerCovers() {
        val red = art { _, _ -> 0xFF701010 }; val blue = art { _, _ -> 0xFF101070 }
        assertEquals(PageTone.of(blue), PageTone.of(PageTone.collage(listOf(red, red, blue, blue))))
        assertEquals("With fewer than four there's only the first", PageTone.of(red), PageTone.of(PageTone.collage(listOf(red, blue))))
    }

    @Test fun textCanAlwaysBeRead() {
        for (r in 0..255 step 51) for (g in 0..255 step 51) for (b in 0..255 step 51) {
            val page = PageTone.readable(Color(r, g, b)); assertTrue("$r $g $b", PageTone.scheme(page, null).canBeRead())
        }
    }

    @Test fun movesGuestsToTheirOwnLine() {
        assertEquals("Harbour" to "feat. Saltwind & Moss", withoutGuests("Harbour (feat. Saltwind & Moss)"))
        assertEquals("Harbour (Live)" to "feat. Saltwind", withoutGuests("Harbour [ft. Saltwind] (Live)"))
        for (t in listOf("Harbour", "Harbour (Live)", "(feat. Saltwind)", "Defeat (Ftl)")) assertNull(withoutGuests(t).second)
        assertFalse(withoutGuests("Harbour (Featuring Saltwind)").first.contains("("))
    }
}
