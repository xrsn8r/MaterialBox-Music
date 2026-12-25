package app.materialbox.music.player

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.nio.channels.Channels
import java.nio.file.Files
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Hands songs to mpv, which can only play from an address. It listens on this PC alone, under a secret path. Songs
 * come from the downloads, the ones played before, or the internet, where a broken connection is picked up again.
 */
class SongServer(private val source: SongSource, private val cache: SongCache, private val saved: (String) -> File?, private val onKept: (String) -> Unit = {}) : AutoCloseable {
    private val secret = ByteArray(18).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    private val threads = Executors.newCachedThreadPool { Thread(it, "songs").apply { isDaemon = true } }
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        executor = threads
        createContext("/$secret/") { x -> try { answer(x) } catch (_: IOException) { /* mpv stopped listening */ } finally { x.close() } }
        start()
    }
    private val problems = ConcurrentHashMap<String, IOException>()

    fun url(id: String) = "http://127.0.0.1:${server.address.port}/$secret/${URLEncoder.encode(id, Charsets.UTF_8)}"
    /** The song's file on this PC, if it's here as a whole. */
    fun local(id: String): File? = saved(id) ?: cache.file(id)
    /** Why the song couldn't be opened the last time. */
    fun problem(id: String): IOException? = problems[id]

    private fun answer(x: HttpExchange) {
        val id = URLDecoder.decode(x.requestURI.rawPath.substringAfterLast('/'), Charsets.UTF_8)
        val asked = x.requestHeaders.getFirst("Range")?.let { Regex("""bytes=(\d+)-(\d*)""").find(it) }
        val from = asked?.groupValues?.get(1)?.toLongOrNull() ?: 0
        val file = local(id)
        if (file != null) return fromDisk(x, file, asked != null, from)
        val opened = try { source.open(id, from) } catch (e: IOException) {
            if (e is Refused && e.code == 416) return x.sendResponseHeaders(416, -1)
            problems[id] = e
            return x.sendResponseHeaders(502, -1)
        }
        problems.remove(id)
        var answer = opened
        try {
            val left = answer.body.contentLength()
            // A server that ignored the range gave the length of the whole song.
            val size = answer.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: if (left >= 0) (if (answer.code == 206) from + left else left) else -1
            head(x, asked != null, from, size)
            val keep = cache.collect(id, size)
            val buffer = ByteArray(64 * 1024)
            var at = from
            var tries = 0
            val out = x.responseBody
            while (size < 0 || at < size) {
                val n = try { answer.body.byteStream().read(buffer) } catch (e: IOException) { if (size < 0) throw e else -1 }
                if (n > 0) {
                    tries = 0
                    val done = keep?.write(at, buffer, n) == true
                    out.write(buffer, 0, n); at += n
                    if (done) onKept(id)
                    continue
                }
                if (size < 0) break
                // Cut off halfway: carry on where it stopped.
                answer.close()
                if (++tries > 4) throw IOException("The connection keeps breaking")
                Thread.sleep(500L * tries)
                answer = source.open(id, at)
            }
            out.close()
        } finally { answer.close() }
    }

    private fun head(x: HttpExchange, ranged: Boolean, from: Long, size: Long) {
        x.responseHeaders.add("Content-Type", "application/octet-stream")
        if (size >= 0) {
            x.responseHeaders.add("Accept-Ranges", "bytes")
            if (ranged) x.responseHeaders.add("Content-Range", "bytes $from-${size - 1}/$size")
        }
        val left = size - from
        x.sendResponseHeaders(if (ranged && size >= 0) 206 else 200, if (size < 0) 0 else if (left == 0L) -1 else left)
    }

    private fun fromDisk(x: HttpExchange, file: File, ranged: Boolean, from: Long) {
        // Opened like this, a download can still be removed on Windows while it plays.
        Files.newByteChannel(file.toPath()).use { f ->
            val size = f.size()
            if (from >= size) { x.sendResponseHeaders(416, -1); return }
            head(x, ranged, from, size)
            f.position(from)
            val songs = Channels.newInputStream(f); val buffer = ByteArray(64 * 1024)
            x.responseBody.use { out -> while (true) { val n = songs.read(buffer); if (n < 0) break; out.write(buffer, 0, n) } }
        }
    }

    override fun close() { server.stop(0); threads.shutdownNow() }
}
