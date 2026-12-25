package app.materialbox.music.connect

import app.materialbox.music.data.Song
import app.materialbox.music.player.NowPlaying
import app.materialbox.music.player.Repeat
import app.materialbox.music.sync.SyncKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Where to connect to, and the key everything is sealed with. */
class Account(val server: String, val token: String, val profile: String, val key: SyncKey) {
    override fun equals(other: Any?) = other is Account && other.server == server && other.token == token && other.profile == profile && other.key.toString() == key.toString()
    override fun hashCode() = token.hashCode()
}

/** The songs all devices share, with what they're called, since not every device knows every addon's songs. */
@Serializable
internal data class SharedQueue(val songs: List<Song> = emptyList(), val added: Set<String> = emptySet(), val order: List<Int>? = null) {
    val ids by lazy { songs.map { it.id } }
    fun sameAs(now: NowPlaying) = ids == now.queue && added == now.added && order == now.order
}

/** What the playing device says about itself. */
@Serializable
internal data class SharedState(
    val index: Int = 0, val positionMs: Long = 0, val durationMs: Long = 0, val playing: Boolean = false, val loading: Boolean = false,
    val repeat: Int = Repeat.OFF, val volume: Float? = null, val problem: String? = null,
    /** When someone last changed something, to tell which of two queues is newer. */
    val at: Long = 0,
    /** The last [Ask] it followed, for each device that sent any. */
    val done: Map<String, Long> = emptyMap(),
    /** When the sleep timer stops the music, as in [app.materialbox.music.player.SleepTimer.at]. */
    val sleep: Long? = null,
) {
    val busy get() = playing || loading
}

/** Asks another device to do something. [n] grows with every one of them. */
@Serializable
internal data class Ask(
    val n: Long, val what: What, val songs: List<Song> = emptyList(), val index: Int = 0, val song: String? = null,
    val ms: Long = 0, val on: Boolean = false, val to: Int = 0, val level: Float = 0f,
) {
    enum class What { TAKE, PLAY, PLAY_NEXT, ADD, REMOVE, SKIP, PLAYING, NEXT, PREVIOUS, SEEK, SHUFFLE, REPEAT, VOLUME, SLEEP }
}

/** Seals all of the above, so the server only ever passes on scrambled text. */
internal class Seals(private val key: SyncKey) {
    fun seal(queue: SharedQueue) = key.seal(json.encodeToString(SharedQueue.serializer(), queue), QUEUE)
    fun seal(state: SharedState) = key.seal(json.encodeToString(SharedState.serializer(), state), STATE)
    fun seal(ask: Ask, from: String, to: String) = key.seal(json.encodeToString(Ask.serializer(), ask), ask(from, to))

    // Null when it was sealed with another key, or by a version of the app that does things differently.
    fun queue(sealed: String) = open(sealed, QUEUE) { text ->
        json.decodeFromString(SharedQueue.serializer(), text).let { q -> if (q.order?.sorted() == q.songs.indices.toList()) q else q.copy(order = null) }
    }
    fun state(sealed: String) = open(sealed, STATE) { json.decodeFromString(SharedState.serializer(), it) }
    fun ask(sealed: String, from: String, to: String) = open(sealed, ask(from, to)) { json.decodeFromString(Ask.serializer(), it) }

    private fun <T> open(sealed: String, about: String, read: (String) -> T): T? = key.open(sealed, about)?.let { runCatching { read(it) }.getOrNull() }
    private fun ask(from: String, to: String) = "connect ask\n$from\n$to"

    private companion object {
        const val QUEUE = "connect queue"
        const val STATE = "connect state"
        val json = Json { ignoreUnknownKeys = true }
    }
}
