package app.materialbox.music.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.ShuffleOrder

/**
 * A shuffled queue that still does as it's told: a song put after another one plays right after it, and
 * one added at the end plays last. The player's own order drops new songs in at random.
 */
@OptIn(UnstableApi::class)
class QueueOrder(private val order: List<Int>) : ShuffleOrder {
    private val places = IntArray(order.size).also { order.forEachIndexed { at, song -> it[song] = at } }

    override fun getLength() = order.size
    override fun getFirstIndex() = order.firstOrNull() ?: C.INDEX_UNSET
    override fun getLastIndex() = order.lastOrNull() ?: C.INDEX_UNSET
    override fun getNextIndex(index: Int) = order.getOrElse(places[index] + 1) { C.INDEX_UNSET }
    override fun getPreviousIndex(index: Int) = order.getOrElse(places[index] - 1) { C.INDEX_UNSET }

    override fun cloneAndInsert(insertionIndex: Int, insertionCount: Int): ShuffleOrder {
        val new = List(insertionCount) { insertionIndex + it }
        if (order.isEmpty()) return QueueOrder(new.shuffled())
        val at = if (insertionIndex == order.size) order.size else if (insertionIndex == 0) 0 else places[insertionIndex - 1] + 1
        val moved = order.map { if (it >= insertionIndex) it + insertionCount else it }
        return QueueOrder(moved.take(at) + new + moved.drop(at))
    }

    override fun cloneAndRemove(indexFrom: Int, indexToExclusive: Int): ShuffleOrder =
        QueueOrder(order.filter { it !in indexFrom until indexToExclusive }.map { if (it >= indexToExclusive) it - (indexToExclusive - indexFrom) else it })

    /** Only the list changes. What plays after what stays the same. */
    override fun cloneAndMove(indexFrom: Int, indexToExclusive: Int, newIndexFrom: Int): ShuffleOrder {
        val list = order.indices.toMutableList()
        val taken = list.subList(indexFrom, indexToExclusive).toList()
        list.subList(indexFrom, indexToExclusive).clear()
        list.addAll(newIndexFrom, taken)
        val now = IntArray(order.size).also { list.forEachIndexed { at, was -> it[was] = at } }
        return QueueOrder(order.map { now[it] })
    }

    override fun cloneAndSet(itemCount: Int, startIndex: Int): ShuffleOrder = startingWith(startIndex, itemCount)
    override fun cloneAndClear(): ShuffleOrder = QueueOrder(emptyList())

    companion object {
        /** Every song still gets its turn when the one playing comes first. */
        fun startingWith(first: Int, count: Int): QueueOrder {
            val all = (0 until count).shuffled()
            return QueueOrder(if (first in 0 until count) listOf(first) + (all - first) else all)
        }
    }
}
