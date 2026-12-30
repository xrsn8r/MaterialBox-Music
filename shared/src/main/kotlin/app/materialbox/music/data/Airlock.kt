package app.materialbox.music.data

import app.materialbox.common.attempt
import app.materialbox.common.writeWhole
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
data class AirlockState(
    val kept: Int = 0, val total: Int = 0, val moving: Boolean = false, val problem: String? = null,
    /** Everything that's in it, films too, and how much space that takes. */ val locked: Int = 0, val bytes: Long = 0,
    /** How many are still to be taken out, while it's being emptied. */ val left: Int? = null,
)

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
    /** Taken out since then. */
    private val out = HashSet<String>()
    private var everything = emptyList<Download>()
    private var job: Job? = null

    suspend fun load() {
        asked = withContext(Dispatchers.IO) { runCatching { Json.decodeFromString(KEYS, file.readText()) }.getOrNull() } ?: emptySet()
    }

    /** Looks through what's in the account now, and moves the music that isn't in the Airlock yet. */
    fun look(downloads: List<Download>) {
        everything = downloads
        // Once the list knows about it, what someone puts back counts again.
        out.retainAll(downloads.filter { it.airlocked }.map { it.key }.toSet())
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

    private suspend fun unchanged(before: Download, out: Boolean = false): Boolean {
        val now = attempt { torbox.list(fresh = true) }.getOrNull()?.done?.firstOrNull { it.key == before.key } ?: return true
        if (now.name == before.name && now.tags.toSet() == before.tags.toSet()) return true
        attempt { torbox.airlock(before, restore = true, out = out) }
        return false
    }

    /**
     * Takes everything out, films too. It all stays in the account. New music isn't put in any more after this, or it
     * would only fill up again.
     */
    fun empty() {
        if (_state.value.left != null) return
        val before = job
        _state.update { it.copy(left = it.locked, problem = null) }
        job = scope.launch {
            try {
                turnOff(); before?.cancelAndJoin()
                asked = emptySet(); withContext(Dispatchers.IO) { file.delete() }
                val all = attempt { torbox.list(fresh = true).done }.getOrElse { return@launch stop(it.message ?: "TorBox isn't answering properly.") }
                val inside = all.filter { it.airlocked || it.key in moved }
                everything = all; latest = all.filter(::isMusic); out.clear(); count()
                inside.forEachIndexed { i, d ->
                    _state.update { it.copy(left = inside.size - i) }
                    val error = attempt { torbox.airlock(d, out = true) }.exceptionOrNull()
                    if (error != null && (error as? TorBoxException)?.error != "NOT_OWNER") return@launch stop(error.message ?: "TorBox isn't answering properly.")
                    if (error == null) { out += d.key; moved -= d.key; count() }
                    if (i == 0 && error == null && !unchanged(d, out = true)) return@launch stop("TorBox changed more than it should have, so this was stopped.")
                    delay(pause)
                }
            } finally { _state.update { it.copy(left = null, moving = false) } }
        }
    }

    private fun stop(problem: String) = _state.update { it.copy(problem = problem) }
    private val Download.inside get() = airlocked && key !in out || key in moved
    private fun count() {
        val locked = everything.filter { it.inside }
        _state.update { it.copy(kept = latest.count { d -> d.inside }, total = latest.size, locked = locked.size, bytes = locked.sumOf { d -> d.files.sumOf { f -> f.size } }) }
    }

    /** Starts over, so everything that isn't in the Airlock is put there again. */
    suspend fun forget() {
        job?.cancelAndJoin(); asked = emptySet(); moved.clear(); out.clear(); latest = emptyList(); everything = emptyList(); _state.value = AirlockState()
        withContext(Dispatchers.IO) { file.delete() }
    }

    companion object {
        private val KEYS = SetSerializer(String.serializer())
        private val Download.key get() = "$type:$id"

        /** Mostly songs. A film that comes with its soundtrack would only fill the Airlock. Covers and scanned booklets belong to an album, however large they are. */
        fun isMusic(d: Download): Boolean {
            fun ext(f: RemoteFile) = f.path.substringAfterLast('.', "").lowercase()
            val songs = d.files.filter { ext(it) in MusicParser.AUDIO }
            return songs.isNotEmpty() && songs.sumOf { it.size } * 2 >= d.files.filter { ext(it) !in SCANS }.sumOf { it.size }
        }
        private val SCANS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "tif", "tiff", "pdf")
    }
}
