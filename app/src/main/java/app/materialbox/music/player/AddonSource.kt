package app.materialbox.music.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import app.materialbox.music.data.Addons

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
        fun attempt(fresh: Boolean) = addons.stream(id, fresh).let { s -> upstream.open(spec.buildUpon().setUri(s.url).setHttpRequestHeaders(spec.httpRequestHeaders + s.headers).build()) }
        return try {
            attempt(false).also { addons.opened.tryEmit(Unit) }
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            if (e.responseCode !in setOf(401, 403, 404, 410)) throw e
            upstream.close()
            attempt(true)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int) = open!!.read(buffer, offset, length)
    override fun getUri() = uri ?: open?.uri
    override fun getResponseHeaders() = open?.responseHeaders.orEmpty()
    override fun close() { uri = null; val o = open; open = null; o?.close() }
    override fun addTransferListener(listener: TransferListener) { upstream.addTransferListener(listener); others.addTransferListener(listener) }
}
