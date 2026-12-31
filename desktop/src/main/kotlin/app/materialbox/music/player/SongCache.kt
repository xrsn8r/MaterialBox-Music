package app.materialbox.music.player

import java.io.File
import java.io.RandomAccessFile
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** Songs you've played stay on the PC, up to [limit], so hearing one again needs no internet. The ones not heard for longest go first. */
class SongCache(private val dir: File, private val limit: Long) {
    private val writing = ConcurrentHashMap<String, Part>()

    init { dir.mkdirs(); dir.listFiles()?.filter { it.name.endsWith(PART) }?.forEach { it.delete() } }

    val bytes: Long get() = dir.listFiles().orEmpty().sumOf { it.length() }
    private fun name(id: String): String = URLEncoder.encode(id, Charsets.UTF_8).let { if (it.length <= 120) it else it.take(80) + "-" + sha(it) }
    private fun sha(s: String) = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    fun file(id: String): File? = File(dir, name(id)).takeIf { it.isFile }?.also { it.setLastModified(System.currentTimeMillis()) }

    /** Where the pieces of a song are collected while it's played. It counts as kept once every piece is there. */
    fun collect(id: String, size: Long): Part? {
        if (size <= 0 || size > limit / 4) return null
        return writing.compute(id) { _, old -> old?.takeIf { it.size == size } ?: runCatching { Part(id, size) }.getOrNull() }
    }

    fun forget(id: String) { writing.remove(id); File(dir, name(id)).delete() }
    fun clear() { writing.clear(); dir.listFiles()?.forEach { it.delete() } }

    inner class Part(private val id: String, val size: Long) {
        private val temp = File(dir, name(id) + PART)
        private var file: RandomAccessFile? = RandomAccessFile(temp, "rw").apply { setLength(0) }
        private val have = ArrayList<LongRange>()

        /** True when this was the last missing piece. */
        @Synchronized fun write(at: Long, buffer: ByteArray, count: Int): Boolean {
            val out = file ?: return false
            try { out.seek(at); out.write(buffer, 0, count) } catch (_: java.io.IOException) { drop(); return false }
            var start = at; var end = at + count
            have.removeAll { r -> (r.first <= end && r.last + 1 >= start).also { if (it) { start = minOf(start, r.first); end = maxOf(end, r.last + 1) } } }
            have += start until end
            if (start > 0 || end < size) return false
            drop()
            File(dir, name(id)).let { it.delete(); if (!temp.renameTo(it)) { temp.delete(); return false } }
            trim()
            return true
        }

        private fun drop() { runCatching { file?.close() }; file = null; writing.remove(id, this) }
    }

    private fun trim() {
        val all = dir.listFiles().orEmpty().filter { !it.name.endsWith(PART) }.sortedByDescending { it.lastModified() }
        var sum = 0L
        for (f in all) { sum += f.length(); if (sum > limit) f.delete() }
    }

    private companion object { const val PART = ".part" }
}
