package app.materialbox.music.data

import app.materialbox.common.attempt
import app.materialbox.common.writeWhole
import app.materialbox.music.player.NowPlaying
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class ListenBrainzException(message: String) : IOException(message)

/** A song that was heard, as ListenBrainz wants to know it. [at] is when it began, in seconds. */
@Serializable
data class Listen(val at: Long, val title: String, val artist: String, val album: String? = null, val durationMs: Long = 0) {
    companion object {
        /** Null when it isn't known who it's by. The same play always gets the same time, so sending it twice doesn't count twice. */
        fun of(play: Play): Listen? {
            val s = play.song
            if (s.title.isBlank() || s.artist.isNullOrBlank()) return null
            return Listen((play.at - History.enough(s.durationMs)) / 1000, s.title, s.artist, s.album.takeIf { it.isNotBlank() && s.albumId != MusicParser.LOOSE }, s.durationMs)
        }
    }
}

/** Keeps a record of what you play in your ListenBrainz account. What can't be sent now is kept until it can. */
class ListenBrainz(
    private val http: OkHttpClient, private val base: String, private val file: File, private val scope: CoroutineScope, private val version: String,
    private val again: List<Long> = listOf(60_000L, 5 * 60_000L, 30 * 60_000L), private val token: () -> String?,
) {
    /** [problem] is in words for the screen. */
    data class State(val waiting: Int = 0, val problem: String? = null)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val json = Json { ignoreUnknownKeys = true }
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val sending = Mutex()
    private var waiting = emptyList<Listen>()
    private var later: Job? = null

    suspend fun load() {
        val kept = withContext(disk) { runCatching { json.decodeFromString<List<Listen>>(file.readText()) }.getOrDefault(emptyList()) }
        waiting = (kept + waiting).distinct(); keep()
        if (waiting.isNotEmpty()) scope.launch { send() }
    }

    /** Whose token it is. Throws with an explanation when it isn't one. */
    suspend fun check(token: String): String = runInterruptible(Dispatchers.IO) {
        // Anything else can't be a header.
        if (token.isEmpty() || token.any { it !in '!'..'~' }) throw ListenBrainzException("That isn't a ListenBrainz token.")
        http.newCall(Request.Builder().url("$base/1/validate-token").header("Authorization", "Token $token").build()).execute().use {
            if (it.code == 429 || it.code >= 500) throw ListenBrainzException("ListenBrainz is busy. Try again in a moment.")
            val answer = runCatching { json.parseToJsonElement(it.body.string()).jsonObject }.getOrNull()
            if ((answer?.get("valid") as? JsonPrimitive)?.booleanOrNull != true) throw ListenBrainzException("ListenBrainz doesn't know this token.")
            (answer["user_name"] as? JsonPrimitive)?.contentOrNull ?: "ListenBrainz"
        }
    }

    fun heard(play: Play) = add(listOf(play))
    /** Also for what was played before: what ListenBrainz already has isn't counted again. Returns how many there are. */
    fun add(plays: List<Play>): Int {
        if (token() == null) return 0
        val new = plays.mapNotNull(Listen::of)
        if (new.isNotEmpty()) { waiting = (waiting + new).distinct(); keep(); scope.launch { send() } }
        return new.size
    }

    /** Signed out, or in as someone else. */
    fun forget() { later?.cancel(); waiting = emptyList(); keep(); _state.value = State() }

    private fun keep() {
        _state.update { it.copy(waiting = waiting.size) }
        val all = waiting
        scope.launch(disk) { runCatching { if (all.isEmpty()) file.delete() else file.writeWhole(json.encodeToString(all).toByteArray()) } }
    }

    private suspend fun send(tries: Int = 0): Unit = sending.withLock {
        // One at a time after ListenBrainz refused a batch, to find the one it doesn't like.
        var single = 0
        while (true) {
            val token = token() ?: return@withLock
            val batch = waiting.take(if (single > 0) 1 else BATCH).ifEmpty { return@withLock }
            val code = attempt { post(token, if (batch.size == 1) "single" else "import", batch) }.getOrDefault(0)
            if (token() != token) return@withLock
            when {
                code in 200..299 || code == 400 && batch.size == 1 -> { waiting = waiting - batch.toSet(); single = maxOf(0, single - 1); keep(); _state.update { it.copy(problem = null) } }
                code == 400 -> single = batch.size
                code == 401 -> { _state.update { it.copy(problem = "ListenBrainz no longer accepts your token. Remove it and add a new one.") }; return@withLock }
                else -> {
                    later?.cancel()
                    if (tries < again.size) later = scope.launch { delay(again[tries]); scope.launch { send(tries + 1) } }
                    return@withLock
                }
            }
        }
    }

    /** Shows what's on in your profile. It's only for the moment, so nothing is lost when it doesn't get there. */
    suspend fun follow(playing: Flow<NowPlaying>, song: (String) -> Song?) =
        playing.map { n -> n.songId?.takeIf { n.playing } }.distinctUntilChanged().collectLatest { id ->
            // Not for songs that are only skipped past.
            delay(SETTLED_MS)
            val token = token() ?: return@collectLatest
            val now = id?.let(song)?.let { Listen.of(Play(0, it)) } ?: return@collectLatest
            attempt { post(token, "playing_now", listOf(now)) }
        }

    private suspend fun post(token: String, type: String, listens: List<Listen>): Int = runInterruptible(Dispatchers.IO) {
        val body = buildJsonObject {
            put("listen_type", type)
            putJsonArray("payload") { listens.forEach { add(shown(it, type != "playing_now")) } }
        }
        http.newCall(Request.Builder().url("$base/1/submit-listens").header("Authorization", "Token $token").post(body.toString().toRequestBody("application/json".toMediaType())).build()).execute().use { it.code }
    }

    private fun shown(l: Listen, timed: Boolean): JsonObject = buildJsonObject {
        if (timed) put("listened_at", l.at)
        putJsonObject("track_metadata") {
            put("artist_name", l.artist); put("track_name", l.title)
            if (l.album != null) put("release_name", l.album)
            putJsonObject("additional_info") {
                put("media_player", "MB Music"); put("submission_client", "MB Music"); put("submission_client_version", version)
                if (l.durationMs > 0) put("duration_ms", l.durationMs)
            }
        }
    }

    companion object {
        const val TOKEN_URL = "https://listenbrainz.org/settings/"
        /** Up to a thousand are allowed. */
        private const val BATCH = 200
        private const val SETTLED_MS = 5_000L
    }
}
