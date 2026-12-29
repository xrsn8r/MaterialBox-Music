package app.materialbox.music.ui

import app.materialbox.common.mix
import app.materialbox.common.pureBlack
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.AppContainer
import app.materialbox.music.data.Album
import app.materialbox.music.data.Liked
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.Playlist
import app.materialbox.music.data.Song
import app.materialbox.common.attempt
import coil3.compose.LocalPlatformContext
import com.materialkolor.hct.Hct
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/** One of the things at the top of Home: an album, a playlist, or else Liked Songs. */
internal data class Pick(val id: String, val title: String, val by: String?, val album: Album? = null, val playlist: Playlist? = null) {
    /** Why it's here. [last]: it's what was played last. */
    fun label(last: Boolean) = if (last) "Last played" else if (playlist != null) "Pinned" else if (album != null) "In your library" else "For you"
    val hasSongs get() = playlist == null || playlist.entries.any { it.song != null }

    companion object {
        const val LIKED = "liked"
        const val MOST = 8
        fun of(p: Playlist) = Pick("playlist:${p.id}", p.name, "Playlist", playlist = p)
        fun of(a: Album) = Pick(a.id, a.title, a.artist, album = a)

        /** Pure: what was played last comes first, then Liked Songs, the pinned playlists and more albums. [recent] holds ids of any of them. */
        fun choose(recent: List<String>, albums: List<Album>, playlists: List<Playlist>, liked: Boolean): List<Pick> {
            val stars = if (liked) Pick(LIKED, "Liked Songs", "Your stars") else null
            val known = albums.filter { it.id != MusicParser.LOOSE }.map { of(it) }
            val all = (known + playlists.map { of(it) } + listOfNotNull(stars)).associateBy { it.id }
            val played = recent.mapNotNull(all::get)
            return (played.take(1) + listOfNotNull(stars) + playlists.filter { it.pinned == true }.map { of(it) } + played.filter { it.album != null } + known).distinctBy { it.id }.take(MOST)
        }
    }
}

/** The colours a pick gives the app: a page that goes from [top] to [bottom], and everything on it. */
internal class Look(val seed: Int?, val scheme: ColorScheme, val top: Color, val bottom: Color) {
    companion object {
        /** Pure. Null stands for a cover without any colour. Pure black stays black where most of the page is, below the cover. */
        fun of(seed: Int?, dark: Boolean, black: Boolean): Look {
            val hct = Hct.fromInt(seed ?: GREY)
            fun tone(chroma: Double, tone: Double) = Color(Hct.from(hct.hue, if (seed == null) 0.0 else minOf(chroma, hct.chroma), tone).toInt())
            val top = if (dark) tone(38.0, if (black) 13.0 else 17.0) else tone(26.0, 88.0)
            val bottom = if (black) Color.Black else if (dark) tone(20.0, 7.0) else tone(12.0, 95.0)
            val s = ArtworkColors.scheme(seed ?: GREY, dark, colourless = seed == null).let { if (black) it.pureBlack() else it }
            return Look(seed, s.copy(background = bottom, surface = bottom, secondaryContainer = s.primaryContainer, onSecondaryContainer = s.onPrimaryContainer), top, bottom)
        }
        private const val GREY = 0xFF808080.toInt()
    }
}

/** The top of Home: which pick is shown, and how far the finger has moved to another one. The whole app wears its colours. */
@Stable
internal class Front {
    var picks by mutableStateOf<List<Pick>>(emptyList()); private set
    /** The pick that's shown, the one that's coming in, and how far that is: 1 when it has arrived from the right, -1 from the left. */
    var at by mutableIntStateOf(0); private set
    var other by mutableIntStateOf(0); private set
    var offset by mutableFloatStateOf(0f); private set
    /** The one it will be at once nothing moves any more. */
    var chosen by mutableIntStateOf(0); private set
    val looks = mutableStateMapOf<String, Look>()
    /** What the app looked like when it was closed. */
    var before by mutableStateOf<Look?>(null)
    val look get() = pick?.let { looks[it.id] } ?: before.takeIf { at == 0 }
    internal var scope: CoroutineScope? = null
    private var moving: Job? = null

    val pick get() = picks.getOrNull(at)
    val coming get() = if (offset == 0f) null else picks.getOrNull(other)

    /** Those around the one that's shown are kept ready. */
    val near: List<Pick> get() = if (picks.size < 2) picks else listOf(at, wrap(at + 1), wrap(at - 1), other).distinct().mapNotNull(picks::getOrNull)

    private fun wrap(i: Int) = i.mod(picks.size.coerceAtLeast(1))

    /** How far a pick is from the middle, in pages. Null when it isn't on the screen. */
    fun distance(id: String): Float? = when (id) { pick?.id -> -offset; coming?.id -> offset.sign - offset; else -> null }

    /** Takes over a new list. The pick that's shown stays, unless something else was played since. */
    fun update(new: List<Pick>) {
        if (new == picks) return
        val played = new.firstOrNull()?.id != picks.firstOrNull()?.id
        val shown = picks.getOrNull(chosen)?.id
        // The places have changed, so a move that isn't done yet arrives at once.
        moving?.cancel()
        picks = new
        at = if (played) 0 else new.indexOfFirst { it.id == shown }.coerceAtLeast(0)
        chosen = at; other = at; offset = 0f
    }

