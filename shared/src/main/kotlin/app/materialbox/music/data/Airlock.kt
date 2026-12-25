package app.materialbox.music.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

/** How many of the account's music downloads are in the Airlock, and why it stopped if it did. */
data class AirlockState(val kept: Int = 0, val total: Int = 0, val moving: Boolean = false, val problem: String? = null)

/**
 * Puts music into TorBox's Airlock, where it isn't deleted after 30 days without use. Each download is
 * only put there once, so one you take out again stays out.
 */
class Airlock(
    private val file: File,
    private val scope: CoroutineScope,
    private val torbox: TorBox,
    private val on: () -> Boolean,
    private val turnOff: suspend () -> Unit,
    private val pause: Long = 400,
) {
    private val _state = MutableStateFlow(AirlockState())
    val state: StateFlow<AirlockState> = _state

    private var asked = emptySet<String>()
    private var latest = emptyList<Download>()
    /** Moved since the list was read, which can be older than that. */
    private val moved = HashSet<String>()
    private var job: Job? = null

    suspend fun load() {
        asked = withContext(Dispatchers.IO) { runCatching { Json.decodeFromString(KEYS, file.readText()) }.getOrNull() } ?: emptySet()
    }

    /** Looks through what's in the account now, and moves the music that isn't in the Airlock yet. */
    fun look(downloads: List<Download>) {
        latest = downloads.filter(::isMusic).sortedByDescending { it.addedAt }
        count()
        if (!on() || job?.isActive == true) return
        _state.update { it.copy(moving = true, problem = null) }
        job = scope.launch {
            try { move() } finally { _state.update { it.copy(moving = false) } }
        }
    }

    private suspend fun move() {
        while (on()) {
            val next = latest.firstOrNull { !it.airlocked && it.key !in asked } ?: return
            val result = attempt { torbox.airlock(next) }
            val error = result.exceptionOrNull()
            // Gone from the account since the list was read.
            if (error != null && (error as? TorBoxException)?.error != "NOT_OWNER") return stop(error.message ?: "TorBox isn't answering properly.")
            val first = asked.isEmpty()
            if (error == null) { moved += next.key; count() }
            // TorBox's documentation warns that an edit can replace the rest too, so the first one is checked.
            if (first && error == null && !unchanged(next)) { turnOff(); return stop("TorBox changed more than it should have, so this was switched off.") }
            asked = asked + next.key
            withContext(Dispatchers.IO) { runCatching { file.writeWhole(Json.encodeToString(KEYS, asked).toByteArray()) } }
            delay(pause)
        }
    }

    private suspend fun unchanged(before: Download): Boolean {
        val now = attempt { torbox.list(fresh = true) }.getOrNull()?.done?.firstOrNull { it.key == before.key } ?: return true
        if (now.name == before.name && now.tags.toSet() == before.tags.toSet()) return true
        attempt { torbox.airlock(before, restore = true) }
        return false
    }

    private fun stop(problem: String) = _state.update { it.copy(problem = problem) }
    private fun count() = _state.update { it.copy(kept = latest.count { d -> d.airlocked || d.key in moved }, total = latest.size) }

    /** Starts over, so everything that isn't in the Airlock is put there again. */
    suspend fun forget() {
        job?.cancelAndJoin(); asked = emptySet(); moved.clear(); latest = emptyList(); _state.value = AirlockState()
        withContext(Dispatchers.IO) { file.delete() }
    }

    companion object {
        private val KEYS = SetSerializer(String.serializer())
        private val Download.key get() = "$type:$id"

        /** Mostly songs. A film that comes with its soundtrack would only fill the Airlock. */
        fun isMusic(d: Download): Boolean {
            val songs = d.files.filter { it.path.substringAfterLast('.', "").lowercase() in MusicParser.AUDIO }
            return songs.isNotEmpty() && songs.sumOf { it.size } * 2 >= d.files.sumOf { it.size }
        }
    }
}
