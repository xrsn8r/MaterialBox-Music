package app.materialbox.music.ui

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.ImageBitmap
import android.graphics.Shader
import android.graphics.Matrix
import android.graphics.BitmapShader
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.Addons
import app.materialbox.music.data.Album
import app.materialbox.music.data.ArtistInfo
import app.materialbox.music.data.CoverSearch
import app.materialbox.music.data.Matching
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.OtherArtist
import app.materialbox.music.data.Owned
import app.materialbox.music.data.Release
import app.materialbox.music.data.Song
import app.materialbox.music.data.TopSong
import app.materialbox.music.data.attempt
import app.materialbox.music.data.mainArtist
import app.materialbox.music.data.nameKey
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

/** One of the most played songs, and the one it is in your library or in an addon when that's known. */
private class Top(val about: TopSong, val song: Song?)

/** Everything by one artist: what you have, and what your addons can play. */
@Composable
internal fun ArtistScreen(name: String, padding: PaddingValues, actions: Actions, onAddonAlbum: (AddonAlbum) -> Unit, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by container.library.state.collectAsStateWithLifecycle()
    val prefs by container.settings.prefs.collectAsStateWithLifecycle()
    val installed by container.addons.installed.collectAsStateWithLifecycle()
    val on = remember(installed) { installed.filter { it.on } }

    val mine = remember(state, name) { state.artists.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: state.artists.firstOrNull { CoverSearch.plain(it.name) == CoverSearch.plain(name) } }
    val albums = mine?.albums.orEmpty()
    val songs = remember(state, mine, name) {
        val in_ = albums.flatMap { it.songs }; val ids = in_.mapTo(HashSet()) { it.id }
        in_ + state.album(MusicParser.LOOSE)?.songs.orEmpty().filter { s -> s.id !in ids && s.artist?.let { CoverSearch.plain(mainArtist(it)) == CoverSearch.plain(name) } == true }
    }
    val owned = remember(state.albums) { Owned(state.albums) }
    val ask = prefs?.findCovers; val sign = prefs?.signatures
    // Null while it's being asked; the page doesn't wait for it.
    val info by produceState<Result<ArtistInfo?>?>(null, name, ask, state.loaded) {
        value = when { ask == null || !state.loaded -> null; !ask || name.startsWith("Various", ignoreCase = true) -> Result.success(null); else -> attempt { container.artists.about(name, albums.map { it.title }) } }
    }
    val about = info?.getOrNull()
    val who = about?.name ?: name
    val signature by produceState<String?>(null, who, sign) { value = if (sign == true) attempt { container.artists.signature(who) }.getOrNull() else null }
    val everywhere = rememberEverywhere(on, about?.name ?: name, owned)
    val offered = remember(everywhere, name) { everywhere?.page?.albums.orEmpty().filter { it.kind == "album" && it.artist != null && CoverSearch.same(it.artist, name) } }

    var looked by remember(name) { mutableStateOf(emptyMap<TopSong, Song>()) }
    val top = remember(about, songs, everywhere, looked) {
        val found = everywhere?.page?.songs.orEmpty()
        about?.top.orEmpty().map { t -> Top(t, looked[t] ?: Matching.judge(t.title, listOf(name), t.durationMs, songs, easy = true).sure ?: Matching.judge(t.title, listOf(name), t.durationMs, found).sure) }
            // Without an addon, there's nowhere to get the others from.
            .filter { it.song != null || on.isNotEmpty() }
    }
    var looking by remember(name) { mutableStateOf<Any?>(null) }
    fun sorry(what: String) = Toast.makeText(context, "None of your addons have $what", Toast.LENGTH_SHORT).show()
    fun play(t: Top) {
        fun from(song: Song, all: List<Top>) { val list = all.mapNotNull { if (it.about == t.about) song else it.song }; actions.play(list, list.indexOf(song).coerceAtLeast(0), false) }
        if (t.song != null) return from(t.song, top)
        if (looking != null) return
        looking = t.about
        scope.launch {
            try {
                val found = container.findSong(t.about)
                if (found == null) sorry("“${t.about.title}”") else { looked = looked + (t.about to found); from(found, top) }
            } finally { looking = null }
        }
    }
    fun open(r: Release) {
        offered.firstOrNull { nameKey(it.title, it.artist) == nameKey(r.title, r.artist) }?.let { return onAddonAlbum(it) }
        if (looking != null) return
        looking = r
        scope.launch { try { container.findAlbum(r)?.let(onAddonAlbum) ?: sorry("“${r.title}”") } finally { looking = null } }
    }

    val photo = about?.photo
    // The photo arrives a moment later. A cover isn't shown in the meantime, or it would flash by.
    val cover = rememberCover(albums.firstOrNull())
    val picture = photo ?: cover.takeIf { info != null }
    // No way from here to here in the menus of the songs.
    CompositionLocalProvider(LocalOpenArtist provides null) { ArtworkTheme(rememberArtworkSeed(picture)) {
        var all by rememberSaveable(name) { mutableStateOf(false) }
        LazyColumn(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentPadding = padding) {
            item("header") {
                Header(mine?.name ?: about?.name ?: name, picture, tall = picture != null || info == null, signature, listOfNotNull(
                    albums.size.takeIf { it > 0 }?.let { if (it == 1) "1 album" else "$it albums" }, songs.size.takeIf { it > 0 }?.let(::songCount),
                ).joinToString("  ·  "), onBack) {
                    val playing = songs.ifEmpty { top.mapNotNull { it.song } }
                    if (playing.isNotEmpty()) PlayButtons(playing, actions, Modifier.padding(top = 20.dp))
                }
            }
            if (top.isNotEmpty()) {
                item("top") { RowTitle("Top songs") }
                itemsIndexed(if (all) top else top.take(SHOWN), key = { i, _ -> "top $i" }) { _, t -> TopRow(t, t.song?.let { state.album(it.albumId) }, looking == t.about, actions) { play(t) } }
                if (!all && top.size > SHOWN) item("more") { TextButton({ all = true }, Modifier.padding(horizontal = 4.dp)) { Text("Show all") } }
            }
            if (albums.isNotEmpty()) item("mine") {
                RowTitle("In your library")
                CardRow { items(albums, key = { it.id }) { AlbumCard(it, { actions.album(it) }, Modifier.width(152.dp)) } }
            }
            val singles = songs.filter { it.albumId == MusicParser.LOOSE }
            if (singles.isNotEmpty()) {
                item("loose") { RowTitle("Your singles") }
                itemsIndexed(singles, key = { _, s -> s.id }) { i, s -> SongRow(s, { actions.play(singles, i, false) }, subtitle = null) { Cover(null, Modifier.size(48.dp), MaterialTheme.shapes.small, s) } }
            }
            if (on.isNotEmpty()) {
                val new = about?.releases.orEmpty().filter { r -> AddonAlbum("", "album", "", r.title, name, r.year, null) !in owned }
                if (new.isNotEmpty()) {
                    releases("Albums", new.filter { it.full }, looking, ::open)
                    releases("Singles and EPs", new.filter { !it.full }, looking, ::open)
                } else if (info != null && offered.isNotEmpty()) item("offered") { AddonAlbums(if (albums.isEmpty()) "Albums" else "More albums", offered, onAddonAlbum) }
            }
            val similar = about?.similar.orEmpty()
            if (similar.isNotEmpty()) item("similar") {
                RowTitle("Similar artists")
                CardRow { items(similar, key = { it.name }) { Similar(it) { actions.artist(it.name) } } }
            }
            // Neither here nor anywhere else.
            val asking = info == null || everywhere?.asking == true
            if (songs.isEmpty() && top.isEmpty() && similar.isEmpty() && offered.isEmpty()) item("empty") {
                if (asking) Busy() else if (info?.isFailure == true) Message("Couldn't look up this artist", "Check your connection.") else Message("Nothing here yet", "Albums by this artist show up here once you have some.")
            }
        }
    } }
}

