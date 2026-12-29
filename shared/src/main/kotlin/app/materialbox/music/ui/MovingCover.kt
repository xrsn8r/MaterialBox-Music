package app.materialbox.music.ui

import app.materialbox.common.LocalPowerSave
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.Album
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.Song
import app.materialbox.common.attempt
import java.io.File

/**
 * Plays a clip over and over without sound, filling its space. [onShown] is called with true at its first picture, and false
 * if it can't be played. While it plays, [onPicture] gets tiny pictures of it.
 */
internal typealias ClipPlayer = @Composable (clip: File, playing: Boolean, modifier: Modifier, onPicture: (suspend (Pixels) -> Unit)?, onShown: (Boolean) -> Unit) -> Unit

/** Tests put something here that needs no video decoder. */
internal val LocalClipPlayer = staticCompositionLocalOf<ClipPlayer> { { clip, playing, modifier, onPicture, onShown -> MovingClip(clip, playing, modifier, onPicture, onShown) } }

/** True while the player hides the page, so nothing moves there unseen. */
internal val LocalHidden = compositionLocalOf { false }

internal const val CLIP_FADE_MS = 500

/** The moving cover of an album or song: null until there is one, and for the many without. Only looks when [wanted]. */
@Composable
internal fun rememberClip(album: Album?, song: Song?, tall: Boolean, wanted: Boolean = true): File? {
    val container = LocalAppContainer.current
    val moving = container.moving ?: return null
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val on = prefs?.movingCovers == true && !LocalPowerSave.current
    val loose = (album?.id ?: song?.albumId) == MusicParser.LOOSE
    val artist = (album?.artist ?: song?.artist).orEmpty(); val title = if (loose) "" else (album?.title ?: song?.album).orEmpty()
    var clip by remember(artist, title, tall) { mutableStateOf(if (on) moving.seen(artist, title, tall) else null) }
    LaunchedEffect(artist, title, tall, on, wanted) { if (on && wanted && clip == null) clip = attempt { moving.find(artist, title, tall, container::mayLoadClips) }.getOrNull() }
    return clip.takeIf { on }
}

/** An album's cover that comes to life in place when it has a clip. */
@Composable
internal fun MovingCover(album: Album?, modifier: Modifier, shape: Shape, song: Song? = null, playing: Boolean = true) = Box(modifier.aspectRatio(1f)) {
    Cover(album, Modifier.fillMaxSize(), shape, song)
    val clip = rememberClip(album, song, tall = false) ?: return@Box
    var shown by remember(clip) { mutableStateOf(false) }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(CLIP_FADE_MS), label = "clip")
    // Never quite invisible: a video that isn't drawn at all doesn't start.
    LocalClipPlayer.current(clip, playing && !LocalHidden.current, Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.coerceAtLeast(0.01f); this.shape = shape; this.clip = true }, null) { shown = it }
}
