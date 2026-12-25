package app.materialbox.music.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest

data class Update(val version: String, val notes: String, val url: String, val file: String, val size: Long, val checksumsUrl: String)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val update: Update, val dismissed: Boolean = false) : UpdateState
    /** Android asks once whether this app may install updates. */
    data class NeedsPermission(val update: Update) : UpdateState
    data class Downloading(val update: Update, val progress: Float) : UpdateState
    data class Installing(val update: Update) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/** This app's releases on GitHub. Each has a file for every platform, and a list of their checksums. */
class Releases(private val http: OkHttpClient, /** How this platform's file ends. */ private val ending: String, private val installed: String) {
    fun newest(): Update? {
        val request = Request.Builder().url("https://api.github.com/repos/$REPO/releases?per_page=10").header("Accept", "application/vnd.github+json").build()
        val text = http.newCall(request).execute().use { if (!it.isSuccessful) throw IOException("GitHub answered ${it.code}"); it.body.string() }
        return pick(json.decodeFromString(ListSerializer(Release.serializer()), text), versionCode(installed.substringBefore("-")) ?: 0, ending)
    }

    fun checksum(update: Update): String {
        val sums = http.newCall(Request.Builder().url(update.checksumsUrl).build()).execute().use { if (!it.isSuccessful) throw IOException("The update's checksum is missing"); it.body.string() }
        return checksum(sums, update.file) ?: throw IOException("The update's checksum is missing")
    }

    /** Writes the update to [out], and fails if what arrived isn't what was released. */
    fun download(update: Update, expected: String, out: OutputStream, progress: (Float) -> Unit) {
        val digest = MessageDigest.getInstance("SHA-256")
        http.newCall(Request.Builder().url(update.url).build()).execute().use { answer ->
            if (!answer.isSuccessful) throw IOException("Couldn't download the update (error ${answer.code})")
            val buffer = ByteArray(64 * 1024)
            var read = 0L
            val input = answer.body.byteStream()
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n); digest.update(buffer, 0, n); read += n
                progress((read.toFloat() / update.size.coerceAtLeast(1)).coerceIn(0f, 1f))
            }
        }
        if (!digest.digest().joinToString("") { "%02x".format(it) }.equals(expected, ignoreCase = true)) throw IOException("The update didn't download correctly. Try again.")
    }

    @Serializable
    data class Release(@SerialName("tag_name") val tag: String, val body: String? = null, val draft: Boolean = false, val prerelease: Boolean = false, val assets: List<Asset> = emptyList())

    @Serializable
    data class Asset(val name: String, val size: Long = 0, @SerialName("browser_download_url") val url: String)

    companion object {
        const val REPO = "xrsn8r/MaterialBox-Music"
        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

        /** The newest finished release above [installed]. One without a checksum, or without a file for this platform, is never offered. */
        fun pick(releases: List<Release>, installed: Int, ending: String): Update? =
            releases.filter { !it.draft && !it.prerelease }.mapNotNull { r -> versionCode(r.tag)?.let { r to it } }.filter { it.second > installed }.sortedByDescending { it.second }.firstNotNullOfOrNull { (r, _) ->
                val file = r.assets.firstOrNull { it.name.endsWith(ending) } ?: return@firstNotNullOfOrNull null
                val sums = r.assets.firstOrNull { it.name == "SHA256SUMS.txt" } ?: return@firstNotNullOfOrNull null
                Update(r.tag.removePrefix("v"), plain(r.body.orEmpty()), file.url, file.name, file.size, sums.url)
            }

        /** Without the marks GitHub needs for headings and bold words. */
        fun plain(notes: String) = notes.lines().filterNot { it.startsWith("**Full Changelog**") }.joinToString("\n") { it.replace(Regex("^#+ +"), "").replace("**", "") }.replace(Regex("\n{3,}"), "\n\n").trim()

        /** Same formula as app/build.gradle.kts: v1.2.3 is 10203. */
        fun versionCode(tag: String): Int? {
            val p = tag.removePrefix("v").split(".").map { it.toIntOrNull() ?: return null }
            return if (p.size == 3) p[0] * 10000 + p[1] * 100 + p[2] else null
        }

        fun checksum(sums: String, file: String): String? = sums.lineSequence().map { it.trim().split(Regex("\\s+"), limit = 2) }.firstOrNull { it.size == 2 && it[1].removePrefix("*") == file }?.get(0)
    }
}
