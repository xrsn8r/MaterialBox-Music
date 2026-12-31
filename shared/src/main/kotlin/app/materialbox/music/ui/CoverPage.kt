package app.materialbox.music.ui

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import app.materialbox.music.data.Song

/** How tall the cover of an album is, and the photo of an artist, for each part of the page's width. */
internal const val COVER_TALL = 1.16f
internal const val PHOTO_TALL = 1.42f

/**
 * The page of an album, a playlist or an artist. On a phone held upright its [art] fills the top and melts into a
 * deep shade of its own colour; elsewhere it does so in the upper right corner. The [head] stands on where it ends.
 */
@Composable
internal fun CoverPage(
    covers: List<String>, padding: PaddingValues, onBack: () -> Unit, tall: Float = COVER_TALL, /** The picture is still being looked up, so it gets its room already. */ hold: Boolean = false,
    art: @Composable (Modifier) -> Unit, buttons: (@Composable RowScope.() -> Unit)? = null, head: @Composable ColumnScope.() -> Unit, songs: LazyListScope.() -> Unit,
) {
    val look = rememberLook(covers.firstOrNull())
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.let { androidx.compose.ui.unit.DpSize(it.width.toDp(), it.height.toDp()) } }
    val some = covers.isNotEmpty() || hold
    val upright = isPhone && window.width < window.height && some
    // Square, so what's cut off is at its sides. Never so tall that the songs aren't on the screen.
    val side = if (upright) min(window.width * tall, window.height * (if (tall > COVER_TALL) 0.68f else 0.6f)).coerceAtLeast(window.width) else min(460.dp, window.height * 0.9f)
    val list = rememberLazyListState()
    val clear by remember { derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < 40 } }
    LookPage(look, clear) {
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(start = padding.side, end = padding.farSide, bottom = padding.calculateBottomPadding())) {
            item("head") {
                val top = LocalGlassTop.current
                if (top != null) top.Holds(onBack, buttons?.let { b -> { Row(content = b) } })
                val room = Modifier.behindMenu(padding.side, padding.farSide).fillMaxWidth()
                val picture: @Composable BoxScope.() -> Unit = {
                    if (upright) Box(Modifier.fillMaxWidth().height(side).clipToBounds(), contentAlignment = Alignment.Center) { if (covers.isNotEmpty()) art(Modifier.requiredSize(side).melt(0.46f, 0.98f).veiled(0.74f)) }
                    else if (covers.isNotEmpty()) art(Modifier.align(Alignment.TopEnd).padding(end = (padding.farSide - Under).coerceAtLeast(0.dp)).size(side).meltSideways(both = padding.farSide > 0.dp))
                }
                val front: @Composable BoxScope.() -> Unit = {
                    // In the glass style these stay at the top of the page.
                    if (top == null) Row(Modifier.besides(padding).belowStatusBar().padding(start = 16.dp, top = 12.dp, end = 16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        OverCover { BackButton(onBack); if (buttons != null) HeadButtons { Row(horizontalArrangement = Arrangement.spacedBy(4.dp), content = buttons) } }
                    }
                    val text = Modifier.besides(padding).fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 16.dp)
                    if (upright) Column(text.padding(top = side * (if (tall > COVER_TALL) 0.7f else 0.72f))) { head() }
                    else Column(text.belowStatusBar().padding(top = 76.dp).widthIn(max = 640.dp).heightIn(min = if (some && !isPhone) 250.dp else 0.dp), verticalArrangement = Arrangement.Bottom) { head() }
                }
                // Buttons down here are glass over the picture.
                if (top != null) LiquidUnder(room, { Box(Modifier.fillMaxWidth(), content = picture) }, over = front) else Box(room) { picture(); front() }
            }
            songs()
        }
    }
}

/** For buttons on top of a picture, whatever that looks like. */
@Composable
internal fun OverCover(content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme; val dark = LocalDarkTheme.current
    SchemeTheme(remember(scheme, dark) { scheme.copy(secondaryContainer = if (dark) Color(0xFF17171B).copy(alpha = 0.55f) else Color.White.copy(alpha = 0.7f), onSecondaryContainer = scheme.onSurface) }, content)
}

/** As large as its length allows. */
@Composable
internal fun PageTitle(text: String) {
    val size = if (text.length <= 13) 46 else if (text.length <= 26) 38 else 30
    Text(text, Modifier.largeTitle(text), style = MaterialTheme.typography.displaySmall.copy(fontSize = size.sp, lineHeight = (size * 1.08f).sp, fontWeight = FontWeight.Bold), maxLines = 3, overflow = TextOverflow.Ellipsis)
}

/** Play, shuffle and download. */
@Composable
internal fun PageButtons(songs: List<Song>, actions: Actions) = PlayRow(songs, actions) { DownloadButton(songs) }

/** How many songs, and how long they are together if that's known of all of them. */
internal fun songsAndLength(songs: List<Song>, count: Int = songs.size) =
    listOfNotNull(songCount(count), songs.takeIf { it.isNotEmpty() && it.size == count && it.all { s -> s.durationMs > 0 } }?.sumOf { it.durationMs }?.let(::length)).joinToString("  ·  ")
