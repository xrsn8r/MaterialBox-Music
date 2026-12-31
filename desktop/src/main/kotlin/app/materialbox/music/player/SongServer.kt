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
import java.util.concurrent.atomic.AtomicLong
import app.materialbox.music.data.Addons
import app.materialbox.music.data.Begun
import app.materialbox.music.data.Quality
import java.util.concurrent.Executors

/**
 * Hands songs to mpv, which can only play from an address. It listens on this PC alone, under a secret path. Songs
 * come from the downloads, the ones played before, or the internet, where a broken connection is picked up again.
 */
class SongServer(private val source: SongSource, private val cache: SongCache, private val saved: (String) -> File?, private val quality: () -> Quality = { Quality.LOSSLESS }, private val savedAs: (String) -> Begun? = { null }, private val onKept: (String) -> Unit = {}) : AutoCloseable {
    private val secret = ByteArray(18).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    private val threads = Executors.newCachedThreadPool { Thread(it, "songs").apply { isDaemon = true } }
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        executor = threads
        createContext("/$secret/") { x -> try { answer(x) } catch (_: IOException) { /* mpv stopped listening */ } finally { x.close() } }
        start()
    }
    private val problems = ConcurrentHashMap<String, IOException>()

    /**
     * One time that a song is played. An addon can have several files of a song, and mpv asks for pieces of it again and
     * again, so everything it gets for one address comes from the same file, whatever is chosen or downloaded meanwhile.
     */
    private class Play(val quality: Quality) { @Volatile var file: File? = null; @Volatile var begun: Begun? = null; @Volatile var size = -1L; @Volatile var name: String? = null }
    private val plays = object : LinkedHashMap<String, Play>() { override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Play>?) = size > 100 }
    private val count = AtomicLong()
    private fun play(n: String) = synchronized(plays) { plays.getOrPut(n) { Play(quality()) } }

    /** A new address each time, for playing it once. */
    fun url(id: String) = "http://127.0.0.1:${server.address.port}/$secret/${URLEncoder.encode(id, Charsets.UTF_8)}?${count.incrementAndGet()}"
    /** The song's file on this PC, if it's here as a whole. */
    fun local(id: String, quality: Quality = quality()): File? = saved(id) ?: played(id, quality)
    /** The song as it was played before in this quality. */
    fun played(id: String, quality: Quality): File? = cache.file(name(id, quality))
    private fun name(id: String, quality: Quality) = if (!id.startsWith(Addons.PREFIX)) id else if (quality == Quality.LOSSLESS) "$id best" else "$id ${quality.name}"
    /** What was kept of the song doesn't play. */
    fun forget(id: String) { Quality.entries.forEach { cache.forget(name(id, it)) }; cache.forget("$id less") }
    /** Why the song couldn't be opened the last time. */
    fun problem(id: String): IOException? = problems[id]

    private fun answer(x: HttpExchange) {
        val id = URLDecoder.decode(x.requestURI.rawPath.substringAfterLast('/'), Charsets.UTF_8)
        val asked = x.requestHeaders.getFirst("Range")?.let { Regex("""bytes=(\d+)-(\d*)""").find(it) }
        val from = asked?.groupValues?.get(1)?.toLongOrNull() ?: 0
        val play = play(x.requestURI.rawQuery.orEmpty()); val name = play.name ?: name(id, play.quality)
        val file = when {
            !id.startsWith(Addons.PREFIX) -> local(id)
            play.begun != null -> cache.file(name)?.takeIf { it.length() == play.size }
            else -> (play.file?.takeIf { it.isFile } ?: local(id, play.quality)).also { play.file = it }
        }
        if (file != null) return fromDisk(x, file, asked != null, from)
        val opened = try { source.open(id, from, play.quality, play.begun ?: if (from > 0) savedAs(id) else null) } catch (e: IOException) {
            if (e is Refused && e.code == 416) return x.sendResponseHeaders(416, -1)
            // Better in another quality than not at all.
            if (play.begun == null) Quality.entries.reversed().firstNotNullOfOrNull { played(id, it) }?.let { play.file = it; return fromDisk(x, it, asked != null, from) }
            problems[id] = e
            return x.sendResponseHeaders(502, -1)
        }
        problems.remove(id)
        play.begun = opened.file
        var answer = opened.answer
        try {
            val left = answer.body.contentLength()
            // A server that ignored the range gave the length of the whole song.
            val size = answer.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: if (left >= 0) (if (answer.code == 206) from + left else left) else -1
            head(x, asked != null, from, size)
            play.size = size
            // Next time there may be a lossless one after all.
            val keep = cache.collect(if (opened.less) "$id less".also { play.name = it } else name, size)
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
                answer = source.open(id, at, play.quality, play.begun).answer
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
