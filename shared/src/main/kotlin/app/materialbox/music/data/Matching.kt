package app.materialbox.music.data

import kotlin.math.abs

/**
 * Finds the song someone means among search results. It's only [sure] when title, artist, version and
 * length all agree; a live take or a remix with the right name isn't the right song.
 */
object Matching {
    class Verdict(val sure: Song?, /** The closest ones, best first, for choosing by hand. */ val maybe: List<Song>)

    /**
     * Your own songs count from the first; an addon's need their length, or no rival, to be certain. When several addons
     * have the same take, it's the one whose songs come first in [found].
     */
    fun judge(title: String, artists: List<String>, durationMs: Long, found: List<Song>, /** Any recording of the right version will do. */ easy: Boolean = false): Verdict {
        val want = key(title); val version = versions(title)
        class Checked(val song: Song) {
            val named = key(song.title) == want
            val by = artists.isEmpty() || isBy(song.artist, artists)
            val away = if (durationMs > 0 && song.durationMs > 0) abs(song.durationMs - durationMs) else null
            val version = versions(song.title) == version && ((away ?: Long.MAX_VALUE) <= SAME_TAKE_MS || versions(song.album).all { it !in OTHER_TAKES || it in version })
            val right = named && by && this.version && (away == null || away <= CLOSE_MS)
            val score = (if (named) 5 else if (key(song.title).let { it.length > 3 && (it in want || want in it) }) 2 else 0) + (if (by) 4 else 0) + (if (this.version) 2 else 0) +
                (when { away == null -> 0; away <= SAME_TAKE_MS -> 3; away <= CLOSE_MS -> 2; away <= 15_000 -> 1; else -> 0 }) + (if (song.fromAddon) 0 else 1)
        }
        val all = found.distinctBy { it.id }.map(::Checked)
        val right = all.filter { it.right }
        val order = found.filter { it.fromAddon }.map { Addons.addonOf(it.id) }.distinct()
        val sure = right.filter { !it.song.fromAddon || it.away != null }.minWithOrNull(compareBy(
            { it.song.fromAddon }, { it.song.fromAddon && it.away!! > SAME_TAKE_MS }, { if (it.song.fromAddon) order.indexOf(Addons.addonOf(it.song.id)) else 0 }, { it.away ?: CLOSE_MS },
        ))
            ?: right.singleOrNull()?.takeIf { one -> all.none { it !== one && it.named && it.by } }
            ?: right.firstOrNull()?.takeIf { easy }
        return Verdict(sure?.song, all.filter { it.score >= 5 }.sortedByDescending { it.score }.map { it.song }.take(MAYBE))
    }

    /** What to type into a search: the song and its main artist, without the extras. */
    fun query(title: String, artists: List<String>) = listOfNotNull(artists.firstOrNull(), bare(title)).joinToString(" ")

    /** A title without what doesn't change the song: guests, "2011 Remaster", "Album Version", which film it's from. */
    private fun bare(title: String) = IN_BRACKETS.replace(title) { if (HARMLESS.containsMatchIn(it.groupValues[1].trim())) "" else it.value }.replace(AFTER_DASH, "").replace(GUESTS, "").trim().ifEmpty { title.trim() }
    internal fun key(title: String) = CoverSearch.plain(bare(title).replace(PART, "part ")).ifEmpty { title.trim().lowercase() }

    /** Words that make it a different recording. */
    internal fun versions(title: String): Set<String> = VERSION.findAll(title.replace('’', '\'').replace(ORIGINAL, "")).map { it.value.lowercase().filter(Char::isLetter) }.map { if (it == "acappella") "acapella" else it }.toSet()

    private fun isBy(artist: String?, wanted: List<String>): Boolean {
        val a = name(artist ?: return false); val main = name(wanted.first())
        if (main.isEmpty()) return artist.trim().equals(wanted.first().trim(), ignoreCase = true)
        // "Ivy Lane", and also "Ivy Lane, Moss" or "Moss & Ivy Lane", but not "Ivy Lane Tribute Band".
        return a == main || a == name(wanted.joinToString("")) || artist.split(BETWEEN).any { name(it) == main } ||
            // A band with a comma or "and" in its name, followed by guests.
            Regex("^" + Regex.escape(wanted.first().trim()) + """\s*(?:[,;/&(]|\s(?:feat|ft|featuring|with|x|and)\b)""", RegexOption.IGNORE_CASE).containsMatchIn(artist.trim())
    }
    private fun name(s: String) = CoverSearch.plain(s).removePrefix("the")

    private val HARMLESS = Regex("""(?:\bfeat\b|\bft\b|\bfeaturing\b|^with\b|\bprod\b|remaster|album version|single version|original (?:mix|version|recording)|bonus track|deluxe|\bmono\b|\bstereo\b|\bexplicit\b|^from\b|soundtrack)""", RegexOption.IGNORE_CASE)
    private val IN_BRACKETS = Regex("""\s*[(\[]([^)\]]*)[)\]]""")
    private val AFTER_DASH = Regex("""\s+-\s+(?=(?:from|with|feat|ft)\b|(?:\d{4}\s+-\s+)?[^-]*(?:remaster|album version|single version|original (?:mix|version)|bonus track|deluxe|\bmono\b|\bstereo\b|soundtrack)).*$""", RegexOption.IGNORE_CASE)
    private val GUESTS = Regex("""\s+(?:feat|ft|featuring)\b.*$""", RegexOption.IGNORE_CASE)
    private val PART = Regex("""\b(?:pt|part)\b\.?\s*""", RegexOption.IGNORE_CASE)
    private val ORIGINAL = Regex("""original (?:mix|version)""", RegexOption.IGNORE_CASE)
    private val VERSION = Regex("""\b(?:live|acoustic|unplugged|remix(?:ed)?|mix|instrumental|karaoke|demo|sped[ -]up|slowed|nightcore|cover|taylor's version|edit|extended|a ?cappella|acapella|orchestral|tribute|clean|censored|rehearsal|sessions?|in the style of|made famous by|reprise|8[ -]bit|lullaby|piano)\b""", RegexOption.IGNORE_CASE)
    private val OTHER_TAKES = setOf("live", "acoustic", "unplugged", "remix", "remixed", "instrumental", "karaoke", "tribute", "cover", "inthestyleof", "madefamousby", "demo", "nightcore", "lullaby", "bit")
    private val BETWEEN = Regex("""\s*[,;/&]\s*|\s+(?:feat|ft|featuring|with|x|and)\b\.?\s*""", RegexOption.IGNORE_CASE)

    private const val SAME_TAKE_MS = 2_000L
    private const val CLOSE_MS = 4_000L
    private const val MAYBE = 6
}
