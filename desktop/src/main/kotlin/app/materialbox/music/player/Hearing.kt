package app.materialbox.music.player

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

/** Decodes a piece of a song as fast as it goes, for [Rhythm], with an mpv that writes it down instead of playing it. Blocks. */
fun hear(address: String, piece: Piece): FloatArray? {
    val file = File.createTempFile("mbmusic", ".pcm")
    try {
        val mpv = ProcessBuilder(findMpv() ?: return null, "--no-config", "--no-terminal", "--vid=no", "--sid=no", "--load-scripts=no", "--no-ytdl", "--ao=pcm", "--ao-pcm-file=${file.absolutePath}", "--ao-pcm-waveheader=no",
            "--audio-samplerate=${Rhythm.RATE}", "--audio-channels=mono", "--audio-format=s16", "--replaygain=no", "--hr-seek=yes", "--start=${piece.fromMs / 1000.0}", "--length=${piece.seconds}", "--network-timeout=30", address)
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        try { if (!mpv.waitFor(40, TimeUnit.SECONDS) || mpv.exitValue() != 0) return null } finally { mpv.destroyForcibly() }
        val s = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return FloatArray(s.remaining()) { s.get(it) / 32768f }.takeIf { it.isNotEmpty() }
    } finally { file.delete() }
}
