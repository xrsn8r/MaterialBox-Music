package app.materialbox.music.data

import app.materialbox.music.data.AddonJson.list
import app.materialbox.music.data.AddonJson.names
import app.materialbox.music.data.AddonJson.number
import app.materialbox.music.data.AddonJson.picture
import app.materialbox.music.data.AddonJson.text
import app.materialbox.music.data.AddonJson.web
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A music source on the web that you added by its link. The link can hold a private key, so only [host] is ever shown. */
@Serializable
data class Addon(
    val key: String, val name: String, val manifest: String, val description: String? = null, val browsable: Boolean = false, val on: Boolean = true,
    /** It speaks Sheem's format, which says what it [can] do and which [lists] it has. */
    val sheem: Boolean = false, val can: List<String> = emptyList(), val lists: List<AddonList> = emptyList(), /** Its page for changing settings. */ val setUp: String? = null,
    /** Only in the older format: the qualities it can be asked for, or null when that isn't known yet. */ val qualities: List<AddonOption>? = null,
    /** Where it stands in your order. Null until you change that. */ val place: Int? = null,
) {
    /** Some addons only have lyrics. */
    val plays get() = !sheem || "stream" in can
    val sings get() = sheem && "lyrics" in can
    val host: String get() = manifest.toHttpUrlOrNull()?.host.orEmpty()
}

@Serializable data class AddonOption(val value: String, val label: String = "")

/** [gone]: the addon answered, and it doesn't have the song. [broken]: it can't answer now, but another one may. [setUp]: where it's set up first. [slow]: it was given up on before it answered. */
class AddonException(message: String, val gone: Boolean = false, val broken: Boolean = false, val setUp: String? = null, val code: Int = 0, val slow: Boolean = false) : IOException(message)

/** What an addon found, or what's in one of its albums. */
data class AddonPage(val songs: List<Song> = emptyList(), val albums: List<AddonAlbum> = emptyList(), /** Its lists by name, only when browsing. */ val rows: List<DiscoverRow> = emptyList()) {
    val isEmpty get() = songs.isEmpty() && albums.isEmpty()
}

/** An album or playlist whose songs still have to be asked for. */
@Serializable
data class AddonAlbum(val addon: String, val kind: String, val id: String, val title: String, val artist: String?, val year: Int?, val coverUrl: String?)

/** Where an addon's song can be played from just now. */
class AddonStream(
    val url: String, val headers: Map<String, String>, val until: Long, /** Tells versions of a song apart: format, quality and so on. */ val what: String = "",
    val lossless: Boolean = false, val kbps: Int? = null, val rare: Boolean = false, /** Surely not lossless. When nobody says, neither of the two is true. */ val lossy: Boolean = false,
)

/** The file a song was begun with: which [copy] of the song, and [what] file of it. */
data class Begun(val copy: String, val what: String) {
    override fun toString() = "$copy $what"
    companion object { fun parse(s: String) = Begun(s.substringBefore(' '), s.substringAfter(' ', "")) }
}

/** Reads what addons send. */
internal object AddonJson {
    /** Only web addresses: an addon has no business pointing at files on the phone. */
    fun web(url: String?) = url?.takeIf { it.toHttpUrlOrNull() != null }

    fun JsonObject.text(vararg names: String) = names.firstNotNullOfOrNull { (this[it] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null } }
    fun JsonObject.number(name: String) = (this[name] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }
    fun JsonObject.list(name: String) = (this[name] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
    fun JsonObject.names(name: String) = (this[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull ?: (it as? JsonObject)?.text("name") }.orEmpty()
    fun JsonObject.picture() = web(text("artworkURL", "artworkUrl", "image", "cover", "albumCover", "coverUrl"))
}
