package app.materialbox.music

import android.media.AudioTrack
import android.os.SystemClock
import java.nio.ByteBuffer
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowAudioTrack

/** A speaker that takes as long as a real one. The usual stand-in swallows a whole album at once. */
@Implements(AudioTrack::class)
class RealTimeSpeaker : ShadowAudioTrack() {
    @RealObject private lateinit var track: AudioTrack
    private var written = 0L
    private var played = 0.0
    private var since: Long? = null

    @Synchronized private fun at(): Long {
        since?.let { val now = SystemClock.uptimeMillis(); played = minOf(written.toDouble(), played + (now - it) * track.sampleRate / 1000.0); since = now }
        return played.toLong()
    }

    @Implementation protected override fun native_write_native_bytes(audioData: ByteBuffer, positionInBytes: Int, sizeInBytes: Int, format: Int, blocking: Boolean): Int = synchronized(this) {
        val width = track.format.frameSizeInBytes; val room = (track.bufferSizeInFrames - (written - at())).coerceAtLeast(0) * width
        val n = minOf(room, sizeInBytes.toLong()).toInt(); if (n == 0) return 0
        super.native_write_native_bytes(audioData, positionInBytes, n, format, blocking).also { written += it / width }
    }
    @Implementation protected override fun getPlaybackHeadPosition() = at().toInt()
    /** Not every speaker knows the exact time of what it plays. */
    @Implementation protected fun native_get_timestamp(longArray: LongArray): Int = AudioTrack.ERROR_INVALID_OPERATION
    @Implementation protected fun native_start() { synchronized(this) { since = SystemClock.uptimeMillis() } }
    @Implementation protected fun native_pause() { synchronized(this) { at(); since = null } }
    @Implementation protected override fun flush() { synchronized(this) { written = 0; played = 0.0 }; super.flush() }
}
