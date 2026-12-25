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
import app.materialbox.music.data.TorBox
import java.util.concurrent.ConcurrentHashMap

/**
 * A song's lasting address, "torbox://torrent/812/3". The player and its cache only ever see this one;
 * the real link behind it changes every few hours.
 */
fun songUri(id: String): Uri = "torbox://${id.replace(':', '/')}".toUri()
private fun refOf(uri: Uri): FileRef? = FileRef.parse("${uri.host}:${uri.pathSegments.joinToString(":")}")

/** Download links, asked for when first needed and reused until shortly before TorBox closes them. */
class Links(private val torbox: TorBox, private val now: () -> Long = System::currentTimeMillis) {
    private class Link(val url: String, val at: Long)
    private val known = ConcurrentHashMap<FileRef, Link>()

    fun get(ref: FileRef): String {
        known[ref]?.takeIf { now() - it.at < GOOD_FOR_MS }?.let { return it.url }
        return torbox.link(ref).also { known[ref] = Link(it, now()) }
    }

    fun forget(ref: FileRef) { known.remove(ref) }
    fun clear() = known.clear()

    private companion object { const val GOOD_FOR_MS = 150 * 60_000L } // TorBox: three hours
}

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
            if (e.responseCode !in REFUSED && e.responseCode < 500) throw e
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

    private companion object { val REFUSED = setOf(401, 403, 404, 410) }
}
