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
import java.io.IOException

/** An addon song's lasting address, "addon://KEY/ID". */
fun addonUri(id: String): Uri = "addon://${id.removePrefix(Addons.PREFIX).replace(':', '/')}".toUri()

/** The address a song is played from and kept under, wherever it comes from. */
fun lastingUri(id: String): Uri = if (id.startsWith(Addons.PREFIX)) addonUri(id) else songUri(id)

/** Sends each address where it belongs: songs from addons straight to the web, the rest to [others]. */
@OptIn(UnstableApi::class)
class AddonSource(private val upstream: DataSource, private val others: DataSource, private val addons: Addons) : DataSource {
    class Factory(private val upstream: DataSource.Factory, private val others: DataSource.Factory, private val addons: Addons) : DataSource.Factory {
        override fun createDataSource() = AddonSource(upstream.createDataSource(), others.createDataSource(), addons)
    }

    private var uri: Uri? = null
    private var open: DataSource? = null

    override fun open(spec: DataSpec): Long {
        if (spec.uri.scheme != "addon") { open = others; return others.open(spec) }
        uri = spec.uri; open = upstream
        val id = "${Addons.PREFIX}${spec.uri.authority}:${spec.uri.lastPathSegment}"
        fun attempt(from: String, fresh: Boolean): Long {
            // Halfway through, only the file the song began with will do.
            val all = addons.streams(from, fresh).let { if (spec.position > 0) it.take(1) else it }
            all.forEachIndexed { i, s ->
                try { return upstream.open(spec.buildUpon().setUri(s.url).setHttpRequestHeaders(spec.httpRequestHeaders + s.headers).build()).also { addons.worked(from, s); addons.opened.tryEmit(Unit) } }
                catch (e: HttpDataSource.HttpDataSourceException) { if (i == all.lastIndex) throw e; upstream.close() }
            }
            throw IOException("Nothing to play")
        }
        val from = addons.standIn(id) ?: id
        var broken: IOException = try { return attempt(from, false) } catch (e: HttpDataSource.InvalidResponseCodeException) { if (e.responseCode == 416) throw e else e }
            catch (e: AddonException) { if (e.gone || e.broken) e else throw e }
        upstream.close()
        // The link may just be old. Failing that, the song may well be there a second time, on another album.
        try { return attempt(from, true) } catch (e: IOException) { upstream.close(); if (gone(e)) broken = e else if (e !is AddonException && e !is HttpDataSource.InvalidResponseCodeException) throw e }
        // Halfway through a song another copy won't do: it isn't the same file.
        if (spec.position > 0) throw broken
        for (other in listOf(id) + addons.others(id)) if (other != from) try {
            return attempt(other, false).also { addons.setStandIn(id, other.takeIf { it != id }) }
        } catch (_: HttpDataSource.HttpDataSourceException) { upstream.close() } catch (_: AddonException) { upstream.close() }
        throw broken
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int) = open!!.read(buffer, offset, length)
    override fun getUri() = uri ?: open?.uri
    override fun getResponseHeaders() = open?.responseHeaders.orEmpty()
    override fun close() { uri = null; val o = open; open = null; o?.close() }
    override fun addTransferListener(listener: TransferListener) { upstream.addTransferListener(listener); others.addTransferListener(listener) }
}

/** Whether the song isn't there any more. */
@OptIn(UnstableApi::class)
internal fun gone(e: Throwable) = generateSequence(e) { it.cause }.any { it is HttpDataSource.InvalidResponseCodeException && Links.gone(it.responseCode) || Links.gone(it) }
