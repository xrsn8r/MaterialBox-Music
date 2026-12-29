package app.materialbox.music.data

import java.text.Normalizer

/** A film or show whose music was asked for. [item] is how MaterialBox knows it, for the way back. */
data class Film(val title: String, val show: Boolean, val item: String? = null)

/** An album with the music of a film or show: [mine], in an addon, or only known to the public catalogue. */
data class Soundtrack(val title: String, val artist: String, val year: Int?, val coverUrl: String?, val mine: Album? = null, val addon: AddonAlbum? = null)

/**
 * Tells soundtracks by their name. An album counts when nothing is left of it besides the film's title and words
 * such as "Original Motion Picture Soundtrack", which leaves out covers, tributes and "inspired by".
 */
object Soundtracks {
    fun isOf(film: Film, album: String): Boolean {
        val name = words(film.title.replace(YEAR, "")).ifEmpty { return false }
        val all = words(album)
        // "Up (Music from the Up Film)" has it twice.
        return all.indices.any { i -> i + name.size <= all.size && all.subList(i, i + name.size) == name && (all.take(i) to all.drop(i + name.size)).let { (before, after) ->
            (before + after).any { it in KIND } && fits(before, film.show) && fits(after, film.show)
        } }
    }

    /** Numbers only count after "season" or "volume": "Kites 2" is another film than "Kites". */
    private fun fits(rest: List<String>, show: Boolean) = rest.withIndex().all { (i, w) ->
        w in KIND || w in FILLER || (show && w == "part") || (w in NUMBERS || w.all(Char::isDigit)) && (rest.getOrNull(i - 1) in COUNTED || show && rest.getOrNull(i - 1) == "part" || i > 1 && rest[i - 1] in NUMBERS)
    }

    /** The film or show an album has the music of, or null when its name doesn't say it's a soundtrack. */
    fun filmOf(album: String): String? {
        var found = false
        fun noise(text: String) = words(text).let { w -> (w.isNotEmpty() && fits(w, show = false)).also { if (it && w.any { k -> k in KIND }) found = true } }
        var name = album.replace(BRACKETS) { if (noise(it.value)) " " else it.value }.trim()
        while (true) {
            val cut = DIVIDERS.findAll(name).lastOrNull() ?: break
            if (!noise(name.substring(cut.range.last + 1))) break
            name = name.take(cut.range.first).trim()
        }
        name.replace(ENDING, "").trim().let { if (it != name && it.isNotEmpty()) { found = true; name = it } }
        return name.trim(' ', '"', '\u201c', '\u201d', '-', ':').takeIf { found && it.isNotBlank() && !fits(words(it), show = true) }
    }

    /** One entry per album: your own copy first, then an addon's, then what the catalogue knows. */
    fun merged(film: Film, mine: List<Album>, addons: List<AddonAlbum>, catalogue: List<Release>): List<Soundtrack> {
        val all = mine.filter { isOf(film, it.title) }.map { Soundtrack(it.title, it.artist.orEmpty(), it.year, it.coverUrl, mine = it) } +
            addons.filter { it.kind == "album" && isOf(film, it.title) }.map { Soundtrack(it.title, it.artist.orEmpty(), it.year, it.coverUrl, addon = it) } +
            catalogue.filter { it.full && isOf(film, it.title) }.map { Soundtrack(it.title, it.artist, it.year, it.coverUrl) }
        return all.distinctBy { nameKey(it.title, it.artist) }.take(MOST)
    }

    private fun words(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase().replace("&", " and ").replace(APOSTROPHES, "").split(OTHER).filter { it.isNotEmpty() }

    private const val MOST = 20
    private val MARKS = Regex("\\p{M}+"); private val APOSTROPHES = Regex("['\u2019]"); private val OTHER = Regex("[^\\p{L}\\p{N}]+")
    private val YEAR = Regex("""\s*\((?:19|20)\d\d\)\s*$""")
    private val BRACKETS = Regex("""\([^()]*\)|\[[^\[\]]*]""")
    private val DIVIDERS = Regex("""\s*:\s+|\s+[-\u2013\u2014~]\s*|,\s+""")
    private val ENDING = Regex("""\s+(?:the\s+)?(?:original\s+)?(?:motion picture\s+|series\s+|tv\s+|television\s+|anime\s+|film\s+|movie\s+)*(?:soundtrack|score|ost)$""", RegexOption.IGNORE_CASE)
    private val KIND = setOf("soundtrack", "soundtracks", "score", "ost")
    private val COUNTED = setOf("season", "seasons", "vol", "volume", "series", "disc")
    private val NUMBERS = setOf("one", "two", "three", "four", "five", "six", "i", "ii", "iii", "iv", "v")
    private val FILLER = COUNTED + setOf(
        "original", "motion", "picture", "pictures", "film", "movie", "music", "songs", "from", "the", "a", "an", "of", "and", "to", "by", "tv", "television", "anime", "animation", "animated",
        "limited", "documentary", "feature", "official", "complete", "expanded", "extended", "deluxe", "edition", "version", "anniversary", "remastered", "album", "netflix", "hbo", "max", "apple", "amazon", "prime", "video", "hulu", "disney", "paramount", "peacock", "bbc", "fx", "amc", "showtime", "starz", "studio",
    )
}
