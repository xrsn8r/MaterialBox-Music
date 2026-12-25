package app.materialbox.music.data

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URLDecoder
import java.security.MessageDigest

/** Something to have TorBox fetch. */
sealed interface Addition {
    /** What identifies a torrent; null for web links. */
    val hash: String? get() = null

    data class Magnet(val link: String) : Addition {
        override val hash get() = Regex("""urn:btih:([0-9a-zA-Z]+)""").find(link)?.groupValues?.get(1)?.lowercase()
        val name: String? get() = Regex("""[?&]dn=([^&]+)""").find(link)?.groupValues?.get(1)?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
    }
    data class Web(val url: String) : Addition
    class Torrent(val name: String, val bytes: ByteArray) : Addition {
        override val hash by lazy {
            infoPart(bytes)?.let { part -> MessageDigest.getInstance("SHA-1").apply { update(bytes, part.first, part.last - part.first + 1) }.digest().joinToString("") { "%02x".format(it) } }
        }
    }

    companion object {
        private val MAGNET = Regex("""magnet:\?\S*xt=urn:btih:\S+""", RegexOption.IGNORE_CASE)
        private val WEB = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
        private val HASH = Regex("""[0-9a-fA-F]{40}""")

        /** Finds the link in pasted or shared text, which often has a title around it. */
        fun parse(text: String): Addition? = MAGNET.find(text)?.let { Magnet(it.value) }
            ?: WEB.find(text)?.let { Web(it.value) }
            ?: text.trim().takeIf(HASH::matches)?.let { Magnet("magnet:?xt=urn:btih:$it") }

        /** Null when it isn't a torrent file, or too large to be one. */
        fun readTorrent(name: String, from: InputStream): Torrent? {
            val out = ByteArrayOutputStream(); val part = ByteArray(64 * 1024)
            while (out.size() < MAX_TORRENT) { val n = from.read(part); if (n < 0) break; out.write(part, 0, n) }
            return out.toByteArray().takeIf(::isTorrent)?.let { Torrent(name, it) }
        }

        /** Torrent files are a dictionary with an "info" part; a web page saved by mistake isn't. */
        fun isTorrent(bytes: ByteArray) = bytes.size > 20 && bytes[0] == 'd'.code.toByte() && String(bytes, Charsets.ISO_8859_1).contains("4:info")

        /** Where the "info" value starts and ends. A torrent's hash is taken over exactly those bytes. */
        internal fun infoPart(b: ByteArray): IntRange? = runCatching {
            fun text(at: Int): IntRange { // "4:info" at its digits: where the text itself is
                var i = at; var n = 0
                while (b[i] != ':'.code.toByte()) { require(b[i] in 48..57); n = n * 10 + (b[i] - 48); i++ }
                require(n >= 0 && i + n < b.size)
                return i + 1..i + n
            }
            fun end(at: Int): Int = when (b[at].toInt().toChar()) { // the position after the value at [at]
                'i' -> { var i = at; while (b[i] != 'e'.code.toByte()) i++; i + 1 }
                'l', 'd' -> { var i = at + 1; while (b[i] != 'e'.code.toByte()) i = end(i); i + 1 }
                else -> text(at).last + 1
            }
            var i = 1
            while (b[i] != 'e'.code.toByte()) {
                val key = text(i)
                val value = key.last + 1
                val next = end(value)
                if (String(b, key.first, key.last - key.first + 1, Charsets.ISO_8859_1) == "info") return@runCatching value until next
                i = next
            }
            null
        }.getOrNull()

        const val MAX_TORRENT = 10 * 1024 * 1024
    }
}

/** An addition TorBox is still working on. [progress] is null while it hasn't started. */
data class Arriving(val id: String, val name: String, val progress: Float? = null, val problem: String? = null)
