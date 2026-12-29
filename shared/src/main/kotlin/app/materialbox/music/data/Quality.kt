package app.materialbox.music.data

/** How good songs from addons should sound, where there's a choice. A song in TorBox is one file, so nothing can be chosen there. */
enum class Quality(val label: String, /** At most this much, or everything there is. */ val kbps: Int?, private val names: Regex) {
    LOW("Low", 128, Regex("low|\\b96|128|\\bmin|small")),
    MEDIUM("Medium", 320, Regex("high|320|medium|normal|standard")),
    LOSSLESS("Lossless", null, Regex("lossless|flac|hi-?res|max|best|master"));

    /** Pure: the files to try, the closest to this quality first. The addon has its best one first, and few devices can play the [AddonStream.rare] ones. */
    fun order(files: List<AddonStream>): List<AddonStream> {
        if (kbps == null) return files.sortedWith(compareBy({ it.rare }, { !it.lossless }))
        val most = kbps * 1.1
        return files.withIndex().sortedWith(compareBy(
            { it.value.rare },
            { (_, f) -> when { f.lossless -> 3; f.kbps == null -> 2; f.kbps > most -> 1; else -> 0 } },
            // The best of those that are small enough, or else the smallest.
            { (_, f) -> if (f.lossless || f.kbps == null) 0 else if (f.kbps > most) f.kbps else -f.kbps },
            { (i, f) -> if (f.lossless) -i else i },
        )).map { it.value }
    }

    /** What an addon in the older format is asked for: the one of its own [options] that fits, or the common name when it lists none. */
    fun ask(options: List<AddonOption>): String =
        if (options.isEmpty()) when (this) { LOW -> "LOW"; MEDIUM -> "HIGH"; LOSSLESS -> "LOSSLESS" }
        else (options.firstOrNull { it.fits() }?.value ?: (if (this == LOSSLESS) options.first() else options.last()).value)

    /** All the names it can be asked for by, the first one first. An addon can have a smaller file at hand and give that for one name, but not for another. */
    fun asks(options: List<AddonOption>): List<String> = if (this == LOSSLESS) (listOf(ask(options)) + options.filter { it.fits() }.map { it.value }).distinct().take(3) else listOf(ask(options))
    private fun AddonOption.fits() = names.containsMatchIn("$value $label".lowercase())
}