    /** Follows a finger that moved by this much of the page's width. */
    fun drag(by: Float) {
        moving?.cancel()
        if (picks.size < 2) return
        val to = (offset + by).coerceIn(-1f, 1f)
        if (to != 0f && to.sign != offset.sign) other = wrap(at + to.sign.toInt())
        chosen = at; offset = to
    }

    /** The finger let go, at this [speed] in pages per second. True when it goes on to another pick. */
    fun release(speed: Float): Boolean {
        if (offset == 0f) return false
        val on = if (abs(speed) > FLING) speed.sign == offset.sign else abs(offset) > ENOUGH
        settle(if (on) offset.sign else 0f)
        return on
    }

    /** Moves to a pick, whichever way is shorter, without passing the ones between. */
    fun go(id: String) {
        val to = picks.indexOfFirst { it.id == id }
        if (to < 0 || to == chosen) return
        if (offset != 0f) { moving?.cancel(); at = if (abs(offset) > 0.5f) other else at; offset = 0f; if (at == to) { chosen = at; return } }
        val right = (to - at).mod(picks.size) <= picks.size / 2
        other = to; settle(if (right) 1f else -1f)
    }

    fun next(by: Int) { picks.getOrNull(wrap(chosen + by))?.let { go(it.id) } }

    private fun settle(to: Float) {
        moving?.cancel()
        chosen = if (to == 0f) at else other
        moving = scope?.launch {
            animate(offset, to, animationSpec = tween(MOVE_MS, easing = Ease)) { v, _ -> offset = v }
            at = chosen; other = at; offset = 0f
        }
    }

    companion object {
        const val MOVE_MS = 420
        const val ENOUGH = 0.35f
        const val FLING = 1f
        private val Ease = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
    }
}

/** The songs of a pick that can be played now. */
internal fun AppContainer.songsOf(pick: Pick): List<Song> {
    pick.album?.let { return it.songs }
    val now = Liked.whereabouts(library.state.value.songs, addons.installed.value, offline.songs.value.filterValues { it.done }.keys)
    val kept = if (pick.playlist != null) pick.playlist.entries.mapNotNull { it.song } else liked.songs.value
    return kept.map(now).filter { it.second }.map { it.first }.distinctBy { it.id }
}

/** The cover a pick takes its colours from. */
@Composable
internal fun rememberPickCover(pick: Pick): String? {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val first = remember(pick) { pick.playlist?.entries?.firstNotNullOfOrNull { it.song } }
    return when {
        pick.playlist != null -> pick.playlist.cover ?: rememberCover(first?.let { state.album(it.albumId) }, first)
        else -> rememberCover(pick.album)
    }
}

/** Keeps [front] up to date, and gives [content] the colours of its pick. While that changes, they're mixed. */
@Composable
internal fun FrontTheme(front: Front, content: @Composable () -> Unit) {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val playlists by container.playlists.all.collectAsStateWithLifecycle()
    val liked by container.liked.songs.collectAsStateWithLifecycle()
    val picks = remember(state.loaded, state.error, state.albums, prefs?.recent, playlists, liked.isEmpty()) {
        if (state.loaded || state.error != null) Pick.choose(prefs?.recent.orEmpty(), state.albums, playlists, liked.isNotEmpty()) else emptyList()
    }
    val scope = rememberCoroutineScope()
    SideEffect { front.scope = scope }
    // At once the first time, or the page would be drawn without its cover for a moment.
    if (front.picks.isEmpty()) front.update(picks)
    LaunchedEffect(picks) { front.update(picks) }

    val context = LocalPlatformContext.current
    val dark = LocalDarkTheme.current; val black = LocalPureBlack.current; val base = MaterialTheme.colorScheme
    front.picks.forEach { pick -> key(pick.id) {
        val cover = rememberPickCover(pick)
        LaunchedEffect(cover, dark, black, base.primary) {
            val seed = if (cover != null) attempt { ArtworkColors.seed(context, cover) }.getOrNull() else if (pick.album != null) standInSeed(pick.title) else base.primary.toArgb()
            front.looks[pick.id] = withContext(Dispatchers.Default) { Look.of(seed, dark, black) }
        }
    } }

    // Until the cover has loaded, the colour it had last time.
    val before = remember(dark, black) { prefs?.homeColour?.let { Look.of(it.takeIf { c -> c != 0 }, dark, black) } }
    front.before = before
    val opening = front.picks.firstOrNull()?.let { front.looks[it.id] }
    LaunchedEffect(opening) { if (opening != null) container.settings.setHomeColour(opening.seed ?: 0) }

    // Every step redraws everything that uses the theme, so the finger gets a few of them and not one for each frame.
    val step by remember(front) { derivedStateOf { (abs(front.offset) * STEPS).roundToInt() } }
    val from = front.look?.scheme ?: base
    val to = front.coming?.let { front.looks[it.id] }?.scheme ?: from
    val scheme = remember(from, to, step) { if (step == 0) from else if (step == STEPS) to else mix(from, to, step / STEPS.toFloat()) }
    MaterialExpressiveTheme(colorScheme = scheme, motionScheme = MaterialTheme.motionScheme, shapes = MaterialTheme.shapes, typography = MaterialTheme.typography, content = content)
}

private const val STEPS = 6
