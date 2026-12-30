package app.materialbox.music.player

import android.content.Context
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import app.materialbox.common.CarId
import app.materialbox.common.CarShelves
import app.materialbox.common.CoverProvider
import app.materialbox.common.carFolder
import app.materialbox.common.carItem
import app.materialbox.music.AppContainer
import app.materialbox.music.MusicApp
import app.materialbox.music.R
import app.materialbox.music.data.Album
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.Playlist
import app.materialbox.music.data.Smart
import app.materialbox.music.data.Song
import app.materialbox.music.ui.plain
import app.materialbox.music.ui.search
import java.io.File
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Your music, as Android Auto shows it. On Home a tap plays right away; the other tabs open first. */
@OptIn(UnstableApi::class)
class CarMusic(private val context: Context, private val container: AppContainer) : CarShelves {
    private val library get() = container.library.state.value

    /** The car may be what started the app. */
    private suspend fun awake() {
        withTimeoutOrNull(START_MS) { container.loaded.await(); if (container.settings.prefs.filterNotNull().first().token != null) container.library.state.first { it.loaded || it.error != null } }
    }

    override suspend fun shelf(id: CarId): List<MediaItem>? {
        awake()
        return when (id.kind) {
            "root" -> listOf(tab("home", "Home", R.drawable.ic_car_home), tab("albums", "Albums", R.drawable.ic_car_album, grid = true), tab("artists", "Artists", R.drawable.ic_car_artist), tab("lists", "Playlists", R.drawable.ic_car_list))
            "home" -> home()
            "albums" -> library.albums.filter { it.id != MusicParser.LOOSE }.sortedBy { filed(it.title) }.map { folder(it) }
            "artists" -> library.artists.map { a -> carFolder(CarId("artist", a.name), a.name, count(a.albums.size, "album"), a.albums.firstOrNull()?.let(::cover), grid = true) }
            "lists" -> lists().map { l -> carFolder(CarId(l.kind, l.what), l.title, count(l.songs.size, "song"), l.cover) }
            "artist" -> library.artists.firstOrNull { it.name == id.what }?.let { a -> listOf(shuffle(id, a.albums.sumOf { it.songs.size })) + a.albums.map { folder(it) } }
            else -> songs(id)?.let { all -> if (all.isEmpty()) emptyList() else listOf(shuffle(id, all.size)) + all.map { s -> carItem(id.copy(item = s.id), s.title, s.artist, cover(s)) } }
        }
    }

    private class Shown(val kind: String, val what: String, val title: String, val songs: List<Song>, val cover: Uri?)

    /** Every playlist with something to play in it. */
    private suspend fun lists(): List<Shown> {
        val smart = withTimeoutOrNull(MADE_MS) { container.made.filterNotNull().first() }?.lists.orEmpty()
        val own = container.playlists.all.value.sortedByDescending { it.pinned == true }
        return (listOf(Shown("liked", "", "Liked Songs", container.asNow(container.liked.songs.value), null), Shown("saved", "", "Downloaded", saved(), null)) +
            own.map { p -> Shown("list", p.id, p.name, of(p), p.cover?.takeIf { it.startsWith("http") }?.let(::web)) } +
            Smart.entries.map { s -> Shown("smart", s.name, s.title, smart[s].orEmpty().map { it.song }, null) })
            .filter { it.songs.isNotEmpty() }.map { if (it.cover != null) it else Shown(it.kind, it.what, it.title, it.songs, cover(it.songs.first())) }
    }

    private suspend fun home(): List<MediaItem> {
        val recent = container.settings.prefs.value?.recent.orEmpty().mapNotNull(library::album).take(FEW)
        val new = library.albums.filter { it.id != MusicParser.LOOSE && it !in recent }.sortedByDescending { it.addedAt }.take(FEW)
        fun album(a: Album, group: String) = carItem(CarId("album", a.id, a.songs.first().id), a.title, a.artist, cover(a), group)
        return recent.map { album(it, "Jump back in") } + lists().map { l -> carItem(CarId(l.kind, l.what, ""), l.title, "Shuffle ${count(l.songs.size, "song")}", l.cover, "Your playlists") } + new.map { album(it, "New in your library") }
    }

