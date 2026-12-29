package app.materialbox.music.sync

import app.materialbox.common.Change
import app.materialbox.common.Changes
import app.materialbox.common.Id
import app.materialbox.common.Synced
import app.materialbox.music.data.Addon
import app.materialbox.music.data.Addons
import app.materialbox.music.data.AlbumFix
import app.materialbox.music.data.Corrections
import app.materialbox.music.data.Entry
import app.materialbox.music.data.History
import app.materialbox.music.data.HistoryPage
import app.materialbox.music.data.Liked
import app.materialbox.music.data.Playlist
import app.materialbox.music.data.Playlists
import app.materialbox.music.data.Settings
import app.materialbox.music.data.SongFix
import app.materialbox.music.data.Source
import app.materialbox.music.data.Star
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

private val json = Json { ignoreUnknownKeys = true }
private fun <T> JsonElement.read(of: KSerializer<T>): T? = runCatching { json.decodeFromJsonElement(of, this) }.getOrNull()

class SyncedLikes(private val liked: Liked) : Synced {
    override val kinds = setOf("liked")
    override suspend fun entries() = liked.stars.value.associate { Id("liked", it.song.id) to json.encodeToJsonElement(Star.serializer(), it) }
    override suspend fun apply(changes: List<Change>) = liked.merge(changes.mapNotNull { it.value?.read(Star.serializer()) }, changes.filter { it.value == null }.mapTo(HashSet()) { it.id.key })
}

/** A playlist and each of its songs are separate entries, so two devices can change different songs. */
class SyncedPlaylists(private val playlists: Playlists) : Synced {
    @Serializable private data class Outline(val name: String, val cover: String? = null, val sources: List<Source> = emptyList(), val pinned: Boolean? = null, val prompt: String? = null, val made: Long = 0, val tracks: List<String> = emptyList(), val arranged: Boolean = false)

    override val kinds = setOf(LIST, ENTRY)

    override suspend fun entries(): Map<Id, JsonElement> = buildMap {
        for (p in playlists.all.value) {
            put(Id(LIST, p.id), json.encodeToJsonElement(Outline.serializer(), Outline(p.name, p.cover, p.sources, p.pinned, p.prompt, p.made, p.entries.map { it.track }, p.arranged)))
            for (e in p.entries) put(Id(ENTRY, "${p.id}\n${e.track}"), json.encodeToJsonElement(Entry.serializer(), e))
        }
    }

    override suspend fun apply(changes: List<Change>) {
        val lists = changes.filter { it.id.kind == LIST }.associate { it.id.key to it.value?.read(Outline.serializer()) }
        val songs = changes.filter { it.id.kind == ENTRY }.groupBy({ it.id.key.substringBefore('\n') }) { it.id.key.substringAfter('\n') to it.value?.read(Entry.serializer()) }
        playlists.merge { before ->
            val known = before.associateBy { it.id }
            val new = lists.filter { (id, o) -> o != null && id !in known }.map { (id, o) -> Playlist(id, o!!.name) }
            (new + before).filter { it.id !in lists || lists[it.id] != null }.map { p ->
                val o = lists[p.id]; val theirs = songs[p.id].orEmpty()
                if (o == null && theirs.isEmpty()) return@map p
                val all = p.entries.associateByTo(LinkedHashMap()) { it.track }
                for ((track, e) in theirs) if (e == null) all.remove(track) else all[track] = e
                val entries = if (o == null) all.values.toList() else { val order = o.tracks.withIndex().associate { it.value to it.index }; all.values.sortedBy { order[it.track] ?: Int.MAX_VALUE } }
                if (o == null) p.copy(entries = entries) else Playlist(p.id, o.name, o.cover, o.sources, entries, o.pinned, o.prompt, o.made, o.arranged)
            }.let { all -> if (new.isEmpty()) all else all.sortedByDescending { it.made } }
        }
    }

    private companion object { const val LIST = "playlist"; const val ENTRY = "entry" }
}

class SyncedAddons(private val addons: Addons) : Synced {
    override val kinds = setOf("addon")
    override suspend fun entries() = addons.installed.value.associate { Id("addon", it.key) to json.encodeToJsonElement(Addon.serializer(), it) }
    override suspend fun apply(changes: List<Change>) = addons.merge(changes.mapNotNull { it.value?.read(Addon.serializer()) }, changes.filter { it.value == null }.mapTo(HashSet()) { it.id.key })
}

/** What was listened to, in pages of which nearly all never change again. */
class SyncedHistory(private val history: History) : Synced {
    private class Written(val page: HistoryPage, val json: JsonElement, val hash: Int)
    @Volatile private var written = emptyMap<String, Written>()

    override val kinds = setOf(KIND)
    override suspend fun entries() = withContext(Dispatchers.Default) {
        val before = written
        written = history.pages.value.associate { p ->
            p.id to (before[p.id]?.takeIf { it.page === p } ?: json.encodeToJsonElement(HistoryPage.serializer(), p).let { Written(p, it, Changes.hash(it)) })
        }
        written.entries.associate { (id, w) -> Id(KIND, id) to w.json }
    }
    override fun hash(id: Id, value: JsonElement) = written[id.key]?.takeIf { it.json === value }?.hash ?: Changes.hash(value)
    override suspend fun apply(changes: List<Change>) {
        val pages = withContext(Dispatchers.Default) { changes.mapNotNull { it.value?.read(HistoryPage.serializer()) } }
        history.merge(pages, changes.filter { it.value == null }.mapTo(HashSet()) { it.id.key })
    }

    private companion object { const val KIND = "plays" }
}

/** Corrections made by hand. A picture from one device stays there; the others show the usual cover. */
class SyncedCorrections(private val corrections: Corrections) : Synced {
    override val kinds = setOf(SONG, ALBUM)
    override suspend fun entries(): Map<Id, JsonElement> = corrections.all.value.let { all ->
        all.songs.entries.associate { (id, f) -> Id(SONG, id) to json.encodeToJsonElement(SongFix.serializer(), f) } + all.albums.entries.associate { (id, f) -> Id(ALBUM, id) to json.encodeToJsonElement(AlbumFix.serializer(), f) }
    }
    override suspend fun apply(changes: List<Change>) {
        fun <T : Any> new(kind: String, of: KSerializer<T>) = changes.filter { it.id.kind == kind }.mapNotNull { c -> c.value?.read(of)?.let { c.id.key to it } }.toMap()
        fun gone(kind: String) = changes.filter { it.id.kind == kind && it.value == null }.mapTo(HashSet()) { it.id.key }
        corrections.merge(new(SONG, SongFix.serializer()), gone(SONG), new(ALBUM, AlbumFix.serializer()), gone(ALBUM))
    }

    private companion object { const val SONG = "songfix"; const val ALBUM = "albumfix" }
}

/** The look, the player's settings, recently played albums and the OpenRouter key. What's about this phone, such as Wi-Fi only, stays here. */
class SyncedSettings(private val settings: Settings) : Synced {
    override val kinds = setOf("setting")
    override fun knows(id: Id) = id.key in Settings.shared
    /** Signing out of TorBox clears some settings here. That mustn't reach the other devices, but a removed key must. */
    override fun removes(id: Id) = id.key in Settings.keys
    override suspend fun entries() = settings.sharedValues().mapKeys { Id("setting", it.key) }
    override suspend fun apply(changes: List<Change>) = settings.takeOver(changes.associate { it.id.key to it.value })
}
