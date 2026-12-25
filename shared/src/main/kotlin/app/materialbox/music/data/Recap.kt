package app.materialbox.music.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class PartOfDay(val label: String, val hours: IntRange) {
    MORNING("morning", 5..11), AFTERNOON("afternoon", 12..16), EVENING("evening", 17..21), NIGHT("night", 22..28);

    companion object { fun of(hour: Int) = entries.first { hour in it.hours || hour + 24 in it.hours } }
}

/** A year of listening. */
class Recap(
    val year: Int, val listening: Listening,
    /** The first day something was counted, and on how many days there was music. */
    val first: LocalDate, val days: Int,
    /** Listening time for each month, from January, and for each hour of the day. */
    val months: List<Long>, val hours: List<Long>,
    val busiest: LocalDate, val busiestMs: Long,
    /** The most days in a row with music. */
    val streak: Int,
) {
    val part: PartOfDay = PartOfDay.entries.maxBy { p -> p.hours.sumOf { hours[it % 24] } }
    val bestMonth: Int = months.indices.maxBy { months[it] }

    companion object {
        /** With fewer plays there's little to tell. */
        const val ENOUGH = 20

        private fun Play.date(zone: ZoneId) = Instant.ofEpochMilli(at).atZone(zone)

        /** The years there's something to tell about, newest first. */
        fun years(pages: List<HistoryPage>, zone: ZoneId = ZoneId.systemDefault()): List<Int> =
            pages.flatMap { it.plays }.groupingBy { it.date(zone).year }.eachCount().filterValues { it >= ENOUGH }.keys.sortedDescending()

        /** The one to offer without being asked for: in December, and in January for the year before. */
        fun offered(today: LocalDate, years: List<Int>): Int? = when (today.monthValue) { 12 -> today.year; 1 -> today.year - 1; else -> null }?.takeIf { it in years }

        fun of(year: Int, pages: List<HistoryPage>, library: LibraryState, zone: ZoneId = ZoneId.systemDefault()): Recap? {
            fun start(y: Int) = LocalDate.of(y, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
            val from = start(year); val until = start(year + 1)
            val plays = pages.flatMap { it.plays }.filter { it.at in from..<until }
            if (plays.size < ENOUGH) return null
            val months = LongArray(12); val hours = LongArray(24); val days = sortedMapOf<LocalDate, Long>()
            plays.forEach { p ->
                val at = p.date(zone); val ms = p.song.durationMs
                months[at.monthValue - 1] += ms; hours[at.hour] += ms; days.merge(at.toLocalDate(), ms, Long::plus)
            }
            var streak = 0; var row = 0; var before: LocalDate? = null
            days.keys.forEach { d -> row = if (before?.plusDays(1) == d) row + 1 else 1; before = d; streak = maxOf(streak, row) }
            val busiest = days.maxBy { it.value }
            return Recap(year, Listening.since(from, pages, library, until), days.firstKey(), days.size, months.toList(), hours.toList(), busiest.key, busiest.value, streak)
        }
    }
}
