package app.materialbox.music.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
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

/** The words, following the song when their times are known. They're looked up only once this is opened. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LyricsView(now: NowPlaying, song: Song, onFind: () -> Unit) {
    val container = LocalAppContainer.current
    val length = now.durationMs.takeIf { it > 0 } ?: song.durationMs
    val library by container.library.state.collectAsStateWithLifecycle()
    val artist = song.artist ?: library.album(song.albumId)?.artist
    var tries by remember { mutableIntStateOf(0) }
    val changes by container.lyrics.changes.collectAsStateWithLifecycle()
    val answer by produceState<Result<FoundLyrics>?>(null, song.id, song.title, artist, length > 0, tries, changes) {
        value = null
        // The length tells recordings apart, and is there as soon as the song has loaded.
        if (length <= 0) delay(4_000)
        value = if (artist == null) Result.success(FoundLyrics(null)) else attempt { container.lyrics.find(artist, song.title, song.album, length) }
    }
    val got = answer
    val words = got?.getOrNull()?.lyrics
    val find: @Composable () -> Unit = { TextButton(onFind) { Text("Search lyrics", color = Color.White) } }
    when {
        got == null -> Centred { LoadingIndicator(color = Color.White) }
        got.isFailure -> Centred { Say("Couldn't look up the lyrics", "Check your connection."); TextButton({ tries++ }) { Text("Try again", color = Color.White) } }
        words == null && got.getOrNull()?.unsure == true -> Centred { Say("Not sure about the lyrics", "Some were found, but they may be for another song."); find() }
        words == null -> Centred { Say("No lyrics for this song", if (artist == null) "The app doesn't know who it's by." else null); find() }
        words.instrumental -> Centred { Say("Just the music", "This one has no words."); find() }
        words.timed -> TimedLines(now, words, onFind)
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 28.dp, vertical = 28.dp)) {
            itemsIndexed(words.lines) { _, l -> Text(l.text, Modifier.padding(vertical = 3.dp), style = MaterialTheme.typography.titleLarge.copy(lineHeight = 30.sp), color = Color.White.copy(alpha = 0.9f)) }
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
    TextButton(onFind, contentPadding = PaddingValues(0.dp)) { Text("Not the right ones?", color = Color.White) }
}

@Composable
private fun TimedLines(now: NowPlaying, words: Lyrics, onFind: () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val player = LocalAppContainer.current.player
    val lifecycle = LocalLifecycleOwner.current
    val still = LocalPowerSave.current
    var line by remember(words) { mutableIntStateOf(words.at(player.positionMs + AHEAD_MS)) }
    var sung by remember(words) { mutableIntStateOf(words.lines.getOrNull(line)?.sung(player.positionMs + AHEAD_MS) ?: 0) }
    LaunchedEffect(words, now.playing, now.songId, still) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val at = player.positionMs + AHEAD_MS
                val i = words.at(at); val here = words.lines.getOrNull(i)
                sung = if (still) here?.words?.size ?: 0 else here?.sung(at) ?: 0
                line = i
                // Sleeps until the next line or word. The limit is for when someone jumps to another part of the song.
                val next = minOf(words.lines.getOrNull(i + 1)?.ms ?: Long.MAX_VALUE, here?.words?.getOrNull(sung)?.ms ?: Long.MAX_VALUE)
                delay((next - at).coerceIn(40, if (now.playing) 300 else 500))
            }
        }
    }
    val list = rememberLazyListState(line.coerceAtLeast(0))
    // Scrolling by hand is left alone for a few seconds.
    val dragging by list.interactionSource.collectIsDraggedAsState()
    var browsing by remember { mutableStateOf(false) }
    LaunchedEffect(dragging) { if (dragging) browsing = true else if (browsing) { delay(3_500); browsing = false } }
    LaunchedEffect(line, browsing) { if (!browsing) list.animateScrollToItem(line.coerceAtLeast(0)) }
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = maxHeight * 0.16f, bottom = maxHeight * 0.6f)) {
        itemsIndexed(words.lines) { i, l ->
            val far = abs(i - line)
            Line(l, i == line, if (i == line) sung else 0, if (still || browsing || line < 0) 0 else far) { browsing = false; player.seekTo(l.ms) }
        }
        item { Source("Lyrics from ${words.source ?: "LRCLIB"}", onFind, side = 12.dp) }
    }
}

/** Light takes a moment to reach the eye, and lines feel late when they change exactly on time. */
private const val AHEAD_MS = 200L
/** How bright the rest of the line is while it's sung word by word. */
private const val WAITING = 0.42f

@Composable
private fun Line(line: LyricLine, current: Boolean, sung: Int, far: Int, onClick: () -> Unit) {
    val light by animateFloatAsState(if (current) 1f else 0.38f, tween(350), label = "light")
    val size by animateFloatAsState(if (current) 1f else 0.95f, tween(350), label = "size")
    // Word by word, the one being sung lights up quickly and the rest of the line waits.
    val glow = remember(line) { Animatable(1f) }
    LaunchedEffect(line, current, sung) { if (current && line.words.isNotEmpty() && sung > 0) { glow.snapTo(0f); glow.animateTo(1f, tween(180)) } }
    val waiting = current && line.words.isNotEmpty() && sung < line.words.size
    Text(
        if (!current || line.words.isEmpty() || !waiting && glow.value == 1f) AnnotatedString(line.text.ifEmpty { "•  •  •" }) else buildAnnotatedString {
            line.words.forEachIndexed { i, w ->
                val bright = when { i < sung - 1 -> 1f; i == sung - 1 -> WAITING + (1 - WAITING) * glow.value; else -> WAITING }
                withStyle(SpanStyle(Color.White.copy(alpha = bright))) { append(w.text) }
            }
        },
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClickLabel = "Play from here", onClick = onClick)
            .semantics { selected = current; if (line.text.isEmpty()) contentDescription = "No words here" }
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .then(if (far > 0) Modifier.blur((minOf(far, 4) * 0.7f).dp, BlurredEdgeTreatment.Unbounded) else Modifier)
            .graphicsLayer { alpha = light; scaleX = size; scaleY = size; transformOrigin = TransformOrigin(0f, 0.5f) },
        style = MaterialTheme.typography.headlineMedium.copy(lineHeight = 36.sp), color = Color.White,
    )
}
