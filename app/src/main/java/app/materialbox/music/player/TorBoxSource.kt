package app.materialbox.music.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import app.materialbox.music.data.FileRef

/**
 * A song's lasting address, "torbox://torrent/812/3". The player and its cache only ever see this one;
 * the real link behind it changes every few hours.
 */
fun songUri(id: String): Uri = "torbox://${id.replace(':', '/')}".toUri()
private fun refOf(uri: Uri): FileRef? = FileRef.parse("${uri.host}:${uri.pathSegments.joinToString(":")}")

/** Reads torbox:// addresses by looking up the link behind them, with one fresh link if the old one was refused. */
@OptIn(UnstableApi::class)
class TorBoxSource(private val upstream: DataSource, private val links: Links) : DataSource {
    class Factory(private val upstream: DataSource.Factory, private val links: Links) : DataSource.Factory {
        override fun createDataSource() = TorBoxSource(upstream.createDataSource(), links)
    }

    private var uri: Uri? = null

    override fun open(spec: DataSpec): Long {
        val ref = refOf(spec.uri) ?: error("Not a TorBox address")
        uri = spec.uri
        fun attempt() = upstream.open(spec.buildUpon().setUri(links.get(ref)).build())
        return try {
            attempt()
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            if (!Links.refused(e.responseCode)) throw e
            upstream.close()
            links.forget(ref)
            attempt()
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int) = upstream.read(buffer, offset, length)
    /** The lasting address, so the link with its access key never ends up in logs or the cache. */
    override fun getUri() = uri
    override fun getResponseHeaders() = upstream.responseHeaders
    override fun close() { uri = null; upstream.close() }
    override fun addTransferListener(listener: TransferListener) = upstream.addTransferListener(listener)
}
