package app.materialbox.music.player

import app.materialbox.common.attempt
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive

/** A song in the queue. */
internal class Item(val id: String) { /** What mpv was told to do to its sound. */ var tune: Tune? = null }

/** One mpv, started with the first command. */
internal class Deck(
    private val scope: CoroutineScope, private val start: (Deck) -> Mpv,
    /** Counts the songs that were opened, and [broke] hears which one it was about. */
    private val opened: () -> Int, private val broke: (Deck, opened: Int, why: String) -> Unit,
    @Volatile var share: Float = 1f,
) {
    @Volatile var mpv: Mpv? = null
    private val work = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    /** mpv's number for an entry in its list → the song in the queue. */
    val entries = ConcurrentHashMap<Int, Item>()
    /** mpv's number for the song last opened from here, once it has answered. Lower ones are about songs that no longer matter. */
    var current = CompletableDeferred<Int?>(null)
    /** The number of the song mpv last began. */
    var begun: Int? = null
    // What's known about the song it's getting ready.
    var ready = false
    var failed = false
    var paused = false
    var durationMs = 0L
    /** Its volume is about to be changed. */
    val turning = AtomicBoolean()

    init { scope.launch(Dispatchers.IO) { for (w in work) attempt { w() } } }

    fun tell(after: () -> Unit = {}, block: (Mpv) -> Unit) {
        val at = opened()
        work.trySend {
            try {
                block(mpv?.takeIf { it.alive } ?: start(this))
            } catch (_: Mpv.MpvException) {
                // Such as seeking in a song that isn't there yet.
            } catch (e: Exception) {
                // Not only a closed connection: whatever went wrong, the next thing it's told has to be heard.
                mpv?.close(); mpv = null
                broke(this@Deck, at, e.message ?: "")
            } finally { after() }
        }
        Unit
    }
    /** After what it was already told. */
    fun close() { work.trySend { mpv?.close(); mpv = null }; work.close() }
    /** At once. */
    fun kill() { work.close(); mpv?.close(); mpv = null }
    suspend fun <T> ask(question: (Mpv) -> T?): T? { val answer = CompletableDeferred<T?>(); tell({ answer.complete(null) }) { answer.complete(question(it)) }; return answer.await() }
    /** Whether enough of its song is here to begin. */
    suspend fun has(ms: Long) = ask { m -> m.get("demuxer-cache-idle")?.jsonPrimitiveOrNull()?.booleanOrNull == true || (m.get("demuxer-cache-duration")?.jsonPrimitiveOrNull()?.doubleOrNull ?: 0.0) * 1000 >= ms } == true
}

internal fun JsonElement.jsonPrimitiveOrNull() = runCatching { jsonPrimitive }.getOrNull()
internal fun Mpv.bass(db: Double) { command("af-command", "low", "g", String.format(Locale.ROOT, "%.2f", db), "lowshelf@low") }
