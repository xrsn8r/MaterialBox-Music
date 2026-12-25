package app.materialbox.music.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.ShuffleOrder

/** [PlayOrder] for the player, whose own order drops new songs in at random. */
@OptIn(UnstableApi::class)
class QueueOrder(private val order: PlayOrder) : ShuffleOrder {
    constructor(order: List<Int>) : this(PlayOrder(order))

    override fun getLength() = order.order.size
    override fun getFirstIndex() = order.order.firstOrNull() ?: C.INDEX_UNSET
    override fun getLastIndex() = order.order.lastOrNull() ?: C.INDEX_UNSET
    override fun getNextIndex(index: Int) = order.after(index) ?: C.INDEX_UNSET
    override fun getPreviousIndex(index: Int) = order.before(index) ?: C.INDEX_UNSET
    override fun cloneAndInsert(insertionIndex: Int, insertionCount: Int): ShuffleOrder = QueueOrder(order.insert(insertionIndex, insertionCount))
    override fun cloneAndRemove(indexFrom: Int, indexToExclusive: Int): ShuffleOrder = QueueOrder(order.remove(indexFrom, indexToExclusive))
    override fun cloneAndMove(indexFrom: Int, indexToExclusive: Int, newIndexFrom: Int): ShuffleOrder = QueueOrder(order.move(indexFrom, indexToExclusive, newIndexFrom))
    override fun cloneAndSet(itemCount: Int, startIndex: Int): ShuffleOrder = startingWith(startIndex, itemCount)
    override fun cloneAndClear(): ShuffleOrder = QueueOrder(emptyList())

    companion object { fun startingWith(first: Int, count: Int) = QueueOrder(PlayOrder.startingWith(first, count)) }
}
