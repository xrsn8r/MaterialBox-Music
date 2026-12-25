package app.materialbox.music.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.Album
import app.materialbox.music.data.LibraryState
import app.materialbox.music.data.Listening
import app.materialbox.music.data.Recap
import app.materialbox.music.data.Song
import app.materialbox.music.data.attempt
import coil3.compose.AsyncImage
import java.time.LocalDate
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle as NameStyle
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private enum class Part { START, TIME, ARTIST, SONGS, ALBUMS, WHEN, CARD }

/** A year of listening, one page at a time, with a card to share at the end. */
@Composable
internal fun RecapScreen(year: Int, padding: PaddingValues, actions: Actions, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val state by container.library.state.collectAsStateWithLifecycle()
    val pages by container.history.pages.collectAsStateWithLifecycle()
    // As it was when it was opened, so nothing changes places while you look at it.
    val found by produceState<Recap?>(null, state.loaded, pages) { if (value == null && state.loaded) value = withContext(Dispatchers.Default) { Recap.of(year, pages, state) } }
    val recap = found ?: return
    val l = recap.listening
    val photo by produceState<String?>(null, recap) {
        val name = l.artists.firstOrNull()?.what
        if (name != null) value = attempt { container.artists.about(name, state.albums.filter { it.artist == name }.map { it.title }) }.getOrNull()?.photo
    }
    val artist = photo ?: l.artists.firstOrNull()?.last?.let { rememberCover(state.album(it.albumId), it) }
    val songs = rememberCoversOf(l.songs.map { it.what }, state, 6)
    val albums = l.albums.take(5).map { rememberCover(it.what, it.last) }.filterNotNull()
    val parts = remember(recap) { Part.entries.filter { when (it) { Part.ARTIST -> l.artists.isNotEmpty(); Part.ALBUMS -> l.albums.isNotEmpty(); else -> true } } }
    val pager = rememberPagerState { parts.size }
    val scope = rememberCoroutineScope()
    fun go(by: Int) { val to = pager.targetPage + by; if (to in parts.indices) scope.launch { pager.animateScrollToPage(to) } }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).focusRequester(focus).focusable().onKeyEvent { e ->
        val by = if (e.isCtrlPressed || e.type != KeyEventType.KeyDown) 0 else when (e.key) { Key.DirectionRight -> 1; Key.DirectionLeft -> -1; else -> 0 }
        if (by != 0) go(by); by != 0
    }) {
        val now = when (parts[pager.targetPage]) { Part.ARTIST -> listOfNotNull(artist); Part.ALBUMS -> albums; Part.TIME, Part.WHEN -> songs.reversed(); else -> songs }
        Haze(rememberMix(now, 2, 3, apart = true), Modifier.fillMaxSize(), strength = 1.25f, millis = 700)
        Column(Modifier.fillMaxSize().belowStatusBar().padding(bottom = padding.calculateBottomPadding())) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.weight(1f).semantics { contentDescription = "Page ${pager.targetPage + 1} of ${parts.size}" }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    parts.indices.forEach { i ->
                        val on by animateFloatAsState(if (i <= pager.targetPage) 0.9f else 0.2f, label = "page")
                        Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = on)))
                    }
                }
                FilledTonalIconButton(onBack) { Icon(Icons.Rounded.Close, "Close") }
            }
            Box(Modifier.weight(1f)) {
                HorizontalPager(pager, Modifier.fillMaxSize()) { i ->
                    val shown = pager.targetPage == i
                    // A tap goes on, like in other apps' stories.
                    Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Next page", enabled = i < parts.lastIndex) { go(1) }, contentAlignment = Alignment.Center) {
                        Column(
                            Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            when (parts[i]) {
                                Part.START -> Start(recap, songs, shown)
                                Part.TIME -> Time(recap, shown)
                                Part.ARTIST -> TopArtist(l, artist, shown, actions)
                                Part.SONGS -> TopSongs(recap, state, shown, actions)
                                Part.ALBUMS -> TopAlbums(l, shown)
                                Part.WHEN -> When(recap, shown)
                                Part.CARD -> Share(recap, artist, songs, shown)
                            }
                        }
                    }
                }
                if (!isPhone) {
                    if (pager.targetPage > 0) FilledTonalIconButton({ go(-1) }, Modifier.align(Alignment.CenterStart).padding(16.dp).size(48.dp)) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous page") }
                    if (pager.targetPage < parts.lastIndex) FilledTonalIconButton({ go(1) }, Modifier.align(Alignment.CenterEnd).padding(16.dp).size(48.dp)) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next page") }
                }
            }
        }
    }
}

