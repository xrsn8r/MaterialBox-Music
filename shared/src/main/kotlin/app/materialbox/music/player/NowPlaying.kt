package app.materialbox.music.player

import app.materialbox.music.data.TorBoxException
import app.materialbox.music.data.AddonException
import app.materialbox.music.data.FileRef
import app.materialbox.music.data.TorBox
import kotlinx.serialization.Serializable
import java.util.concurrent.ConcurrentHashMap

/** The same numbers as media3's, which the phone's player uses. */
object Repeat {
    const val OFF = 0
    const val ONE = 1
    const val ALL = 2

    fun next(now: Int) = when (now) { OFF -> ALL; ALL -> ONE; else -> OFF }
}

data class NowPlaying(
    val queue: List<String> = emptyList(),
    val index: Int = 0,
    val playing: Boolean = false,
    /** Playing was asked for, but the song is still loading. */
    val loading: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Int = Repeat.OFF,
    val durationMs: Long = 0,
    /** How many songs are still to come, counted up to [ENOUGH]. */
    val left: Int = 0,
    /** Music is meant to be playing, even if it's loading or just ran out. */
    val wanted: Boolean = false,
    /** Songs in the queue that the endless queue put there. */
    val added: Set<String> = emptySet(),
    /** Changes when other songs are played, not when some are added. */
    val number: Int = 0,
    /** Places in the queue in the order they play. Null unless it's shuffled. */
    val order: List<Int>? = null,
    /** Goes up with every jump to another place in a song. */
    val jumps: Int = 0,
    /** What the player found in the file. Null while it loads and on other devices. */
    val sound: FileSound? = null,
) {
    val songId: String? get() = queue.getOrNull(index)

    /** The place in the queue that "next" (1) or the song before (-1) leads to. Null when there's none. */
    fun beside(by: Int): Int? {
        if (queue.isEmpty()) return null
        val at = (order?.indexOf(index) ?: index) + by
        val to = if (repeat == Repeat.ALL) at.mod(queue.size) else at
        return (if (order != null) order.getOrNull(to) else to.takeIf { it in queue.indices })?.takeIf { it != index }
    }

    /** Places in the queue in the order they play from here on. */
    val coming: List<Int> get() = (order ?: queue.indices.toList()).let { it.drop(it.indexOf(index) + 1) }

    /** All places in the queue, with what's still to come in the order of [wanted]. Songs that aren't in it, like one added meanwhile, follow after. */
    fun arranged(wanted: List<String>): List<Int> {
        val left = coming.groupByTo(HashMap(), queue::get)
        val first = wanted.mapNotNull { left[it]?.removeFirstOrNull() }; val placed = first.toHashSet()
        return (order ?: queue.indices.toList()).let { it.take(it.indexOf(index) + 1) } + first + coming.filter { it !in placed }
    }

    /** Without the songs that nothing is known about any more. If the one it's at is gone, the next one takes its place. */
    fun only(known: (String) -> Boolean): NowPlaying {
        val left = queue.indices.filter { known(queue[it]) }
        if (left.size == queue.size) return this
        val places = left.withIndex().associate { (now, before) -> before to now }
        val next = (order ?: queue.indices.toList()).dropWhile { it != index }.firstNotNullOfOrNull(places::get) ?: 0
        return copy(queue = left.map(queue::get), index = next, order = order?.mapNotNull(places::get), added = added.filterTo(HashSet(), known))
    }

    companion object { const val ENOUGH = 10 }
}

/** What's kept of the queue between two starts of the app. */
@Serializable
internal data class SavedQueue(val songs: List<String>, val index: Int, val positionMs: Long, val added: Set<String> = emptySet(), val order: List<Int>? = null, val repeat: Int = Repeat.OFF) {
    fun nowPlaying() = NowPlaying(songs, index.coerceIn(songs.indices), shuffle = order != null, repeat = repeat, added = added, order = order)
}

/** A song that is, or will be, on this device for good. */
data class Saved(val done: Boolean, val progress: Float = 0f, val failed: Boolean = false)

/** Download links, asked for when first needed and reused until shortly before TorBox closes them. */
class Links(private val torbox: TorBox, private val now: () -> Long = System::currentTimeMillis) {
    private class Link(val url: String, val at: Long)
    private val known = ConcurrentHashMap<FileRef, Link>()

    fun get(ref: FileRef): String {
        known[ref]?.takeIf { now() - it.at < GOOD_FOR_MS }?.let { return it.url }
        return torbox.link(ref).also { known[ref] = Link(it, now()) }
    }

    fun forget(ref: FileRef) { known.remove(ref) }
    fun clear() = known.clear()

    companion object {
        private const val GOOD_FOR_MS = 150 * 60_000L // TorBox: three hours

        /** Answers after which a fresh link is worth a try. */
        fun refused(code: Int) = code in setOf(401, 403, 404, 410) || code >= 500

        /** Answers that mean the song isn't there any more, so waiting or trying again won't help. */
        fun gone(code: Int) = code == 404 || code == 410
        /** The same for what TorBox or an addon said. */
        fun gone(e: Throwable) = e is AddonException && e.gone || e is TorBoxException && gone(e.status)

        /** In words: the connection is fine, but whoever has the file won't hand it over. */
        fun refusal(code: Int, torbox: Boolean): String {
            val who = if (torbox) "TorBox" else "The server with this song"; val song = if (torbox) "this song" else "it"
            return when (code) {
                429 -> "$who is getting too many requests. Try again in a minute."
                in 500..599 -> "$who can't open $song right now (error $code). Try again later."
                else -> "$who didn't hand $song over (error $code)."
            }
        }
    }
}

/**
 * The order a shuffled queue plays in, as places in the list. Every song gets its turn, and it still does as
 * it's told: a song put after another one plays right after it, and one added at the end plays last.
 */
class PlayOrder(val order: List<Int>) {
    private val places = IntArray(order.size).also { order.forEachIndexed { at, song -> it[song] = at } }

    fun after(index: Int): Int? = order.getOrNull(places[index] + 1)
    fun before(index: Int): Int? = order.getOrNull(places[index] - 1)

    fun insert(at: Int, count: Int): PlayOrder {
        val new = List(count) { at + it }
        if (order.isEmpty()) return PlayOrder(new.shuffled())
        val place = if (at == order.size) order.size else if (at == 0) 0 else places[at - 1] + 1
        val moved = order.map { if (it >= at) it + count else it }
        return PlayOrder(moved.take(place) + new + moved.drop(place))
    }

    fun remove(from: Int, to: Int) = PlayOrder(order.filter { it !in from until to }.map { if (it >= to) it - (to - from) else it })

    /** Only the list changes. What plays after what stays the same. */
    fun move(from: Int, to: Int, newFrom: Int): PlayOrder {
        val list = order.indices.toMutableList()
        val taken = list.subList(from, to).toList()
        list.subList(from, to).clear()
        list.addAll(newFrom, taken)
        val now = IntArray(order.size).also { list.forEachIndexed { at, was -> it[was] = at } }
        return PlayOrder(order.map { now[it] })
    }

    companion object {
        /** Every song still gets its turn when the one playing comes first. */
        fun startingWith(first: Int, count: Int): PlayOrder {
            val all = (0 until count).shuffled()
            return PlayOrder(if (first in 0 until count) listOf(first) + (all - first) else all)
        }
    }
}
