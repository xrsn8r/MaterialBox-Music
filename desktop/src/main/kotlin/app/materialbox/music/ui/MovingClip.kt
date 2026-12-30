package app.materialbox.music.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import app.materialbox.common.attempt
import app.materialbox.music.player.findMpv
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

/** The pictures of a clip, over and over. mpv decodes them and waits by itself whenever nobody reads on. */
internal class ClipPictures(mpv: String, private val clip: File, private val side: Int = SIDE) : AutoCloseable {
    /** Asked for first, since the pictures themselves come without any times. */
    val perSecond: Double = run {
        val p = ProcessBuilder(mpv, "--no-config", "--load-scripts=no", "--vo=null", "--ao=null", "--no-audio", "--frames=1", "--term-status-msg=", "--term-playing-msg=fps=\${container-fps}", clip.absolutePath).redirectErrorStream(true).start()
        p.outputStream.close()
        val told = p.inputStream.bufferedReader().readText(); p.waitFor(5, TimeUnit.SECONDS); p.destroy()
        Regex("fps=([0-9.]+)").find(told)?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it in 5.0..61.0 } ?: 30.0
    }
    private val process = ProcessBuilder(
        mpv, "--no-config", "--load-scripts=no", "--no-terminal", "--no-audio", "--sid=no", "--loop-file=inf",
        "--vf=scale=$side:$side,format=bgra", "--ovc=rawvideo", "--of=rawvideo", "--o=-", clip.absolutePath,
    ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    private val pictures = DataInputStream(process.inputStream)

    /** Blocks until the next one is there. */
    fun next(into: ByteArray) = pictures.readFully(into)
    override fun close() { process.destroyForcibly() }

    companion object { const val SIDE = 640 }
}

@Composable
internal fun MovingClip(clip: File, playing: Boolean, modifier: Modifier, onPicture: (suspend (Pixels) -> Unit)?, onShown: (Boolean) -> Unit) = key(clip) {
    val tell by rememberUpdatedState(onShown); val going by rememberUpdatedState(playing)
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(Unit) {
        attempt { play(clip, { snapshotFlow { going }.first { it } }) { if (picture == null) tell(true); picture = it } }.onFailure { tell(false) }
    }
    Canvas(modifier) { picture?.let { drawImage(it, IntOffset.Zero, IntSize(it.width, it.height), dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Medium) } }
}

private suspend fun play(clip: File, mayGoOn: suspend () -> Unit, show: (ImageBitmap) -> Unit): Unit = coroutineScope {
    mayGoOn()
    val source = withContext(Dispatchers.IO) { ClipPictures(findMpv() ?: throw EOFException(), clip) }
    // A read that waits for a picture only ends together with mpv.
    launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { source.close() } }
    try {
        val info = ImageInfo(ClipPictures.SIDE, ClipPictures.SIDE, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
        val bytes = ByteArray(info.computeMinByteSize())
        // Taking turns, so the one on the screen isn't written to.
        val two = List(2) { Bitmap().also { b -> b.allocPixels(info) } }; val shown = two.map { it.asComposeImageBitmap() }
        val step = (1_000_000_000 / source.perSecond).toLong(); var due = System.nanoTime(); var i = 0
        while (true) {
            mayGoOn()
            withContext(Dispatchers.IO) { source.next(bytes) }
            val wait = due - System.nanoTime()
            if (wait > 0) delay(wait / 1_000_000) else if (wait < -200_000_000) due = System.nanoTime()
            two[i].installPixels(bytes); show(shown[i])
            i = 1 - i; due += step
        }
    } finally { source.close() }
}
