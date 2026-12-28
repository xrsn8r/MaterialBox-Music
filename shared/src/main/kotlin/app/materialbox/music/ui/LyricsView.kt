package app.materialbox.music.ui

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LongState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.materialbox.music.data.FoundLyrics
import app.materialbox.music.data.LyricLine
import app.materialbox.music.data.Lyrics
import app.materialbox.music.data.Song
import app.materialbox.music.data.attempt
import app.materialbox.music.player.NowPlaying
import kotlinx.coroutines.delay
import kotlin.math.abs

/** The song's lyrics, null while they're being looked up. Another number of [tries] looks again. */
@Composable
internal fun rememberLyrics(now: NowPlaying, song: Song, artist: String?, tries: Int = 0): Result<FoundLyrics>? {
    val container = LocalAppContainer.current
    val length = now.durationMs.takeIf { it > 0 } ?: song.durationMs
    val changes by container.lyrics.changes.collectAsStateWithLifecycle()
    val answer by produceState<Result<FoundLyrics>?>(null, song.id, song.title, artist, length > 0, tries, changes) {
        value = null
        // The length tells recordings apart, and is there as soon as the song has loaded.
        if (length <= 0) delay(4_000)
        value = if (artist == null) Result.success(FoundLyrics(null)) else attempt { container.lyrics.find(artist, song.title, song.album, length) }
    }
    return answer
}

@Composable
internal fun rememberArtist(song: Song): String? {
    val library by LocalAppContainer.current.library.state.collectAsStateWithLifecycle()
    return song.artist ?: library.album(song.albumId)?.artist
}

/** The words, following the song when their times are known. They're looked up only once they're to be seen. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LyricsView(now: NowPlaying, song: Song, onFind: () -> Unit) {
    val artist = rememberArtist(song)
    var tries by remember { mutableIntStateOf(0) }
    val got = rememberLyrics(now, song, artist, tries)
    val words = got?.getOrNull()?.lyrics
    val find: @Composable () -> Unit = { TextButton(onFind) { Text("Search lyrics", color = playerInk) } }
    when {
        got == null -> Centred { LoadingIndicator(color = playerInk) }
        got.isFailure -> Centred { Say("Couldn't look up the lyrics", "Check your connection."); TextButton({ tries++ }) { Text("Try again", color = playerInk) } }
        words == null && got.getOrNull()?.unsure == true -> Centred { Say("Not sure about the lyrics", "Some were found, but they may be for another song."); find() }
        words == null -> Centred { Say("No lyrics for this song", if (artist == null) "The app doesn't know who it's by." else null); find() }
        words.instrumental -> Centred { Say("Just the music", "This one has no words."); find() }
        words.timed -> TimedLines(now, words, onFind)
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 28.dp, vertical = 28.dp)) {
            itemsIndexed(words.lines) { _, l -> Text(l.text, Modifier.padding(vertical = 3.dp), style = MaterialTheme.typography.titleLarge.copy(lineHeight = 30.sp), color = playerInk.copy(alpha = 0.9f)) }
            item { Source("Not timed. From ${words.source ?: "LRCLIB"}", onFind) }
        }
    }
}

@Composable
private fun Centred(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize().padding(horizontal = 40.dp), contentAlignment = Alignment.Center) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun Say(title: String, more: String?) {
    Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
    if (more != null) Text(more, style = MaterialTheme.typography.bodyMedium, color = Soft, textAlign = TextAlign.Center)
}

@Composable
private fun Source(text: String, onFind: () -> Unit, side: Dp = 0.dp) = Column(Modifier.padding(start = side, top = 24.dp)) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = Soft)
    TextButton(onFind, contentPadding = PaddingValues(0.dp)) { Text("Not the right ones?", color = playerInk) }
}

/** Which lines are being sung, as [Lyrics.singing] gives them. [onLook] gets the time in the song whenever that's looked at. */
@Composable
private fun rememberSinging(now: NowPlaying, words: Lyrics, onLook: (Long) -> Unit = {}): State<List<Int>> {
    val player = LocalAppContainer.current.player
    val lifecycle = LocalLifecycleOwner.current
    val sung = remember(words) { mutableStateOf(words.singing(player.positionMs, AHEAD_MS)) }
    LaunchedEffect(words, now.playing, now.songId) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val ms = player.positionMs; onLook(ms)
                sung.value = words.singing(ms, AHEAD_MS)
                // Sleeps until a line begins or ends. The limit is for when someone jumps to another part of the song.
                val begins = (words.lines.getOrNull((sung.value.lastOrNull() ?: -1) + 1)?.ms ?: Long.MAX_VALUE) - AHEAD_MS
                val ends = sung.value.dropLast(1).minOfOrNull { words.lines[it].end ?: Long.MAX_VALUE } ?: Long.MAX_VALUE
                delay((minOf(begins, ends) - ms).coerceIn(40, if (now.playing) 300 else 500))
            }
        }
    }
    return sung
}

