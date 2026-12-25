package app.materialbox.music.player

import app.materialbox.music.data.ReadTags
import app.materialbox.music.data.Tags
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Reads what songs say about themselves with a second, silent mpv, which closes after a minute without work. */
class TagReader(private val address: (String) -> String) : AutoCloseable {
    private var mpv: Mpv? = null
    private val events = LinkedBlockingQueue<String>()
    @Volatile private var used = 0L

    @Synchronized fun read(id: String): ReadTags? {
        val m = mpv?.takeIf { it.alive } ?: start()
        used = System.nanoTime()
        try {
            events.clear()
            m.command("loadfile", mapOf("url" to address(id), "flags" to "replace"))
            val until = System.nanoTime() + 40_000_000_000
            while (true) when (events.poll(until - System.nanoTime(), TimeUnit.NANOSECONDS)) {
                "file-loaded" -> break
                "error", null -> return null
            }
            val about = m.get("metadata") as? JsonObject
            val duration = m.get("duration")?.jsonPrimitive?.doubleOrNull ?: 0.0
            return ReadTags(tags(about.orEmpty().mapValues { it.value.jsonPrimitive.contentOrNull.orEmpty() }, (duration * 1000).toLong()), cover(m))
        } catch (e: IOException) {
            if (e !is Mpv.MpvException) { mpv?.close(); mpv = null }
            throw e
        } finally {
            used = System.nanoTime()
            runCatching { mpv?.command("stop") }
        }
    }

    private fun start(): Mpv {
        val m = Mpv(findMpv() ?: throw IOException(PlayerConnection.MISSING), listOf("--ao=null", "--vo=null", "--pause", "--audio-display=embedded-first", "--hwdec=no", "--media-controls=no".takeIf { isWindows } ?: "--mute=yes", "--cache=no")) { e ->
            when (e["event"]?.jsonPrimitive?.contentOrNull) {
                "file-loaded" -> events += "file-loaded"
                "end-file" -> if (e["reason"]?.jsonPrimitive?.contentOrNull == "error") events += "error"
            }
        }
        mpv = m
        Thread({
            while (m.alive) { Thread.sleep(20_000); synchronized(this) { if (System.nanoTime() - used > 60_000_000_000) { m.close(); if (mpv === m) mpv = null } } }
        }, "tags").apply { isDaemon = true }.start()
        return m
    }

    private fun cover(m: Mpv): ByteArray? {
        if ((m.get("track-list") as? JsonArray).orEmpty().none { it.jsonObject["type"]?.jsonPrimitive?.contentOrNull == "video" }) return null
        val shot = File.createTempFile("cover", ".jpg")
        try {
            // The picture is decoded a moment after the song is opened.
            repeat(40) {
                if (runCatching { m.command("screenshot-to-file", shot.absolutePath, "video") }.isSuccess && shot.length() > 0) return shot.readBytes()
                Thread.sleep(25)
            }
            return null
        } finally { shot.delete() }
    }

    @Synchronized override fun close() { mpv?.close(); mpv = null }

    companion object {
        /** The same names in every kind of file, thanks to mpv. */
        fun tags(about: Map<String, String>, durationMs: Long): Tags {
            val by = about.mapKeys { it.key.lowercase().replace(' ', '_') }
            fun text(vararg names: String) = names.firstNotNullOfOrNull { by[it]?.trim()?.ifEmpty { null } }
            /** "3/12" is the third of twelve. */
            fun number(vararg names: String) = text(*names)?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 }
            return Tags(
                text("title"), text("artist"), text("album"), text("album_artist", "albumartist"),
                text("date", "year", "originaldate", "tyer")?.let { Regex("""\d{4}""").find(it)?.value?.toInt() }?.takeIf { it in 1000..9999 },
                number("track", "tracknumber"), number("disc", "discnumber"), durationMs.coerceAtLeast(0),
            )
        }
    }
}