private const val SHOWN = 5

@Composable
private fun CardRow(content: LazyListScope.() -> Unit) = LazyRow(Modifier.padding(bottom = 8.dp), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), content = content)

/** The photo from edge to edge, continued as its own blurred reflection that melts into the page. */
@Composable
private fun Header(name: String, picture: String?, /** Leaves room for a photo. */ tall: Boolean, signature: String?, line: String, onBack: () -> Unit, buttons: @Composable () -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val page = MaterialTheme.colorScheme.background
    val ink = MaterialTheme.colorScheme.onBackground
    // Not the whole screen on a tablet or a phone on its side.
    val size = min(maxWidth, 460.dp); val left = (maxWidth - size) / 2
    if (tall) Box(Modifier.fillMaxWidth().height(size * 1.24f)) {
        Dissolve(rememberSoftArt(picture), 600, Modifier.fillMaxSize()) { art, alpha ->
            val fill = rememberMirrored(art, size, left)
            Box(Modifier.fillMaxSize().drawBehind { drawRect(fill, alpha = alpha()) })
        }
        Crossfade(picture, Modifier.align(Alignment.TopCenter).size(size), animationSpec = tween(600), label = "photo") { p ->
            if (p != null) AsyncImage(p, null, Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                drawContent()
                drawRect(Brush.verticalGradient(0.7f to Color.Black, 0.98f to Color.Transparent), blendMode = BlendMode.DstIn)
                if (left > 0.dp) drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.12f to Color.Black, 0.88f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
            }, contentScale = ContentScale.Crop)
        }
        // Dark enough for the clock at the top, and the page's own colour behind the name.
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to page.copy(alpha = 0.45f), 0.16f to page.copy(alpha = 0f), 0.42f to page.copy(alpha = 0f), 0.66f to page.copy(alpha = 0.55f), 0.84f to page.copy(alpha = 0.9f), 1f to page)))
    }
    Box(Modifier.statusBarsPadding().padding(16.dp)) { BackButton(onBack) }
    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().then(if (tall) Modifier.padding(top = size * 0.62f) else Modifier.statusBarsPadding().padding(top = 80.dp)).padding(horizontal = 16.dp).padding(bottom = 12.dp).heightIn(min = if (tall) size * 0.5f else 0.dp), verticalArrangement = Arrangement.Bottom) {
        val strokes = rememberInk(signature)
        AnimatedVisibility(strokes != null, enter = fadeIn(tween(700))) {
            if (strokes != null) Image(strokes, "Signature of $name", Modifier.padding(bottom = 10.dp).size(signatureSize(strokes.width, strokes.height)), colorFilter = ColorFilter.tint(ink.copy(alpha = 0.92f)), alignment = Alignment.CenterStart)
        }
        Text(name, style = MaterialTheme.typography.displaySmall, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (line.isNotEmpty()) Text(line, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        buttons()
    }
}

/** About the same amount of ink for a wide signature and a tall one. */
private fun signatureSize(w: Int, h: Int): androidx.compose.ui.unit.DpSize {
    val shape = w.toFloat() / h
    val height = kotlin.math.sqrt(9_000f / shape).coerceIn(36f, 88f)
    val width = (height * shape).coerceAtMost(230f)
    return androidx.compose.ui.unit.DpSize(width.dp, (width / shape).dp)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TopRow(top: Top, album: Album?, looking: Boolean, actions: Actions, onClick: () -> Unit) {
    val song = top.song
    // Your own song shows your own cover.
    val picture: @Composable () -> Unit = {
        if (song != null && !song.fromAddon) Cover(album, Modifier.size(48.dp), MaterialTheme.shapes.small, song)
        else AsyncImage(top.about.coverUrl, null, Modifier.size(48.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentScale = ContentScale.Crop)
    }
    if (song != null) return SongRow(song, onClick, subtitle = song.album.ifEmpty { top.about.album }, onAlbum = album?.takeIf { it.id != MusicParser.LOOSE }?.let { { actions.album(it) } }) { picture() }
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "Play", role = Role.Button, onClick = onClick).padding(horizontal = 16.dp).heightIn(min = 64.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        picture()
        Column(Modifier.weight(1f)) {
            Text(top.about.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(top.about.album, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (looking) LoadingIndicator(Modifier.size(32.dp)) else if (top.about.durationMs > 0) Text(time(top.about.durationMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // Lines the times up with rows that have a menu.
        Spacer(Modifier.width(36.dp))
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun LazyListScope.releases(title: String, all: List<Release>, looking: Any?, onOpen: (Release) -> Unit) {
    if (all.isNotEmpty()) item(title) {
        RowTitle(title)
        CardRow {
            items(all, key = { "${it.title} ${it.year}" }) { r ->
                Box {
                    AlbumCard(Album("${Addons.PREFIX}release:${r.title}", r.title, r.year?.toString().orEmpty(), r.year, emptyList(), coverUrl = r.coverUrl), { onOpen(r) }, Modifier.width(152.dp))
                    if (looking == r) Box(Modifier.size(152.dp).clip(MaterialTheme.shapes.large).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) { LoadingIndicator(color = Color.White) }
                }
            }
        }
    }
}

@Composable
private fun Similar(artist: OtherArtist, onClick: () -> Unit) = Column(Modifier.width(112.dp).clip(MaterialTheme.shapes.large).clickable(onClick = onClick).padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Box(Modifier.size(104.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        if (artist.photo != null) AsyncImage(artist.photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Rounded.Person, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text(artist.name, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** The picture at the photo's place and size, continued as its own mirror image in every direction. */
@Composable
private fun rememberMirrored(art: ImageBitmap, size: Dp, left: Dp): Brush {
    val density = LocalDensity.current
    return remember(art, size, left, density) {
        // Photos are shown square, whatever shape the file has.
        val whole = art.asAndroidBitmap()
        val edge = minOf(whole.width, whole.height)
        val square = if (whole.width == whole.height) whole else Bitmap.createBitmap(whole, (whole.width - edge) / 2, (whole.height - edge) / 2, edge, edge)
        val scale = with(density) { size.toPx() } / edge
        ShaderBrush(BitmapShader(square, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR).apply {
            setLocalMatrix(Matrix().apply { setScale(scale, scale); postTranslate(with(density) { left.toPx() }, 0f) })
        })
    }
}