/** A few lines around the one being sung, on a card in the cover's colour. The rest is a tap away. */
@Composable
internal fun LyricsCard(now: NowPlaying, words: Lyrics?, seed: Int, modifier: Modifier, onOpen: () -> Unit) {
    val color by animateColorAsState(remember(seed) { medium(seed) }, tween(600), label = "card")
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(color).clickable(onClickLabel = "Show lyrics", onClick = onOpen).padding(20.dp)) {
        Text("Lyrics preview", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        // Until they're found there's only the empty card.
        if (words == null) Spacer(Modifier.height(PreviewHeight)) else Preview(now, words)
        Box(Modifier.padding(top = 8.dp).height(36.dp).background(Color.White, CircleShape).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            Text("Show lyrics", style = MaterialTheme.typography.labelLarge, color = Night)
        }
    }
}

private val PreviewHeight = 156.dp

@Composable
private fun Preview(now: NowPlaying, words: Lyrics) {
    val style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, lineHeight = 30.sp, textDirection = TextDirection.Content)
    val sung by if (words.timed) rememberSinging(now, words) else remember(words) { mutableStateOf(emptyList()) }
    val line = sung.lastOrNull() ?: -1
    val list = rememberLazyListState(line.coerceAtLeast(0))
    LaunchedEffect(line, words) { list.animateScrollToItem(line.coerceAtLeast(0)) }
    LazyColumn(Modifier.fillMaxWidth().height(PreviewHeight).fadedEdges(), list, contentPadding = PaddingValues(top = 28.dp, bottom = PreviewHeight - 36.dp), userScrollEnabled = false) {
        itemsIndexed(words.lines) { i, l ->
            val ink by animateColorAsState(if (!words.timed || i <= line) Color.White else Night.copy(alpha = 0.85f), tween(350), label = "ink")
            if (l.text.isEmpty()) Dots(Modifier.padding(vertical = 5.dp).height(30.dp), if (i < line) 1f else 0f, ink)
            else Text(l.text, Modifier.fillMaxWidth().padding(vertical = 5.dp), style = style, color = ink)
        }
    }
}

/** As high as two short lines of text, and enough for a finger. */
internal val LyricsRow: Dp @Composable get() = with(LocalDensity.current) { 46.sp.toDp() }.coerceAtLeast(48.dp)

