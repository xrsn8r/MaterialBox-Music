package app.materialbox.music.data

import app.materialbox.common.attempt
import app.materialbox.common.writeWhole
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
data class TopSong(val title: String, val artist: String, val album: String, val durationMs: Long, val coverUrl: String?)

/** Something an artist put out. */
@Serializable
data class Release(val title: String, val artist: String, /** A full album, rather than a single or EP. */ val full: Boolean, val year: Int?, val coverUrl: String?, /** Like 2024-05-31, when it's known. */ val date: String? = null) {
    val day: LocalDate? get() = date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
}

@Serializable
data class OtherArtist(val name: String, val photo: String?)

@Serializable
data class ArtistInfo(val name: String, val photo: String? = null, val top: List<TopSong> = emptyList(), val releases: List<Release> = emptyList(), val similar: List<OtherArtist> = emptyList())

/** What the page of an artist shows: from Deezer's public catalogue, and a signature from a separate service. Kept for a week. */
class Artists(
    private val dir: File, private val catalogue: CoverSearch, private val http: OkHttpClient, private val signatureUrl: String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    @Serializable
    private data class Kept<T>(val at: Long, val what: T?)
    private val json = Json { ignoreUnknownKeys = true }

    /** Null when there's nobody by that name. [owned] are albums you have, to tell artists with the same name apart. */
    suspend fun about(name: String, owned: List<String>): ArtistInfo? = kept("about", name, ArtistInfo.serializer()) {
        val known = look(name, owned) ?: return@kept null
        coroutineScope {
            val top = async { attempt { catalogue.top(known.artist) } }
            val similar = async { attempt { catalogue.related(known.artist) } }
            ArtistInfo(known.artist.name, known.artist.photo, top.await().getOrDefault(emptyList()), known.releases, similar.await().getOrDefault(emptyList()))
        }
    }

    /** Who somebody turned out to be in the catalogue. */
    @Serializable
    internal data class Known(val id: String, val name: String)

    /** Everything by an artist, asked for just now. [known] saves looking for them again. */
    internal suspend fun releasesOf(name: String, owned: List<String>, known: Known?): Pair<Known?, List<Release>> {
        if (known != null) return known to catalogue.releases(CoverSearch.ArtistHit(known.id, known.name, null))
        val found = look(name, owned) ?: return null to emptyList()
        return Known(found.artist.id, found.artist.name) to found.releases
    }

    private suspend fun look(name: String, owned: List<String>): Found? {
        val found = catalogue.artists(name).ifEmpty { mainArtist(name).takeIf { it != name }?.let { catalogue.artists(it) }.orEmpty() }
        val artist = found.firstOrNull() ?: return null
        val mine = owned.map { CoverSearch.plain(CoverSearch.core(it)) }.toSet()
        fun Found.mine() = releases.count { CoverSearch.plain(CoverSearch.core(it.title)) in mine }
        return if (found.size == 1 || mine.isEmpty()) Found(artist, catalogue.releases(artist))
            else found.take(3).map { Found(it, catalogue.releases(it)) }.let { all -> all.maxBy { it.mine() }.takeIf { it.mine() > 0 } ?: all.first() }
    }

    private class Found(val artist: CoverSearch.ArtistHit, val releases: List<Release>)

    /** The address of a picture of the artist's signature, or null. Only for exactly this name: another artist's would be worse than none. */
    suspend fun signature(name: String): String? = kept("ink", name, String.serializer()) {
        runInterruptible(Dispatchers.IO) {
            val url = "$signatureUrl/v1/signatures".toHttpUrl().newBuilder().addQueryParameter("artist", name).build()
            http.newCall(Request.Builder().url(url).header("User-Agent", "MaterialBox-Music").build()).execute().use {
                if (it.code == 404) return@use null
                if (!it.isSuccessful) throw IOException("The signatures service answered ${it.code}")
                val answer = Json.parseToJsonElement(it.body.string()).jsonObject
                if (CoverSearch.plain((answer["artist"] as? JsonObject)?.text("name") ?: return@use null) != CoverSearch.plain(name)) return@use null
                (answer["signatures"] as? JsonArray)?.filterIsInstance<JsonObject>()?.firstNotNullOfOrNull { s -> (s["asset"] as? JsonObject)?.text("url")?.takeIf { u -> u.startsWith("http") && named(u, name) } }?.let(::preview)
            }
        }
    }

    private suspend fun <T> kept(kind: String, name: String, of: KSerializer<T>, ask: suspend () -> T?): T? = withContext(Dispatchers.IO) {
        val file = File(dir, "$kind-${CoverSearch.plain(name).ifEmpty { name.hashCode().toString() }.take(80)}.json")
        val form = Kept.serializer(of)
        val before = if (file.exists()) runCatching { json.decodeFromString(form, file.readText()) }.getOrNull() else null
        if (before != null && now() - before.at in 0 until GOOD_FOR_MS) return@withContext before.what
        val answer = attempt { ask() }
        // Without a connection, last week's is better than nothing.
        if (answer.isFailure) return@withContext before?.what ?: throw answer.exceptionOrNull()!!
        dir.mkdirs()
        runCatching { file.writeWhole(json.encodeToString(form, Kept(now(), answer.getOrNull())).toByteArray()) }
        answer.getOrNull()
    }

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.ifBlank { null }

    internal companion object {
        private const val GOOD_FOR_MS = 7 * 86_400_000L
        private val DRAWING = Regex("""(https://upload\.wikimedia\.org/wikipedia/commons)/(\w/\w\w)/([^/?]+\.svg)(?:\?.*)?""", RegexOption.IGNORE_CASE)

        /**
         * Whether a picture is named after the artist. The service files some under someone else, and the name
         * of the file still says whose it is. Photos are left out too: they show a signed thing, not the signature.
         */
        fun named(url: String, artist: String): Boolean {
            val file = runCatching { URLDecoder.decode(url.substringBefore('?').substringAfterLast('/').replace("+", "%2B"), "UTF-8") }.getOrNull() ?: return false
            val who = CoverSearch.plain(artist).removePrefix("the")
            return who.isNotEmpty() && file.substringAfterLast('.').lowercase() !in setOf("jpg", "jpeg") && who in CoverSearch.plain(file.substringBeforeLast('.'))
        }

        /** Wikimedia asks apps to use its ready-made previews instead of the original drawings. */
        fun preview(url: String) = DRAWING.matchEntire(url)?.destructured?.let { (site, folder, file) -> "$site/thumb/$folder/$file/500px-$file.png" } ?: url
    }
}