    private fun saved(): List<Song> = container.offline.songs.value.filterValues { it.done }.keys.mapNotNull(container::song).sortedWith(compareBy<Song> { it.album.lowercase() }.thenBy { it.disc ?: 1 }.thenBy { it.track ?: 0 })
    private fun of(list: Playlist) = container.asNow(list.entries.mapNotNull { it.song })

    /** The songs on a shelf, or null when it's gone. */
    private suspend fun songs(id: CarId): List<Song>? = when (id.kind) {
        "album" -> library.album(id.what)?.songs
        "artist" -> library.artists.firstOrNull { it.name == id.what }?.albums?.flatMap { it.songs }
        "liked" -> container.asNow(container.liked.songs.value)
        "saved" -> saved()
        "list" -> container.playlists.all.value.firstOrNull { it.id == id.what }?.let(::of)
        "smart" -> lists().firstOrNull { it.kind == "smart" && it.what == id.what }?.songs
        "song" -> container.song(id.what)?.let(::listOf)
        else -> null
    }

    override suspend fun search(words: String): List<MediaItem> {
        awake()
        val found = search(library, words)
        return found?.songs.orEmpty().take(FEW * 2).map { song(it, "Songs") } + found?.artists.orEmpty().map { a -> carFolder(CarId("artist", a.name), a.name, count(a.albums.size, "album"), a.albums.firstOrNull()?.let(::cover), "Artists", grid = true) } +
            found?.albums.orEmpty().take(FEW).map { folder(it, "Albums") } + fromAddons(words).map { song(it, "From your addons") }
    }

    private suspend fun fromAddons(words: String): List<Song> {
        if (words.isBlank()) return emptyList()
        val all = withTimeoutOrNull(ADDONS_MS) { container.askAddons(words) }.orEmpty().flatMap { it.songs.take(FEW) }.distinctBy { it.id }.take(FEW * 2)
        container.addons.remember(all)
        return all
    }

    // ---- Playing

    override suspend fun play(id: CarId, player: Player): MediaItemsWithStartPosition? {
        awake()
        return start(songs(id) ?: return null, id.item, player)
    }

    /** Begins with [first]; without one, the songs are shuffled. */
    private suspend fun start(all: List<Song>, first: String?, player: Player): MediaItemsWithStartPosition? {
        val songs = container.playable(all).ifEmpty { return null }
        // Songs from last time would otherwise come back over these.
        container.own.connect(); withTimeoutOrNull(READY_MS) { container.own.ready.first { it } }
        container.addons.remember(songs)
        container.connect.playHere(); container.own.replaced()
        val shuffle = first.isNullOrEmpty() && songs.size > 1
        val at = if (shuffle) songs.indices.random() else songs.indexOfFirst { it.id == first }.coerceAtLeast(0)
        player.shuffleModeEnabled = shuffle
        songs.map { it.albumId }.distinct().singleOrNull()?.takeIf { library.album(it) != null && it != MusicParser.LOOSE }?.let { container.settings.playedAlbum(it) }
        return MediaItemsWithStartPosition(songs.mapNotNull { container.mediaItem(it.id) }, at, 0)
    }

