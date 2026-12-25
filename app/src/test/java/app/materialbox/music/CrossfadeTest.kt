package app.materialbox.music

import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.Prefs
import app.materialbox.music.data.Song
import app.materialbox.music.data.ThemeMode
import app.materialbox.music.player.Crossfade
import app.materialbox.music.player.SleepTimer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which songs blend into each other, and for how long. */
class CrossfadeTest {
    private fun song(id: String, album: String, disc: Int? = null, track: Int? = null, ms: Long = 240_000) = id to Song(id, id, "Ivy Lane", album, album, disc, track, "flac", 1, ms)
    private val songs = mapOf(
        song("n1", "night", 1, 1), song("n2", "night", 1, 2), song("n3", "night", 2, 1), song("d1", "day", null, 1), song("d2", "day", null, 2), song("d4", "day", null, 4),
        song("e1", "elsewhere", 1, 1), song("e2", "elsewhere", 1, 2), song("e3", "elsewhere", 2, 1), song("s1", MusicParser.LOOSE), song("s2", MusicParser.LOOSE), song("tiny", "tiny", ms = 9_000), song("unknown", "unknown", ms = 0),
    )
    private val prefs = MutableStateFlow<Prefs?>(null)
    private val timer = MutableStateFlow<Long?>(null)
    private val fade = Crossfade(prefs, { timer }, songs::get) { a -> if (a == "elsewhere") emptyList() else songs.values.filter { it.albumId == a } }
    private fun set(seconds: Int) { prefs.value = Prefs(null, ThemeMode.SYSTEM, pureBlack = false, recent = emptyList(), crossfade = seconds) }
    private fun between(a: String?, b: String?, ms: Long = 240_000) = fade.between(a, ms, b)

    @Test fun songsThatBelongTogetherStayTogether() {
        assertEquals("Off until it's turned on", 0, between("n1", "d1")); set(0); assertEquals(0, between("n1", "d1"))
        set(6); assertEquals(6_000, between("n1", "d1"))
        assertEquals("In the album's order", 0, between("n1", "n2")); assertEquals("on to the second disc", 0, between("n2", "n3")); assertEquals("whatever is missing between them", 0, between("d2", "d4"))
        assertEquals("Not in its order", 6_000, between("n2", "n1")); assertEquals(6_000, between("n1", "n3"))
        assertEquals("Singles aren't an album", 6_000, between("s1", "s2"))
        // An addon's album, which isn't in the library.
        assertEquals(0, between("e1", "e2")); assertEquals(0, between("e2", "e3")); assertEquals(6_000, between("e1", "e1b")); assertEquals(6_000, between("e2", "e1"))
    }

    @Test fun shortSongsBlendForLess() {
        set(12); assertEquals(12_000, between("n1", "d1")); assertEquals("A third of the next one", 3_000, between("n1", "tiny")); assertEquals("or of this one", 4_000, between("n1", "d1", ms = 12_000))
        assertEquals("One whose length isn't known yet", 12_000, between("n1", "unknown")); assertEquals("Too short to be worth it", 0, between("n1", "d1", ms = 1_400))
    }

    @Test fun whenThereIsNothingToBlend() = runBlocking {
        set(6); assertEquals("The last song", 0, between("n1", null)); assertEquals(0, between(null, "n1")); assertEquals("Over and over", 0, between("n1", "n1")); assertEquals(0, between("n1", "d1", ms = 0))
        val before = fade.changes.first(); timer.value = SleepTimer.END_OF_SONG; assertEquals("The music stops after this one", 0, between("n1", "d1")); assert(before != fade.changes.first())
        timer.value = 99_000L; assertEquals(6_000, between("n1", "d1")); assertEquals("It doesn't matter when else it stops", before, fade.changes.first())
    }
}