/** What's being sung, in small. It opens the lyrics, also those that can't be followed. Empty without any: the song's menu can search for them. */
@Composable
internal fun LyricsOnOneLine(now: NowPlaying, song: Song, shown: Boolean, modifier: Modifier, onOpen: () -> Unit) {
    val answer = if (shown) rememberLyrics(now, song, rememberArtist(song)) else null
    val found = answer?.getOrNull()
    val words = found?.lyrics?.takeIf { it.timed && it.lines.isNotEmpty() }
    val sung by if (words != null) rememberSinging(now, words) else remember { mutableStateOf(emptyList()) }
    val at = sung.lastOrNull() ?: -1
    // The number tells a line from the same words sung again.
    val line = when {
        words != null -> at to words.lines.getOrNull(at)?.text.orEmpty()
        answer != null && (answer.isFailure || found?.unsure == true || found?.lyrics?.instrumental == false) -> -1 to "Lyrics"
        else -> null
    }
    AnimatedContent(
        line, modifier.fillMaxWidth().height(LyricsRow).clip(MaterialTheme.shapes.small).clickable(line != null, "Show lyrics", Role.Button, onClick = onOpen),
        transitionSpec = { fadeIn(tween(300, 120)) togetherWith fadeOut(tween(180)) using null }, contentAlignment = Alignment.BottomStart, label = "line",
    ) { l ->
        Box(Modifier.fillMaxSize().padding(bottom = 4.dp), Alignment.BottomStart) {
            if (l != null && l.second.isEmpty()) Dots(Modifier.height(23.dp).semantics { contentDescription = "Lyrics" }, 0f)
            else if (l != null) Text(l.second, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium, fontSize = 17.sp, lineHeight = 21.sp, textDirection = TextDirection.Content), color = playerInk.copy(alpha = 0.85f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun TimedLines(now: NowPlaying, words: Lyrics, onFind: () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val player = LocalAppContainer.current.player
    val lifecycle = LocalLifecycleOwner.current
    val still = LocalPowerSave.current
    val at = remember(words) { mutableFloatStateOf(player.positionMs.toFloat()) }
    /** Two singers can be at it at once. */
    val looked = remember(words) { mutableLongStateOf(player.positionMs) }
    val sung by rememberSinging(now, words) { if (!now.playing) at.floatValue = it.toFloat(); looked.longValue = it }
    // The first of them stays at the top until it's over, unless the others would end up out of sight.
    val line = sung.lastOrNull()?.let { maxOf(sung.first(), it - 2) } ?: -1
    if (words.byWord && !still) LaunchedEffect(words, now.playing, now.songId) {
        if (now.playing) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { follow(words, at) { player.positionMs } }
    }
    val list = rememberLazyListState(line.coerceAtLeast(0))
    // Scrolling by hand is left alone for a few seconds.
    val dragging by list.interactionSource.collectIsDraggedAsState()
    var browsing by remember { mutableStateOf(false) }
    LaunchedEffect(dragging) { if (dragging) browsing = true else if (browsing) { delay(3_500); browsing = false } }
    LaunchedEffect(line, browsing) { if (!browsing) list.animateScrollToItem(line.coerceAtLeast(0)) }
    // With two singers, both sides leave some room, so it shows who sings what.
    val room = if (words.duet) maxWidth * 0.14f else 0.dp
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = maxHeight * 0.16f, bottom = maxHeight * 0.6f)) {
        itemsIndexed(words.lines) { i, l ->
            val far = sung.minOfOrNull { abs(i - it) } ?: (i + 1)
            Line(l, words.until(i), i in sung, room, if (browsing) 1 else far, looked, if (still) null else ({ at.floatValue + LEAD_MS })) { browsing = false; player.seekTo(l.ms) }
        }
        item { Source("Lyrics from ${words.source ?: "LRCLIB"}", onFind, side = 12.dp) }
    }
}

/** Light takes a moment to reach the eye, and lines feel late when they change exactly on time. */
private const val AHEAD_MS = 200L
/** The light over the words has a soft edge, so it needs less of that. */
private const val LEAD_MS = 60L

/** Moves [at] with the song, for every frame while words are sung. The [player]'s own steps are uneven, which would show in something that glides. */
internal suspend fun follow(words: Lyrics, at: MutableFloatState, player: () -> Long) {
    var before = 0L
    while (true) {
        val real = player()
        if (!words.sungAround(real)) { before = 0; at.floatValue = real.toFloat(); delay(50); continue }
        withInfiniteAnimationFrameNanos { t ->
            // 60 times a second is enough, also for a faster screen.
            if (t - before < 11_000_000) return@withInfiniteAnimationFrameNanos
            val guess = at.floatValue + (t - before) / 1e6f; val away = real - guess
            at.floatValue = if (before == 0L || abs(away) > 150) real.toFloat() else guess + away * 0.08f
            before = t
        }
    }
}

/** How bright the lines are that aren't sung now, from the ones next to it outwards. */
private val FADED = floatArrayOf(RESTING, 0.3f, 0.22f, 0.15f, 0.1f)

/** A part without words. The dots light up one after the other until the singing goes on. */
@Composable
private fun Dots(modifier: Modifier, gone: Float, ink: Color = playerInk) = Row(modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
    repeat(3) { i ->
        val light by animateFloatAsState(0.4f + 0.6f * (gone * 3 - i + 0.35f).coerceIn(0f, 1f), tween(300, easing = LinearEasing), label = "dot")
        Box(Modifier.size(8.dp).graphicsLayer { alpha = light }.background(ink, CircleShape))
    }
}

@Composable
private fun Line(line: LyricLine, until: Long, current: Boolean, room: Dp, far: Int, looked: LongState, /** The time in the song, or null when words don't light up one by one. */ at: (() -> Float)?, onClick: () -> Unit) {
    val light by animateFloatAsState(if (current) 1f else FADED[(far - 1).coerceIn(FADED.indices)], tween(350), label = "light")
    val size by animateFloatAsState(if (current) 1f else 0.95f, tween(350), label = "size")
    val text = remember(line) { SungText() }
    val frame = Modifier.fillMaxWidth().padding(start = if (line.guest) room else 0.dp, end = if (line.guest) 0.dp else room).clip(MaterialTheme.shapes.small).clickable(onClickLabel = "Play from here", onClick = onClick)
            .semantics { selected = current; if (line.text.isEmpty()) contentDescription = "No words here" }
            .padding(horizontal = 12.dp, vertical = 11.dp)
            .graphicsLayer { alpha = light; scaleX = size; scaleY = size; transformOrigin = TransformOrigin(if (line.guest) 1f else 0f, 0.5f) }
    if (line.text.isEmpty()) return Dots(frame.height(20.dp), if (!current || until <= line.ms) 0f else ((looked.longValue - line.ms) / (until - line.ms).toFloat()).coerceIn(0f, 1f))
    Text(
        line.text,
        frame.then(if (at != null && line.words.isNotEmpty()) Modifier.sung(line, until, text, accent(), { light }, at) else Modifier),
        style = MaterialTheme.typography.headlineMedium.copy(lineHeight = 36.sp, textDirection = TextDirection.Content), color = playerInk, textAlign = if (line.guest) TextAlign.End else TextAlign.Start, onTextLayout = { text.layout = it },
    )
}
