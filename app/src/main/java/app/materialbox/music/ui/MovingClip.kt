package app.materialbox.music.ui

import android.graphics.Matrix
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import java.io.File
import kotlinx.coroutines.delay

/** A player of its own, so the music's never notices. It rests while the app isn't on screen. */
@OptIn(UnstableApi::class)
@Composable
internal fun MovingClip(clip: File, playing: Boolean, modifier: Modifier, onPicture: (suspend (Pixels) -> Unit)?, onShown: (Boolean) -> Unit) = key(clip) {
    val context = LocalContext.current.applicationContext
    val tell by rememberUpdatedState(onShown)
    val view = remember { CroppedVideo(context) }
    val player = remember {
        ExoPlayer.Builder(context).setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(3_000, 6_000, 250, 500).build()).build().apply {
            volume = 0f
            repeatMode = Player.REPEAT_MODE_ONE
            setMediaItem(MediaItem.fromUri(clip.toUri()))
            setVideoTextureView(view)
        }
    }
    DisposableEffect(player) {
        player.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() = tell(true)
            override fun onPlayerError(error: PlaybackException) = tell(false)
            override fun onVideoSizeChanged(size: VideoSize) = view.fit(size.width, size.height)
        })
        onDispose { player.release() }
    }
    var onScreen by remember { mutableStateOf(false) }
    LifecycleStartEffect(player) { player.prepare(); onScreen = true; onStopOrDispose { onScreen = false; player.stop() } }
    LaunchedEffect(player, playing, onScreen) { player.playWhenReady = playing && onScreen }
    val look by rememberUpdatedState(onPicture)
    if (onPicture != null) LaunchedEffect(player, playing, onScreen) {
        // One picture more after it was paused, so what's shown fits.
        do { view.picture()?.let { look?.invoke(it) }; delay(ClipGlow.PAUSE_MS) } while (playing && onScreen)
    }
    AndroidView({ view }, modifier)
}

/** Fills its space with the middle of the video. */
private class CroppedVideo(context: android.content.Context) : TextureView(context) {
    private var wide = 0
    private var high = 0
    init { isOpaque = false }
    fun fit(width: Int, height: Int) { wide = width; high = height; crop() }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); crop() }
    private val small by lazy { createBitmap(ClipGlow.WIDTH, ClipGlow.WIDTH * 4 / 3) }
    /** What's on screen, very small. Null before there's anything. */
    fun picture(): Pixels? {
        if (!isAvailable || wide <= 0) return null
        getBitmap(small)
        return Pixels(IntArray(small.width * small.height).also { small.getPixels(it, 0, small.width, 0, 0, small.width, small.height) }, small.width, small.height)
    }
    private fun crop() {
        if (wide <= 0 || high <= 0 || width <= 0 || height <= 0) return
        val scale = maxOf(width / wide.toFloat(), height / high.toFloat())
        setTransform(Matrix().apply { setScale(wide * scale / width, high * scale / height, width / 2f, height / 2f) })
    }
}
