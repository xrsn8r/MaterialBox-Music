package app.materialbox.music.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import app.materialbox.music.data.AddonException
import app.materialbox.music.data.Addons
import app.materialbox.music.data.Begun
import app.materialbox.music.data.Quality
import java.io.IOException

/** An addon song's lasting address, "addon://KEY/ID". */
fun addonUri(id: String): Uri = "addon://${id.removePrefix(Addons.PREFIX).replace(':', '/')}".toUri()

/** The address a song is played from and kept under, wherever it comes from. */
fun lastingUri(id: String): Uri = if (id.startsWith(Addons.PREFIX)) addonUri(id) else songUri(id)

/** The other way around. */
fun addonSong(uri: Uri): String = "${Addons.PREFIX}${uri.authority}:${uri.lastPathSegment}"

/**
 * Sends each address where it belongs: songs from addons straight to the web, the rest to [others]. The player has one
 * of these for each time it plays a song, which stays with the file it began with. [saving] is for downloads, which can go on days later.
 */
@OptIn(UnstableApi::class)
class AddonSource(private val upstream: DataSource, private val others: DataSource, private val addons: Addons, private val saving: Boolean, private val quality: () -> Quality) : DataSource {
    class Factory(private val upstream: DataSource.Factory, private val others: DataSource.Factory, private val addons: Addons, private val saving: Boolean, private val quality: () -> Quality) : DataSource.Factory {
        override fun createDataSource() = AddonSource(upstream.createDataSource(), others.createDataSource(), addons, saving, quality)
    }

    private var uri: Uri? = null
    private var open: DataSource? = null
    private var begun: Begun? = null

    override fun open(spec: DataSpec): Long {
        if (spec.uri.scheme != "addon") { open = others; return others.open(spec) }
        if (last != spec.uri) begun = null
        uri = spec.uri; last = spec.uri; open = upstream
        val id = addonSong(spec.uri); val halfway = spec.position > 0
        // Halfway through, only the file the song began with will do.
        val same = begun.takeIf { !saving } ?: if (halfway) addons.savedAs(id) else null
        val wanted = quality()
        fun attempt(from: String, fresh: Boolean): Long {
            val all = addons.streams(from, wanted, fresh, same?.what).let { if (halfway) it.take(1) else it }
            all.forEachIndexed { i, s ->
                try {
                    val size = upstream.open(spec.buildUpon().setUri(s.url).setHttpRequestHeaders(spec.httpRequestHeaders + s.headers).build())
                    val file = Begun(from, s.what)
                    if (!saving) begun = file else if (!halfway) addons.setSavedAs(id, file)
                    addons.opened.tryEmit(Unit)
                    return size
                } catch (e: HttpDataSource.HttpDataSourceException) { addons.failed(from, s); if (i == all.lastIndex) throw e; upstream.close() }
            }
            throw IOException("Nothing to play")
        }
        val from = same?.copy ?: if (halfway) addons.standIn(id) ?: id else addons.copy(id, wanted)
        var broken: IOException = try { return attempt(from, false) } catch (e: HttpDataSource.InvalidResponseCodeException) { if (e.responseCode == 416) throw e else e }
            catch (e: AddonException) { if (e.gone || e.broken) e else throw e }
        upstream.close()
        // The link may just be old. Failing that, the song may well be there a second time, on another album.
        try { return attempt(from, true) } catch (e: IOException) { upstream.close(); if (gone(e)) broken = e else if (e !is AddonException && e !is HttpDataSource.InvalidResponseCodeException) throw e }
        if (halfway || same != null) throw broken
        for (other in listOf(id) + addons.others(id)) if (other != from) try {
            return attempt(other, false).also { addons.setStandIn(id, other.takeIf { it != id }) }
        } catch (_: HttpDataSource.HttpDataSourceException) { upstream.close() } catch (_: AddonException) { upstream.close() }
        throw addons.verdict(id, broken)
    }
    private var last: Uri? = null

    override fun read(buffer: ByteArray, offset: Int, length: Int) = open!!.read(buffer, offset, length)
    override fun getUri() = uri ?: open?.uri
    override fun getResponseHeaders() = open?.responseHeaders.orEmpty()
    override fun close() { uri = null; val o = open; open = null; o?.close() }
    override fun addTransferListener(listener: TransferListener) { upstream.addTransferListener(listener); others.addTransferListener(listener) }
}

/** Whether the song isn't there any more. */
@OptIn(UnstableApi::class)
internal fun gone(e: Throwable) = generateSequence(e) { it.cause }.any { it is HttpDataSource.InvalidResponseCodeException && Links.gone(it.responseCode) || Links.gone(it) }