/** Comes up a moment after the ones before it, the first time its page is shown. */
@Composable
private fun Modifier.rise(shown: Boolean, order: Int): Modifier {
    var been by rememberSaveable { mutableStateOf(false) }
    val at = remember { Animatable(if (been) 1f else 0f) }
    LaunchedEffect(shown) { if (shown && !been) { been = true; delay(120L + order * 110L); at.animateTo(1f, tween(560, easing = FastOutSlowInEasing)) } else if (been) at.snapTo(1f) }
    return graphicsLayer { alpha = at.value; translationY = (1 - at.value) * 28.dp.toPx() }
}

private val Huge = TextStyle(fontFamily = HeaderFont, fontWeight = FontWeight.Bold, fontSize = 88.sp, lineHeight = 88.sp, letterSpacing = (-2).sp)

@Composable
private fun Small(text: String, modifier: Modifier = Modifier) = Text(text, modifier, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Head(text: String, shown: Boolean) = Text(text, Modifier.rise(shown, 0).padding(bottom = 8.dp), style = MaterialTheme.typography.headlineLarge)

@Composable
private fun Picture(url: String?, modifier: Modifier, shape: Shape) = Box(modifier.clip(shape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))) {
    if (url != null) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Start(recap: Recap, covers: List<String>, shown: Boolean) {
    if (covers.isNotEmpty()) Box(Modifier.rise(shown, 0).fillMaxWidth().height(232.dp)) {
        val shapes = listOf(MaterialShapes.Cookie12Sided, MaterialShapes.Clover4Leaf, MaterialShapes.Sunny)
        val places = listOf(Triple(0.dp, 36.dp, 168.dp), Triple(148.dp, 0.dp, 128.dp), Triple(166.dp, 118.dp, 106.dp))
        covers.take(3).forEachIndexed { i, c -> places[i].let { (x, y, size) -> Picture(c, Modifier.offset(x, y).size(size), shapes[i].toShape()) } }
    }
    Text("Your\n${recap.year}", Modifier.rise(shown, 1), style = Huge)
    val today = LocalDate.now(); val late = recap.first.dayOfYear > 15
    Small(
        listOfNotNull(
            if (recap.year == today.year) "In music, so far." else "In music.",
            if (late) "Counting since ${recap.first.format(DateTimeFormatter.ofPattern("d MMMM"))}." else null,
        ).joinToString(" "), Modifier.rise(shown, 2),
    )
}

@Composable
private fun Time(recap: Recap, shown: Boolean) {
    val l = recap.listening
    val minutes = (l.ms + 30_000) / 60_000; val long = minutes >= 180
    val target = if (long) minutes / 60 else minutes
    val number = remember { Animatable(0f) }
    LaunchedEffect(shown) { if (shown && number.value == 0f) number.animateTo(1f, tween(1_300, 200, FastOutSlowInEasing)) }
    Small("You listened for", Modifier.rise(shown, 0))
    Row(Modifier.rise(shown, 0), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("%,d".format((target * number.value).toLong()), Modifier.alignByBaseline(), style = Huge, maxLines = 1)
        Text(if (long) "hours" else if (minutes == 1L) "minute" else "minutes", Modifier.alignByBaseline(), style = MaterialTheme.typography.headlineMedium)
    }
    Small("${count(l.songCount, "song")} by ${count(l.artistCount, "artist")}, on ${count(recap.days, "day")}.", Modifier.rise(shown, 1))
    if (recap.months.count { it > 0 } > 1) Bars(
        recap.months, recap.bestMonth, Modifier.rise(shown, 2).padding(top = 28.dp),
        name = { Month.of(it + 1).getDisplayName(NameStyle.FULL_STANDALONE, Locale.getDefault()) }, under = { Month.of(it + 1).getDisplayName(NameStyle.NARROW_STANDALONE, Locale.getDefault()) },
    )
}

private fun count(n: Int, what: String) = "%,d $what".format(n) + if (n == 1) "" else "s"

/** Listening time as bars. The one that's chosen, at first the longest, says what it is. */
@Composable
private fun Bars(values: List<Long>, best: Int, modifier: Modifier, name: (Int) -> String, under: (Int) -> String) = Column(modifier.fillMaxWidth()) {
    var chosen by remember { mutableIntStateOf(best) }
    val most = values.max().coerceAtLeast(1); val ink = MaterialTheme.colorScheme.onSurface
    Text("${name(chosen)}  ·  ${length(values[chosen])}", style = MaterialTheme.typography.titleSmall)
    Row(Modifier.padding(top = 12.dp).fillMaxWidth().height(148.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        values.forEachIndexed { i, v ->
            Column(
                Modifier.weight(1f).fillMaxHeight().clickable(remember { MutableInteractionSource() }, null) { chosen = i }.semantics { contentDescription = "${name(i)}, ${length(v)}" },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.widthIn(max = 24.dp).fillMaxWidth(if (values.size > 12) 0.8f else 0.7f).fillMaxHeight((v.toFloat() / most).coerceAtLeast(0.015f)).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(ink.copy(alpha = if (i == chosen) 0.92f else 0.26f)))
                }
                Text(under(i), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TopArtist(l: Listening, picture: String?, shown: Boolean, actions: Actions) {
    val top = l.artists.first()
    Small("Nobody was played more than", Modifier.rise(shown, 0))
    Picture(picture, Modifier.rise(shown, 1).padding(vertical = 8.dp).size(232.dp), MaterialShapes.Cookie12Sided.toShape())
    Text(top.what, Modifier.rise(shown, 2).clip(RoundedCornerShape(12.dp)).clickable { actions.artist(top.what) }, style = MaterialTheme.typography.displayMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Small(plays(top.plays), Modifier.rise(shown, 2))
    if (l.artists.size > 1) Column(Modifier.rise(shown, 3).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        l.artists.drop(1).take(4).forEachIndexed { i, a -> Ranked(i + 2, a.what, plays(a.plays)) }
    }
}

@Composable
private fun Ranked(rank: Int, name: String, line: String) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Text("$rank", Modifier.width(20.dp).alignByBaseline(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(name, Modifier.weight(1f).alignByBaseline(), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(line, Modifier.alignByBaseline(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun TopSongs(recap: Recap, state: LibraryState, shown: Boolean, actions: Actions) {
    val container = LocalAppContainer.current; val top = recap.listening.songs; val toast = rememberToast()
    Head("Your top songs", shown)
    top.take(5).forEachIndexed { i, s ->
        Row(Modifier.rise(shown, i + 1).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("${i + 1}", Modifier.width(24.dp), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Cover(state.album(s.what.albumId), Modifier.size(56.dp), MaterialTheme.shapes.small, s.what)
            Column(Modifier.weight(1f)) {
                Text(s.what.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(s.what.artist, plays(s.plays)).joinToString("  ·  "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    val songs = remember(top) { container.playable(top.map { it.what }) }
    var saved by rememberSaveable { mutableStateOf(false) }
    if (songs.isNotEmpty()) Row(Modifier.rise(shown, 6).padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ actions.play(songs, 0, false) }) { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Play") }
        FilledTonalButton({ container.playlists.make("Top songs ${recap.year}", songs); saved = true; toast("Saved as “Top songs ${recap.year}”") }, enabled = !saved) {
            Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(if (saved) "Saved" else "Save as playlist")
        }
    }
}

@Composable
private fun TopAlbums(l: Listening, shown: Boolean) {
    val top = l.albums.first()
    Head("The album you kept coming back to", shown)
    Cover(top.what, Modifier.rise(shown, 1).size(232.dp), MaterialTheme.shapes.extraLarge, top.last.takeIf { top.what.fromAddon })
    Text(top.what.title, Modifier.rise(shown, 2).padding(top = 4.dp), style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Small(listOfNotNull(top.what.artist, plays(top.plays)).joinToString("  ·  "), Modifier.rise(shown, 2))
    if (l.albums.size > 1) Column(Modifier.rise(shown, 3).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        l.albums.drop(1).take(4).forEachIndexed { i, a -> Ranked(i + 2, a.what.title, a.what.artist.orEmpty()) }
    }
}

@Composable
private fun When(recap: Recap, shown: Boolean) {
    Small("Your time for music is", Modifier.rise(shown, 0))
    Text(if (recap.part.label == "night") "at night" else "the ${recap.part.label}", Modifier.rise(shown, 0), style = MaterialTheme.typography.displayLarge)
    Bars(recap.hours, recap.hours.indices.maxBy { recap.hours[it] }, Modifier.rise(shown, 1).padding(vertical = 20.dp), name = { "%d:00 to %d:00".format(it, (it + 1) % 24) }, under = { if (it % 6 == 0) "$it" else "" })
    val day = recap.busiest.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG))
    Text("Your biggest day was $day, with ${length(recap.busiestMs)} of music.", Modifier.rise(shown, 2), style = MaterialTheme.typography.titleMedium)
    if (recap.streak > 2) Text("Your longest run was ${recap.streak} days in a row.", Modifier.rise(shown, 3), style = MaterialTheme.typography.titleMedium)
}

/** How wide the shared picture is. */
private const val SHARED = 1080

@Composable
private fun ColumnScope.Share(recap: Recap, artist: String?, covers: List<String>, shown: Boolean) {
    val layer = rememberGraphicsLayer(); val scope = rememberCoroutineScope(); val share = rememberShare(); val toast = rememberToast()
    var wanted by remember { mutableStateOf<CompletableDeferred<Unit>?>(null) }
    Card(recap, artist, covers, Modifier.rise(shown, 0), Modifier.drawWithContent {
        drawContent()
        // Drawn once more and larger, for the picture.
        wanted?.let { w ->
            val by = SHARED / size.width
            layer.record(IntSize(SHARED, (size.height * by).toInt())) { scale(by, by, Offset.Zero) { this@drawWithContent.drawContent() } }
            w.complete(Unit)
        }
    })
    Button({
        val drawn = CompletableDeferred<Unit>(); wanted = drawn
        scope.launch {
            try {
                attempt { withTimeoutOrNull(3_000) { drawn.await() } ?: error("Not drawn"); layer.toImageBitmap() }
                    .onSuccess { share(it, "My ${recap.year} in music") }.onFailure { toast("The picture couldn't be made") }
            } finally { wanted = null }
        }
    }, Modifier.rise(shown, 1).align(Alignment.CenterHorizontally).padding(top = 8.dp), enabled = wanted == null) { Icon(Icons.Rounded.IosShare, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(shareLabel) }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Card(recap: Recap, artist: String?, covers: List<String>, outer: Modifier, inner: Modifier) = Box(outer.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).then(inner).background(MaterialTheme.colorScheme.background)) {
    val l = recap.listening
    Haze(rememberMix(covers, 2, 3, apart = true), Modifier.matchParentSize(), strength = 1.25f)
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("My ${recap.year}", style = MaterialTheme.typography.displaySmall)
                Text("in music", style = MaterialTheme.typography.titleMedium, color = soft())
            }
            Picture(artist, Modifier.size(104.dp), MaterialShapes.Cookie12Sided.toShape())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Fact(length(l.ms), "listened", Modifier.weight(1f)); Fact("%,d".format(l.songCount), if (l.songCount == 1) "song" else "songs", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Names("Top artists", l.artists.map { it.what }, Modifier.weight(1f)); Names("Top songs", l.songs.map { it.what.title }, Modifier.weight(1f))
        }
        Text("MB Music", style = MaterialTheme.typography.labelMedium.copy(fontFamily = HeaderFont), color = soft())
    }
}

/** Lighter than what it's next to, and still readable on any colour. */
@Composable
private fun soft() = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)

@Composable
private fun Fact(number: String, what: String, modifier: Modifier) = Column(modifier) {
    Text(number, style = MaterialTheme.typography.headlineSmall, maxLines = 1); Text(what, style = MaterialTheme.typography.bodyMedium, color = soft())
}

@Composable
private fun Names(title: String, names: List<String>, modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(title, style = MaterialTheme.typography.labelLarge, color = soft())
    names.take(5).forEachIndexed { i, n -> Text("${i + 1}  $n", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}
