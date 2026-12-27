package app.materialbox.music

import app.materialbox.music.data.Album
import app.materialbox.music.data.Playlist
import app.materialbox.music.ui.Front
import app.materialbox.music.ui.Pick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PickTest {
    private val albums = (1..9).map { Album("a$it", "Album $it", "Someone", null, emptyList()) }
    private val lists = listOf(Playlist("x", "Pinned", pinned = true), Playlist("y", "Loose"))
    private fun ids(recent: List<String>, liked: Boolean = true) = Pick.choose(recent, albums, lists, liked).map { it.id }

    @Test fun whatWasPlayedLastIsFirst() {
        assertEquals(listOf("a4", "liked", "playlist:x", "a2", "a1", "a3", "a5", "a6"), ids(listOf("a4", "gone", "a2")))
        assertEquals("a playlist that isn't pinned, too", "playlist:y", ids(listOf("playlist:y", "a2")).first())
        assertEquals(listOf("liked", "playlist:x", "a2"), ids(listOf("liked", "a2")).take(3))
        assertEquals(listOf("playlist:x", "a1"), ids(emptyList(), liked = false).take(2))
        assertEquals(emptyList<Pick>(), Pick.choose(listOf("a1"), emptyList(), emptyList(), false))
    }

    @Test fun aFingerMovesItAroundInACircle() {
        val f = Front(); f.update(Pick.choose(emptyList(), albums, emptyList(), false))
        f.drag(0.3f); assertEquals("a2", f.coming?.id); assertEquals(0.7f, f.distance("a2")!!, 0.001f); assertEquals(-0.3f, f.distance("a1")!!, 0.001f)
        f.drag(-0.5f); assertEquals("a8", f.coming?.id); assertNull(f.distance("a2"))
        assertFalse(f.release(0f)); assertEquals("a1", f.picks[f.chosen].id)
        f.drag(-0.3f); assertEquals(true, f.release(0f)); assertEquals("a8", f.picks[f.chosen].id)
    }

    @Test fun aNewListKeepsWhatIsShown() {
        val f = Front(); val all = Pick.choose(emptyList(), albums, emptyList(), false)
        f.update(all); f.go("a3"); assertEquals("a3", f.picks[f.chosen].id)
        f.update(all - all[1]); assertEquals("a3", f.pick?.id)
        f.update(Pick.choose(listOf("a5"), albums, emptyList(), false)); assertEquals("something else was played", "a5", f.pick?.id)
        f.update(emptyList()); assertNull(f.pick); f.drag(0.4f); assertFalse(f.release(3f))
    }

    @Test fun alone() { val f = Front(); f.update(listOf(Pick.of(albums[0]))); f.drag(0.5f); assertEquals(0f, f.offset); assertNull(f.coming) }
}
