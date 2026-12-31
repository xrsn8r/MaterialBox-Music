package app.materialbox.music

import androidx.media3.common.C
import androidx.media3.exoplayer.source.ShuffleOrder
import app.materialbox.music.player.NowPlaying
import app.materialbox.music.player.QueueOrder
import app.materialbox.music.player.Repeat
import org.junit.Assert.assertEquals
import org.junit.Test

class QueueOrderTest {
    /** Every song in the order it plays, checked backwards too. */
    private fun ShuffleOrder.all(): List<Int> {
        val there = generateSequence(firstIndex.takeIf { it >= 0 }) { getNextIndex(it).takeIf { n -> n != C.INDEX_UNSET } }.toList()
        assertEquals(there.reversed(), generateSequence(lastIndex.takeIf { it >= 0 }) { getPreviousIndex(it).takeIf { n -> n != C.INDEX_UNSET } }.toList())
        assertEquals(length, there.size); assertEquals((0 until length).toList(), there.sorted())
        return there
    }
    private val order = QueueOrder(listOf(2, 0, 3, 1))

    @Test fun whatIsBesideASong() {
        fun beside(n: NowPlaying) = n.beside(-1) to n.beside(1)
        val q = listOf("a", "b", "c", "d")
        assertEquals(0 to 2, beside(NowPlaying(q, 1))); assertEquals(null to 1, beside(NowPlaying(q, 0))); assertEquals(2 to null, beside(NowPlaying(q, 3)))
        assertEquals("Around the end", 3 to 1, beside(NowPlaying(q, 0, repeat = Repeat.ALL))); assertEquals("One song over and over still has others beside it", 0 to 2, beside(NowPlaying(q, 1, repeat = Repeat.ONE)))
        assertEquals(2 to 3, beside(NowPlaying(q, 0, order = listOf(2, 0, 3, 1)))); assertEquals(3 to null, beside(NowPlaying(q, 1, order = listOf(2, 0, 3, 1))))
        assertEquals(null to null, beside(NowPlaying(listOf("a"), 0, repeat = Repeat.ALL))); assertEquals(null to null, beside(NowPlaying()))
    }

    @Test fun whatIsToComeInAnotherOrder() {
        val q = listOf("a", "b", "c", "d", "b")
        fun order(n: NowPlaying, vararg wanted: String) = n.arranged(wanted.toList()).map(n.queue::get).joinToString("")
        assertEquals("What played stays", "abbdc", order(NowPlaying(q, 1), "b", "d", "c"))
        assertEquals("Added meanwhile, it comes after", "abdcb", order(NowPlaying(q, 1), "d", "gone"))
        assertEquals("Shuffled: b (the last) and d played, a plays", listOf(4, 3, 0, 2, 1), NowPlaying(q, 0, order = listOf(4, 3, 0, 1, 2)).arranged(listOf("c", "b")))
        assertEquals("abcdb", order(NowPlaying(q, 4), "a")); assertEquals(emptyList<Int>(), NowPlaying().arranged(listOf("a")))
    }

    @Test fun aSongPutNextPlaysNext() {
        assertEquals("After song 0, which is second", listOf(3, 0, 1, 4, 2), order.cloneAndInsert(1, 1).all())
        assertEquals(listOf(4, 0, 1, 2, 5, 3), order.cloneAndInsert(1, 2).all())
        assertEquals("Added to the end plays last", listOf(2, 0, 3, 1, 4), order.cloneAndInsert(4, 1).all())
        assertEquals(listOf(0, 1), QueueOrder(listOf(0)).cloneAndInsert(1, 1).all())
    }
    @Test fun afterTheLastSongOfTheList() {
        // What "play next" does while song 3 plays: it goes to the front of the list, and the new one behind it.
        val moved = order.cloneAndMove(3, 4, 0)
        assertEquals("Nothing plays in another order", listOf(3, 1, 0, 2), moved.all())
        assertEquals(listOf(4, 2, 0, 1, 3), moved.cloneAndInsert(1, 1).all())
    }
    @Test fun removingMovingAndStarting() {
        assertEquals(listOf(1, 2, 0), order.cloneAndRemove(0, 1).all())
        assertEquals(listOf(0, 1), order.cloneAndRemove(1, 3).all())
        assertEquals(listOf(1, 2, 3, 0), order.cloneAndMove(0, 1, 2).all())
        repeat(20) { assertEquals("The chosen song first, so all others still follow", 7, order.cloneAndSet(12, 7).all().first()) }
        assertEquals(12, order.cloneAndSet(12, C.INDEX_UNSET).all().size)
        assertEquals(emptyList<Int>(), order.cloneAndClear().all()); assertEquals(5, order.cloneAndClear().cloneAndInsert(0, 5).all().size)
    }
}
