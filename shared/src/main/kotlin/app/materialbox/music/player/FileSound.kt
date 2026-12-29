package app.materialbox.music.player

import app.materialbox.music.data.Song
import kotlin.math.abs
import kotlin.math.roundToInt

/** How good the file is that plays. */
data class FileSound(val codec: String, val lossless: Boolean, val hiRes: Boolean = false, val kbps: Int? = null, /** It reaches a USB device exactly as it is in the file. */ val exact: Boolean = false) {
    /** From 1 to 3, or null when nobody knows. */
    val level: Int? get() = if (lossless) 3 else kbps?.let { if (it >= 200) 2 else 1 }
    val label: String get() = if (lossless) (if (hiRes) "Hi-Res lossless" else "Lossless") + (if (exact) ", bit-perfect" else "") else kbps?.let { "$it kbps" } ?: codec

    companion object {
        private val WHOLE = setOf("FLAC", "WAV", "ALAC", "AIFF", "AIF", "APE", "WV", "DSF")
        private val COMMON = listOf(64, 96, 128, 160, 192, 224, 256, 320)

        /** Pure: what the player [heard] while it decoded, filled in with what the library knows about the file. */
        fun of(song: Song, lengthMs: Long, heard: FileSound?): FileSound? {
            val format = song.format.uppercase()
            // The size only says something about the song's own file, not about one that an addon chose.
            val rate = if (!song.fromAddon && song.size > 0 && lengthMs > 1_000) near((song.size * 8.0 / lengthMs).roundToInt()) else null
            if (heard != null) return if (heard.lossless || heard.kbps != null) heard else heard.copy(kbps = rate)
            if (format.isBlank() || song.fromAddon) return null
            return if (format in WHOLE) FileSound(format, true) else FileSound(format, false, kbps = rate)
        }

        /** Pure: 319 is 320, but 245 stays 245. */
        fun near(kbps: Int) = COMMON.firstOrNull { abs(it - kbps) <= it * 0.03 } ?: kbps
    }
}
