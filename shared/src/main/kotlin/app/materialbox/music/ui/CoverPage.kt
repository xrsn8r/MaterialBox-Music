package app.materialbox.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.materialbox.music.data.Song

/**
 * The page of an album or a playlist. On a phone held upright its [art] runs edge to edge, and the page takes
 * the colour the [covers] in it end in. Elsewhere, and without covers, the art stays in a frame of [share] of
 * the width, in front of a [haze]. The [head] below it gets the side its text goes on.
 */
@Composable
internal fun CoverPage(
    covers: List<String>, padding: PaddingValues, onBack: () -> Unit, share: Float, haze: @Composable () -> Unit,
    art: @Composable (Modifier, Shape) -> Unit, buttons: @Composable RowScope.() -> Unit, head: @Composable ColumnScope.(TextAlign) -> Unit, songs: LazyListScope.() -> Unit,
) {
    val seed = rememberArtworkSeed(covers.firstOrNull())
    val window = LocalWindowInfo.current.containerSize
    // Edge to edge on a phone held upright. Elsewhere it would push everything else off the screen.
    val wide = isPhone && window.width < window.height && covers.isNotEmpty()
    val tone = rememberPageTone(if (wide) covers else emptyList())
    val list = rememberLazyListState()
    // Until the part of the cover that melts away gets there.
    val clear by remember(window) { derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < window.width * 0.5f } }
    val content: @Composable () -> Unit = {
        val page = MaterialTheme.colorScheme.background
        val top: @Composable () -> Unit = {
            Row(Modifier.belowStatusBar().padding(start = 16.dp, top = 16.dp, end = 16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                BackButton(onBack); Row(horizontalArrangement = Arrangement.spacedBy(4.dp), content = buttons)
            }
        }
        LazyColumn(Modifier.fillMaxSize().drawBehind { drawRect(page) }, list, contentPadding = padding) {
            item("head") {
                if (wide) Box {
                    // The page is the colour of the cover's edge, so it goes on where the cover ends.
                    art(Modifier.fillMaxWidth().melt(0.58f, 0.98f), RectangleShape)
                    top()
                    Column(Modifier.fillMaxWidth().padding(top = with(LocalDensity.current) { window.width.toDp() } - 44.dp, start = 20.dp, end = 20.dp, bottom = 20.dp)) { head(TextAlign.Start) }
                } else Box {
                    Box(Modifier.behindMenu(padding.side)) { haze() }
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        top()
                        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            PageHead(share, { art(it, MaterialTheme.shapes.extraLarge) }) { head(it) }
                        }
                    }
                }
            }
            songs()
        }
    }
    if (tone != null) PageToneTheme(tone, seed, clear, content) else ArtworkTheme(seed, content)
}

@Composable
internal fun PageTitle(text: String, align: TextAlign) {
    val style = MaterialTheme.typography.displaySmall
    Text(text, style = if (text.length > 22) style.copy(fontSize = 28.sp, lineHeight = 34.sp) else style, textAlign = align, maxLines = 3, overflow = TextOverflow.Ellipsis)
}

/** Play, shuffle and download. */
@Composable
internal fun PageButtons(songs: List<Song>, actions: Actions) = Row(Modifier.widthIn(max = 440.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Button({ actions.play(songs, 0, false) }, Modifier.weight(1f).height(60.dp), shape = MaterialTheme.shapes.extraLarge) { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(28.dp)); Spacer(Modifier.width(8.dp)); Text("Play", style = MaterialTheme.typography.titleMedium) }
    FilledTonalIconButton({ actions.play(songs, 0, true) }, Modifier.size(68.dp, 60.dp), shape = MaterialTheme.shapes.large) { Icon(Icons.Rounded.Shuffle, "Shuffle") }
    DownloadButton(songs, Modifier.size(68.dp, 60.dp), MaterialTheme.shapes.large)
}

/** Song [i] of [of]. Together they're one card in parts: round on the outside, and nearly straight where they meet. */
@Composable
internal fun Modifier.cardPart(i: Int, of: Int): Modifier {
    val top = if (i == 0) 24.dp else 6.dp; val bottom = if (i == of - 1) 24.dp else 6.dp
    return padding(horizontal = 12.dp).padding(bottom = 2.dp).clip(RoundedCornerShape(top, top, bottom, bottom)).background(MaterialTheme.colorScheme.surfaceContainer)
}

/** How many songs, and how long they are together if that's known of all of them. */
internal fun songsAndLength(songs: List<Song>, count: Int = songs.size) =
    listOfNotNull(songCount(count), songs.takeIf { it.isNotEmpty() && it.size == count && it.all { s -> s.durationMs > 0 } }?.sumOf { it.durationMs }?.let(::length)).joinToString("  ·  ")
