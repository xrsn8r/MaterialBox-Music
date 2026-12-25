package app.materialbox.music.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** One thing that's synced: a starred song, a playlist, one song in a playlist, an addon or a setting. */
data class Id(val kind: String, val key: String)

/** An entry as another device left it. Without a [value] it was removed. */
class Change(val id: Id, val value: JsonElement?)

/** An entry as the server last agreed on it. */
@Serializable
data class Seen(val hash: Int, val at: Long)

/** A part of the app that's synced: likes, playlists, addons or settings. */
interface Synced {
    /** The kinds of entry this part looks after. */
    val kinds: Set<String>
    /** Everything it has now, in the order it's shown in. */
    suspend fun entries(): Map<Id, JsonElement>
    /** Takes over what other devices changed. */
    suspend fun apply(changes: List<Change>)
    /** Whether an entry that's gone here should be removed everywhere. */
    fun removes(id: Id) = true
    /** For noticing that an entry has changed. It's asked for everything on every sync, so a part with a lot of it can remember. */
    fun hash(id: Id, value: JsonElement): Int = Changes.hash(value)
    /** Entries only a newer version knows are left alone. */
    fun knows(id: Id) = true
}

/** What to send: works out what changed here since the server last agreed. */
object Changes {
    class Outgoing(val id: Id, val value: JsonElement?, val at: Long)

    fun since(seen: Map<Id, Seen>, now: Map<Id, JsonElement>, time: Long, hash: (Id, JsonElement) -> Int, removes: (Id) -> Boolean): List<Outgoing> {
        val changed = now.mapNotNull { (id, value) -> seen[id].let { if (it?.hash == hash(id, value)) null else Outgoing(id, value, maxOf(time, (it?.at ?: 0) + 1)) } }
        val gone = (seen.keys - now.keys).filter(removes).map { Outgoing(it, null, maxOf(time, seen.getValue(it).at + 1)) }
        return changed + gone
    }

    fun hash(value: JsonElement) = value.toString().hashCode()
}
