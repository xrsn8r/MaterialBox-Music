package app.materialbox.music.data

/** Playlists as a table, one song in each row, with the column names that other music services look for when they import one. */
object Csv {
    class Row(val list: String, val title: String, val artist: String, val album: String, val durationMs: Long)

    fun of(list: String, songs: List<Song>) = songs.map { Row(list, it.title, it.artist.orEmpty(), it.album, it.durationMs) }

    /** Songs that weren't found are in it too, by the name they have on Spotify. */
    fun of(p: Playlist) = p.entries.map { e -> e.song?.let { Row(p.name, it.title, it.artist ?: e.artist, it.album, it.durationMs.takeIf { ms -> ms > 0 } ?: e.durationMs) } ?: Row(p.name, e.title, e.artist, "", e.durationMs) }

    fun write(rows: List<Row>): String = buildString {
        line("Track name", "Artist name", "Album", "Playlist name", "Duration (ms)")
        rows.forEach { line(it.title, it.artist, it.album, it.list, if (it.durationMs > 0) "${it.durationMs}" else "") }
    }

    /** A name for the file, without what file systems don't take. */
    fun fileName(name: String) = name.map { if (it in "\\/:*?\"<>|" || it.isISOControl()) ' ' else it }.joinToString("").replace(Regex(" +"), " ").trim(' ', '.').take(80).trim().ifEmpty { "Playlist" } + ".csv"

    private fun StringBuilder.line(vararg cells: String) { cells.joinTo(this, ",") { quoted(it) }; append("\r\n") }
    private fun quoted(s: String) = if (s.any { it in ",\"\r\n" } || s != s.trim()) "\"" + s.replace("\"", "\"\"") + "\"" else s
}
