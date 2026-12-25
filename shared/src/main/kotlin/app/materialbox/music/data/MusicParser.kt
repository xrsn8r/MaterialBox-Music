package app.materialbox.music.data

/**
 * Makes albums and songs out of folder and file names, for before (or without) reading tags.
 * TorBox only knows paths such as "Artist - Album (1997) [FLAC]/CD1/01 - Title.flac".
 */
object MusicParser {
    /** What Android can play. */
    val AUDIO = setOf("flac", "mp3", "m4a", "aac", "ogg", "oga", "opus", "wav")
    private val IMAGES = setOf("jpg", "jpeg", "png", "webp")
    const val LOOSE = "loose"

    private val YEAR = Regex("""(?:19|20)\d\d""")
    private val DISC = Regex("""^(?:cd|disc|disk|side)[\s._-]*(\d{1,2})\b.*""", RegexOption.IGNORE_CASE)
    private val EXTRAS = Regex("""^(?:scans?|art(?:work)?|covers?|booklet)$""", RegexOption.IGNORE_CASE)
    private val TECH = Regex(
        """\b(?:flac|mp3|aac|alac|ogg|opus|wav|m4a|v0|\d{2,3}\s?k(?:bps)?|320|lossless|hi-?res|web(?:-?dl)?|cd-?rip|vinyl|lp|16.?bit|24.?bit|\d{2,3}(?:\.\d)?\s?khz|16-44|24-\d{2,3}|eac|log|cue)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val VARIOUS = Regex("""^(?:va|various(?: artists)?)$""", RegexOption.IGNORE_CASE)

    fun albums(downloads: List<Download>): List<Album> {
        val loose = ArrayList<Song>()
        val albums = downloads.flatMap { d ->
            val files = d.files.map { File(it, it.path.split('/').filter(String::isNotEmpty)) }.filter { it.parts.isNotEmpty() }
            val audio = best(files.filter { it.extension in AUDIO })
            if (audio.size == 1 && audio[0].parts.size == 1) {
                loose += song(audio[0], d, LOOSE, "Singles", null, null, numbered = false)
                return@flatMap emptyList()
            }
            val folders = audio.groupBy { it.albumFolder }
            folders.map { (folder, songs) -> album(d, folder, songs, files, only = folders.size == 1) }
        }
        val singles = if (loose.isEmpty()) emptyList() else listOf(Album(LOOSE, "Singles", null, null, loose.sortedBy { it.title.lowercase() }))
        return albums.sortedByDescending { it.addedAt } + singles
    }

    /** The same song in several formats side by side counts once: lossless first, then the biggest. */
    private fun best(audio: List<File>): List<File> = audio.groupBy { it.parts.dropLast(1) to it.stem }.values.map { same ->
        same.maxWith(compareBy<File> { it.extension == "flac" }.thenBy { it.extension == "wav" }.thenBy { it.file.size })
    }

    private class File(val file: RemoteFile, val parts: List<String>) {
        val name = parts.last()
        val extension = name.substringAfterLast('.', "").lowercase()
        val stem = name.substringBeforeLast('.').lowercase()
        private val folders = parts.dropLast(1)
        val disc: Int? = folders.lastOrNull()?.let { DISC.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }
        val albumFolder: List<String> = if (disc != null) folders.dropLast(1) else folders
        val artFolder: List<String> = if (folders.lastOrNull()?.let(EXTRAS::matches) == true) folders.dropLast(1) else albumFolder
    }

    private fun album(d: Download, folder: List<String>, songs: List<File>, all: List<File>, only: Boolean): Album {
        val id = "${d.type}:${d.id}/${folder.joinToString("/")}"
        val named = folder(folder.lastOrNull() ?: d.name)
        val parent = folder.getOrNull(folder.size - 2)?.let { folder(it) }
        val artist = named.artist ?: parent?.let { it.artist ?: it.title }
        val various = artist == null || VARIOUS.matches(artist)
        val numbered = songs.size > 1 && songs.all { it.name.first().isDigit() }
        val tracks = songs.map { song(it, d, id, named.title, artist.takeUnless { various }, artist, numbered) }
            .sortedWith(compareBy<Song> { it.disc ?: 1 }.thenBy { it.track ?: Int.MAX_VALUE }.thenBy { it.title.lowercase() })
        return Album(
            id, named.title, if (artist != null && various) "Various artists" else artist, named.year, tracks,
            // An album on its own can also have its pictures in a folder with any name.
            (cover(all.filter { it.artFolder == folder }, songs) ?: if (only) cover(all, songs) else null)?.let { "${FileRef(d.type, d.id, it.file.id)}" }, d.addedAt,
        )
    }

    /** The front cover, by name first; any other picture only if it's the only choice. Huge scans are skipped. */
    private fun cover(files: List<File>, songs: List<File>): File? = files
        .filter { it.extension in IMAGES && it.file.size in 1..MAX_COVER }
        // Spectrograms and the like are named after the song they belong to.
        .filter { image -> "spectr" !in image.stem && (songs.size == 1 || songs.none { image.stem.startsWith(it.stem) }) }
        .minByOrNull {
            val n = it.name.lowercase()
            when {
                n.startsWith("cover") -> 0
                n.startsWith("folder") -> 1
                "front" in n -> 2
                "cover" in n || "album" in n -> 3
                "back" in n || "inlay" in n || "disc" in n || n.startsWith("cd") || "thumb" in n -> 5
                else -> 4
            }
        }

    data class Folder(val artist: String?, val title: String, val year: Int?)

    fun folder(raw: String): Folder {
        var s = raw
        scene(raw)?.let { return it }
        if (' ' !in s) s = s.replace('_', ' ').let { if (' ' in it) it else it.replace('.', ' ') }
        var year: Int? = null
        // Square and curly brackets hold formats and catalogue numbers. Round ones can be part of the title.
        s = Regex("""[\[{][^\]}]*[\]}]""").replace(s) { m -> year = year ?: only(m.value); " " }
        s = Regex("""\([^)]*\)""").replace(s) { m ->
            val inner = m.value.drop(1).dropLast(1)
            when {
                only(inner) != null -> { year = year ?: only(inner); " " }
                TECH.containsMatchIn(inner) -> { year = year ?: YEAR.find(inner)?.value?.toInt(); " " }
                Regex("""\d{4}\s*[-–]\s*\d{4}""").matches(inner) -> " "
                else -> m.value
            }
        }
        val parts = s.replace('–', '-').split(Regex("""\s+-\s+|\s+-$|^-\s+""")).map(::tidy).filter { it.isNotEmpty() }.toMutableList()
        // "Artist - 1997 - Album" and "1997 - Album". A year on its own at the end may be the title ("1989").
        if (parts.size > 1) parts.dropLast(1).firstOrNull { it.matches(YEAR) }?.let { year = year ?: it.toInt(); parts.remove(it) }
        while (parts.size > 1 && TECH.replace(parts.last(), "").none(Char::isLetterOrDigit)) parts.removeAt(parts.size - 1)
        if (parts.isEmpty()) return Folder(null, tidy(raw).ifEmpty { "Unknown album" }, year)
        if (parts.size == 1) {
            val lead = Regex("""^((?:19|20)\d\d)[.\s]+(.+)$""").matchEntire(parts[0])
            return if (lead != null && year == null) Folder(null, lead.groupValues[2], lead.groupValues[1].toInt()) else Folder(null, parts[0], year)
        }
        return Folder(parts[0], parts.drop(1).joinToString(" - "), year)
    }

    /** "Artist_Name-Album_Name-WEB-FLAC-2019-GROUP" */
    private fun scene(raw: String): Folder? {
        if (' ' in raw) return null
        val parts = raw.split('-')
        val year = parts.indexOfLast { it.matches(YEAR) }
        if (parts.size < 4 || year < 2 || year != parts.size - 2) return null
        val title = parts.subList(1, year).takeWhile { !TECH.matches(it) && !it.startsWith("(") }.ifEmpty { return null }
        fun words(s: String) = tidy(s.replace('_', ' ').let { if (' ' in it) it else it.replace('.', ' ') })
        return Folder(words(parts[0]), words(title.joinToString("-")), parts[year].toInt())
    }

    private fun only(text: String): Int? = text.trim('[', ']', '{', '}', ' ').takeIf { it.matches(YEAR) }?.toInt()
    private fun tidy(s: String) = s.replace(Regex("""\s+"""), " ").trim(' ', '-', '_', '.')

    private fun song(f: File, d: Download, albumId: String, album: String, artist: String?, folderArtist: String?, numbered: Boolean): Song {
        val n = name(f.name.substringBeforeLast('.'), numbered)
        var title = n.title
        var by = artist
        val dash = title.indexOf(" - ")
        if (dash > 0) {
            val left = title.take(dash).trim(); val right = title.drop(dash + 3).trim()
            when {
                right.isEmpty() -> {}
                folderArtist != null && left.equals(folderArtist, ignoreCase = true) -> title = right.removePrefix("$album - ")
                artist == null -> { by = left; title = right }
            }
        }
        return Song("${FileRef(d.type, d.id, f.file.id)}", title.ifEmpty { f.name }, by, albumId, album, f.disc ?: n.disc, n.track, f.extension.uppercase(), f.file.size)
    }

    data class Name(val disc: Int?, val track: Int?, val title: String)

    /** [numbered]: every file in the folder starts with a number, so "99 Problems" there is track 99. */
    fun name(raw: String, numbered: Boolean): Name {
        val s = tidyName(raw)
        Regex("""^(\d{1,2})[-.](\d{2})[\s.\-]+(\D.*)$""").matchEntire(s)?.let { (d, t, title) -> return Name(d.toInt(), t.toInt(), title.trim()) }
        Regex("""^(\d{1,3})\s*[.)\-]\s*(.+)$""").matchEntire(s)?.let { (t, title) -> return numbered(t, title) }
        Regex("""^(\d{1,3})\s+(.+)$""").matchEntire(s)?.let { (t, title) -> if (numbered || t.startsWith("0")) return numbered(t, title) }
        Regex("""^([A-H])(\d{1,2})[\s.\-]+(.+)$""").matchEntire(s)?.let { (side, t, title) -> return Name(null, (side[0] - 'A') * 20 + t.toInt(), title.trim()) }
        // "Artist - Album - 01 - Title"
        Regex("""^(.+?) - (\d{1,3})(?: - |\. | )(.+)$""").matchEntire(s)?.let { (lead, t, title) -> return numbered(t, if (numbered) title else "${lead.substringBefore(" - ")} - $title") }
        return Name(null, null, s)
    }

    private operator fun MatchResult.component1() = groupValues[1]
    private operator fun MatchResult.component2() = groupValues[2]
    private operator fun MatchResult.component3() = groupValues[3]

    private fun numbered(number: String, title: String): Name {
        val n = number.toInt()
        // "203": disc 2, track 3
        return if (number.length == 3 && n > 100 && n % 100 != 0) Name(n / 100, n % 100, title.trim()) else Name(null, n, title.trim())
    }

    private fun tidyName(s: String) = (if (' ' in s) s else s.replace('_', ' ')).replace('–', '-').replace(Regex("""\s+"""), " ").trim()

    private const val MAX_COVER = 12_000_000L
}
