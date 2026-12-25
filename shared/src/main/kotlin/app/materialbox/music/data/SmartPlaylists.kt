package app.materialbox.music.data

/** Playlists that fill themselves. [later] says when an empty one fills up. */
enum class Smart(val title: String, val about: String, val later: String) {
    REPEAT("On repeat", "What you've played most in the last 30 days", "Fills up once you've played a few songs more than once."),
    MOST("Most played", "Your favourites of all time", "Fills up once you've played a few songs more than once."),
    NEW("Recently added", "The newest music in your TorBox", "Fills up when there's music in your TorBox."),
    FORGOTTEN("Not heard in a while", "You used to play these, but not in the last two months", "Fills up once you haven't played some of your favourites for two months."),
    UNPLAYED("Not played yet", "Music in your TorBox you haven't tried, in a new order every day", "Fills up once you've played your first songs."),
}

/** A song of such a playlist, how often it was played in its time, and when last. Never played is 0. */
data class SmartSong(val song: Song, val plays: Int, val last: Long)

object SmartPlaylists {
    /** With fewer songs than this it isn't much of a playlist. */
    private const val FEW = 5
    private const val LONG = 100
    private const val SHORT = 50
    private const val DAY = 24 * 60 * 60_000L

    private class Heard(var plays: Int = 0, var lately: Int = 0, var last: Play)

    /** Pure. [whereabouts] says how a song is known now, and whether it can be played; ones that can't are left out. */
    fun fill(pages: List<HistoryPage>, library: LibraryState, whereabouts: (Song) -> Pair<Song, Boolean>, now: Long): Map<Smart, List<SmartSong>> {
        // Going by names, because a song gets a new id when it's added to TorBox again.
        val keys = HashMap<Song, String>(); fun key(s: Song) = keys.getOrPut(s) { nameKey(s.title, s.artist) }
        val heard = HashMap<String, Heard>()
        pages.forEach { page -> page.plays.forEach { p ->
            val h = heard.getOrPut(key(p.song)) { Heard(last = p) }
            h.plays++; if (p.at >= now - 30 * DAY) h.lately++
            if (p.at > h.last.at) h.last = p
        } }
        val mine = HashMap<String, Song>(); library.songs.values.forEach { mine.putIfAbsent(key(it), it) }
        fun known(name: String, h: Heard): Song? = whereabouts(mine[name] ?: h.last.song).let { (s, there) -> s.takeIf { there } }
        fun played(most: Int, count: (Heard) -> Int, order: Comparator<Heard> = compareByDescending(count).thenByDescending { it.last.at }, which: (Heard) -> Boolean = { true }) =
            heard.entries.filter { which(it.value) && count(it.value) >= 2 }.sortedWith { a, b -> order.compare(a.value, b.value) }.asSequence()
                .mapNotNull { (name, h) -> known(name, h)?.let { SmartSong(it, count(h), h.last.at) } }.distinctBy { it.song.id }.take(most).toList()
        fun fromLibrary(songs: Sequence<Song>, most: Int) = songs.distinctBy { it.id }.take(most).map { s -> heard[key(s)].let { SmartSong(s, it?.plays ?: 0, it?.last?.at ?: 0) } }.toList()

        // An order that stays the same all day, also when a song has been played and leaves.
        val day = now / DAY
        return mapOf(
            Smart.REPEAT to played(SHORT, { it.lately }),
            Smart.MOST to played(LONG, { it.plays }),
            Smart.NEW to fromLibrary(library.albums.asSequence().filter { it.id != MusicParser.LOOSE }.flatMap { it.songs }, LONG),
            Smart.FORGOTTEN to played(SHORT, { it.plays }) { it.last.at < now - 60 * DAY },
            Smart.UNPLAYED to if (heard.isEmpty()) emptyList() else fromLibrary(library.songs.values.asSequence().filter { key(it) !in heard }.sortedBy { spread(it.id.hashCode() + day) }, SHORT),
        ).mapValues { (_, songs) -> songs.takeIf { it.size >= FEW }.orEmpty() }
    }

    /** Neighbouring numbers end up far apart. */
    private fun spread(n: Long): Long { var x = n * -0x61c8864680b583ebL; x = (x xor (x ushr 30)) * -0x40a7b892e31b1a47L; return x xor (x ushr 27) }
}
