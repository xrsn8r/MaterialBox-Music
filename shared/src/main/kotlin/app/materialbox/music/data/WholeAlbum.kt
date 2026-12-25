package app.materialbox.music.data

internal val GUESTS = Regex("""\s+(?:feat|ft|featuring)\b.*$""", RegexOption.IGNORE_CASE)

/** An album or song by name: capitals, accents, guests and "(Deluxe Edition)" don't matter. */
internal fun nameKey(title: String, artist: String?) = "${titleKey(title)}\n${CoverSearch.plain(mainArtist(artist.orEmpty())).removePrefix("the")}"
/** "Ivy Lane" for "Ivy Lane, Moss". Only good for comparing: some bands have a comma in their name. */
internal fun mainArtist(artist: String) = artist.split(MORE_ARTISTS, 2).first().ifBlank { artist }
private val MORE_ARTISTS = Regex("""[,;/]|\s+(?:feat|ft|featuring|with)\b\.?|\s+&\s+""", RegexOption.IGNORE_CASE)
internal fun sameTitle(a: String, b: String) = titleKey(a) == titleKey(b)
private fun titleKey(title: String) = CoverSearch.plain(CoverSearch.core(title).replace(GUESTS, "")).ifEmpty { title.trim().lowercase() }

/** Only a few songs, numbers missing between them, or put together from several downloads: probably not all there. It may still be a real single. */
val Album.looksPartial: Boolean get() = id != MusicParser.LOOSE && !fromAddon &&
    (songs.size <= 3 || songs.distinctBy { it.id.substringBeforeLast(':') }.size > 1 || songs.groupBy { it.disc ?: 1 }.values.any { d -> (d.maxOfOrNull { it.track ?: 0 } ?: 0) > d.size })

fun Album.isSameAs(title: String, artist: String?): Boolean = titleKey(this.title) == titleKey(title) && this.artist != null && (artist == null || CoverSearch.same(artist, this.artist))

/** All of the album, with your own songs in their places. Null when [full] has nothing to add, or turns out to be a different album. */
fun Album.filledFrom(full: Album): Album? {
    val mine = songs.groupByTo(LinkedHashMap()) { titleKey(it.title) }
    var matched = 0
    val all = full.songs.map { s ->
        val own = mine[titleKey(s.title)]?.removeFirstOrNull() ?: return@map s
        matched++; own.copy(track = s.track ?: own.track, disc = s.disc ?: own.disc)
    }
    // All there already: the other one can still know the order.
    if (matched == 0 || matched == all.size && songs.none { it.track == null }) return null
    return copy(songs = all + mine.values.flatten(), year = year ?: full.year)
}

/**
 * Songs of one album that were added to TorBox one by one arrive as an album each. This puts them back together.
 * Albums that share a song stay apart: those are two copies, not two parts. A lone song that's already there counts once.
 */
fun List<Album>.joined(): List<Album> {
    val same = filter { it.artist != null && it.id != MusicParser.LOOSE }.groupBy { nameKey(it.title, it.artist) }.values.filter { g -> g.size > 1 && g.any { it.looksPartial } }
    if (same.isEmpty()) return this
    val replaced = HashMap<String, Album?>()
    for (group in same) {
        val whole = ArrayList<MutableList<Album>>()
        // The oldest first, so the album keeps its id (and its cover) when the next song arrives.
        for (a in group.sortedBy { it.addedAt }) {
            val titles = a.songs.map { titleKey(it.title) }.toSet()
            if (a.songs.size == 1 && whole.any { w -> w.any { b -> b.songs.any { titleKey(it.title) in titles } } }) { replaced[a.id] = null; continue }
            val into = whole.firstOrNull { w -> (a.looksPartial || w.all { it.looksPartial }) && w.none { b -> b.songs.any { titleKey(it.title) in titles } } }
            if (into != null) into += a else whole += mutableListOf(a)
        }
        for (parts in whole) if (parts.size > 1) {
            val first = parts.first()
            parts.forEach { replaced[it.id] = null }
            replaced[first.id] = first.copy(
                songs = parts.flatMap { it.songs }.map { it.copy(albumId = first.id, album = first.title) }.sortedWith(compareBy<Song> { it.disc ?: 1 }.thenBy { it.track ?: Int.MAX_VALUE }.thenBy { it.title.lowercase() }),
                // Without a name for the whole album each part has its own guests; the shortest is the one without any.
                artist = parts.mapNotNull { it.artist }.minBy { it.length }, year = parts.firstNotNullOfOrNull { it.year }, coverFile = parts.firstNotNullOfOrNull { it.coverFile }, addedAt = parts.last().addedAt,
            )
        }
    }
    val (loose, albums) = mapNotNull { if (it.id in replaced) replaced[it.id] else it }.partition { it.id == MusicParser.LOOSE }
    return albums.sortedByDescending { it.addedAt } + loose
}

/**
 * "Title - Artist" in a file name reads as an album by the wrong name until its tags are known.
 * When what looks like the title is an artist you have, and the other isn't, they're turned around.
 */
fun List<Album>.turnedAround(tagged: Set<String>): List<Album> {
    fun untagged(a: Album) = a.songs.size == 1 && a.id != MusicParser.LOOSE && a.songs[0].id !in tagged
    val artists = filterNot(::untagged).mapNotNullTo(HashSet()) { a -> a.artist?.let { CoverSearch.plain(mainArtist(it)) } }
    return map { a ->
        val artist = a.artist
        if (!untagged(a) || artist == null || CoverSearch.plain(mainArtist(a.title)) !in artists || CoverSearch.plain(mainArtist(artist)) in artists) a
        else a.copy(title = artist, artist = a.title, songs = a.songs.map { it.copy(title = artist, artist = a.title, album = artist) })
    }
}