    override suspend fun ask(words: String, player: Player): MediaItemsWithStartPosition? {
        awake()
        val wanted = plain(words).replace(SMALL, " ").trim()
        if (wanted.isEmpty()) return last(player) ?: start(container.asNow(container.liked.songs.value).ifEmpty { library.songs.values.toList() }, null, player)
        fun String.fits() = plain(this).replace(SMALL, " ").trim() == wanted
        library.artists.firstOrNull { it.name.fits() }?.let { return start(it.albums.flatMap { a -> a.songs }, null, player) }
        lists().firstOrNull { it.title.fits() }?.let { return start(it.songs, null, player) }
        library.albums.firstOrNull { it.title.fits() || "${it.title} ${it.artist}".fits() }?.let { return start(it.songs, it.songs.first().id, player) }
        val found = search(library, wanted)?.songs?.firstOrNull() ?: fromAddons(words).firstOrNull() ?: return null
        return start(listOf(found), found.id, player)
    }

    override suspend fun last(player: Player): MediaItemsWithStartPosition? {
        awake(); container.own.connect(); withTimeoutOrNull(READY_MS) { container.own.ready.first { it } }
        val now = container.own.now.value
        val saved = if (now.queue.isNotEmpty()) SavedQueue(now.queue, now.index, container.own.positionMs, now.added, now.order, now.repeat) else container.own.saved() ?: return null
        val items = saved.songs.map { container.mediaItem(it) }; val list = items.filterNotNull().ifEmpty { return null }
        val gone = items.getOrNull(saved.index) == null
        return MediaItemsWithStartPosition(list, items.take(saved.index).count { it != null }.coerceAtMost(list.lastIndex), if (gone) C.TIME_UNSET else saved.positionMs)
    }

    // ---- How it looks

    private fun tab(kind: String, title: String, @DrawableRes icon: Int, grid: Boolean = false) = carFolder(CarId(kind), title, cover = Uri.parse("android.resource://${context.packageName}/$icon"), grid = grid)
    private fun folder(a: Album, group: String? = null) = carFolder(CarId("album", a.id), a.title, listOfNotNull(a.artist, a.year?.toString()).joinToString(" · ").ifEmpty { null }, cover(a), group)
    private fun song(s: Song, group: String) = carItem(CarId("song", s.id, s.id), s.title, s.artist, cover(s), group)
    private fun shuffle(id: CarId, songs: Int) = carItem(id.copy(item = ""), "Shuffle", count(songs, "song"), Uri.parse("android.resource://${context.packageName}/${R.drawable.ic_car_shuffle}"))
    private fun count(n: Int, of: String) = if (n == 1) "1 $of" else "$n ${of}s"
    private fun filed(s: String) = plain(s).removePrefix("the ")
    private fun web(url: String) = CoverProvider.address(context, "web $url")
    private fun cover(a: Album): Uri = CoverProvider.address(context, "album ${a.id}")
    private fun cover(s: Song): Uri? = when {
        s.fromAddon && s.coverUrl != null -> web(s.coverUrl!!)
        s.fromAddon || s.albumId == MusicParser.LOOSE -> CoverProvider.address(context, "song ${s.id}")
        else -> CoverProvider.address(context, "album ${s.albumId}")
    }

    private companion object {
        const val FEW = 6
        const val START_MS = 15_000L
        const val READY_MS = 5_000L
        const val MADE_MS = 3_000L
        const val ADDONS_MS = 8_000L
        /** Words that are said, but aren't part of a name. */
        val SMALL = Regex("\\b(by|the|songs?|music|album|artist|playlist|some)\\b|[^\\p{L}\\p{N}]+").let { r -> Regex("(${r.pattern})+") }
    }
}

/** Opens the covers that [CarMusic] names. */
class CarCovers : CoverProvider() {
    override suspend fun cover(what: String): File? {
        val app = context!!.applicationContext as MusicApp; val c = app.container; val (kind, name) = what.split(' ', limit = 2)
        if (kind != "web") withTimeoutOrNull(10_000) { c.loaded.await() }
        return when (kind) {
            "web" -> fromWeb(app, c.web, name)
            "album" -> c.library.state.value.album(name)?.let { c.library.cover(it) }
            "song" -> c.song(name)?.let { c.library.cover(it) }
            else -> null
        }
    }
}
