package app.materialbox.music.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.materialbox.music.data.Album

/** More than this, and the numbers get two digits. */
internal const val NUMBERED = 9
/** Fewer than this isn't much of a list. */
internal const val NUMBERED_LEAST = 3
private val Side = 128.dp

/** A few covers in order, each next to its number. */
@Composable
internal fun NumberedRow(title: String, albums: List<Album>, onOpen: (Album) -> Unit) = Column(Modifier.padding(bottom = 16.dp)) {
    val spots = LocalCoverSpots.current
    RowTitle(title); val k = roomFactor(); val side = Side * k
    SideRow {
        itemsIndexed(albums.take(NUMBERED), key = { _, a -> a.id }) { i, a ->
            var cover by remember { mutableStateOf<LayoutCoordinates?>(null) }
            Column(Modifier.clip(MaterialTheme.shapes.large).clickable { spots.tap(cover); onOpen(a) }) {
                Box(Modifier.height(side)) {
                    Text(
                        "${i + 1}", Modifier.align(Alignment.BottomStart).clearAndSetSemantics {}, softWrap = false,
                        style = MaterialTheme.typography.displayLarge.copy(fontSize = 132.sp * k, lineHeight = 128.sp * k, fontWeight = FontWeight.ExtraBold), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f),
                    )
                    Cover(a, Modifier.padding(start = if (i == 0) 46.dp * k else 62.dp * k).width(side).onPlaced { cover = it }, RoundedCornerShape(22.dp))
                }
                Column(Modifier.padding(start = if (i == 0) 46.dp * k else 62.dp * k).width(side).padding(start = 4.dp, top = 8.dp, bottom = 4.dp)) {
                    Text(a.title, Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    a.artist?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
}
