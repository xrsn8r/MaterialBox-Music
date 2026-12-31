package app.materialbox.music.player

import app.materialbox.music.data.AddonException
import app.materialbox.music.data.Addons
import app.materialbox.music.data.Begun
import app.materialbox.music.data.Quality
import app.materialbox.music.data.FileRef
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/** Whoever has the file wouldn't hand it over. */
class Refused(val code: Int, val torbox: Boolean) : IOException(Links.refusal(code, torbox))

/** Whether the song isn't there any more. */
internal fun gone(e: IOException) = e is Refused && Links.gone(e.code) || Links.gone(e)

/** Opens songs on the internet, from TorBox or the addon they came from. The same steps as TorBoxSource and AddonSource on the phone. */
class SongSource(private val http: OkHttpClient, private val links: Links, private val addons: Addons) {
    /** The answer for a song, and which file of it that is. The caller closes it. */
    class Opened(val answer: Response, val file: Begun?, /** Lossless was wanted, and this isn't. */ val less: Boolean = false)

    /** The song from byte [from] on. Songs from addons can come in a [quality]; once one was begun, only the [same] file will do. */
    fun open(id: String, from: Long = 0, quality: Quality = Quality.LOSSLESS, same: Begun? = null): Opened =
        if (id.startsWith(Addons.PREFIX)) addon(id, from, quality, same) else Opened(torbox(FileRef.parse(id) ?: throw IOException("Not a song"), from), null)

    private fun get(url: String, headers: Map<String, String>, from: Long, torbox: Boolean): Response {
        val request = try { Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) }; if (from > 0) header("Range", "bytes=$from-") }.build() }
        catch (_: IllegalArgumentException) { throw IOException("Not an address") }
        val answer = http.newCall(request).execute()
        if (!answer.isSuccessful) { answer.close(); throw Refused(answer.code, torbox) }
        // A server that ignores the range starts over, so what's before it is skipped here.
        if (from > 0 && answer.code != 206) answer.body.source().skip(from)
        return answer
    }

    private fun torbox(ref: FileRef, from: Long): Response = try {
        get(links.get(ref), emptyMap(), from, torbox = true)
    } catch (e: Refused) {
        if (!Links.refused(e.code)) throw e
        links.forget(ref)
        get(links.get(ref), emptyMap(), from, torbox = true)
    }

    private fun addon(id: String, position: Long, quality: Quality, same: Begun?): Opened =
        addons.play(id, quality, position > 0, same, { (it as? Refused)?.code }) { from, all ->
            all.firstNotNullOfOrNull { s ->
                try { Opened(get(s.url, s.headers, position, torbox = false), Begun(from, s.what), quality == Quality.LOSSLESS && s.lossy).also { addons.opened.tryEmit(Unit) } }
                catch (e: IOException) { if (Addons.cancelled(e)) throw e; addons.failed(from, s); if (s === all.last()) throw e; null }
            } ?: throw IOException("Nothing to play")
        }
}
