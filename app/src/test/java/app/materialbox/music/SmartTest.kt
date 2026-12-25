package app.materialbox.music

import app.materialbox.music.data.Album
import app.materialbox.music.data.HistoryPage
import app.materialbox.music.data.LibraryState
import app.materialbox.music.data.PartOfDay
import app.materialbox.music.data.Play
import app.materialbox.music.data.Recap
import app.materialbox.music.data.Smart
import app.materialbox.music.data.SmartPlaylists
import app.materialbox.music.data.Song
import app.materialbox.music.ui.Pixels
import app.materialbox.music.ui.SoftArt
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Playlists that fill themselves, and the look back on a year. */
class SmartTest {
    private val day = 24 * 60 * 60_000L
    private val now = 1_000 * day
    private fun song(id: String, title: String, artist: String = "Ivy Lane", album: String = "Night Bus") = Song(id, title, artist, "a:$album", album, null, null, "FLAC", 1, 200_000)
    private fun album(name: String, songs: List<Song>) = Album("a:$name", name, "Ivy Lane", 2003, songs)
    private val songs = List(12) { song("t:$it", "Song $it") }
    private val library = LibraryState(listOf(album("Night Bus", songs)), loaded = true)
    private fun plays(vararg of: Triple<Song, Int, Long>) = listOf(HistoryPage("1", of.flatMap { (s, times, ago) -> List(times) { Play(now - ago * day - it, s) } }))
    private fun fill(pages: List<HistoryPage>, library: LibraryState = this.library, at: Long = now, there: (Song) -> Boolean = { true }) = SmartPlaylists.fill(pages, library, { it to there(it) }, at)
    private fun List<app.materialbox.music.data.SmartSong>.titles() = map { it.song.title.removePrefix("Song ") }

    @Test fun whatGoesWhere() {
        val pages = plays(
            // Lately, and more often than anything before.
            *(0..4).map { Triple(songs[it], 6 - it, 3L) }.toTypedArray(),
            // Only long ago.
            *(5..9).map { Triple(songs[it], it, 80L) }.toTypedArray(),
            Triple(songs[10], 1, 1L),
        )
        val made = fill(pages)
        assertEquals(listOf("0", "1", "2", "3", "4"), made.getValue(Smart.REPEAT).titles()); assertEquals(6, made.getValue(Smart.REPEAT)[0].plays)
        assertEquals("Lately goes first when it's as many", listOf("9", "8", "7", "0", "6", "1", "5", "2", "3", "4"), made.getValue(Smart.MOST).titles())
        assertEquals("Not what was heard this month", listOf("9", "8", "7", "6", "5"), made.getValue(Smart.FORGOTTEN).titles())
        assertEquals(songs, made.getValue(Smart.NEW).map { it.song })
        assertEquals("One song isn't a playlist", emptyList<Any>(), made.getValue(Smart.UNPLAYED))
    }

    @Test fun onlyWhatCanBePlayed() {
        // From an addon, then gone from TorBox and added again under a new id.
        val before = songs.take(6).map { it.copy(id = "old:${it.id}") } + List(6) { song("addon:k:$it", "Addon $it") }
        val made = fill(plays(*before.map { Triple(it, 3, 2L) }.toTypedArray()), there = { !it.fromAddon })
        assertEquals("As they're known now", songs.take(6).map { it.id }.toSet(), made.getValue(Smart.REPEAT).map { it.song.id }.toSet())
        assertEquals(6, fill(plays(*before.map { Triple(it, 3, 2L) }.toTypedArray())).getValue(Smart.MOST).count { it.song.fromAddon })
    }

    @Test fun aNewOrderEveryDay() {
        val many = LibraryState(listOf(album("Night Bus", List(200) { song("t:$it", "Song $it") })), loaded = true)
        fun unplayed(played: Int, at: Long = now) = fill(plays(*many.albums[0].songs.take(played).map { Triple(it, 1, 1L) }.toTypedArray()), many, at).getValue(Smart.UNPLAYED).titles()
        assertEquals("Nothing's known before the first song", emptyList<String>(), fill(emptyList(), many).getValue(Smart.UNPLAYED).titles())
        val today = unplayed(1); assertEquals(50, today.size); assertNotEquals(today.sortedBy { it.toInt() }, today)
        val later = unplayed(9, now + 1_000)
        assertEquals("The rest stays where it is", today.filter { it.toInt() !in 0..8 }, later.take(today.count { it.toInt() !in 0..8 }))
        assertNotEquals(today, unplayed(1, now + day))
    }

    private val zone = ZoneId.of("Europe/Berlin")
    private fun at(month: Int, day: Int, hour: Int, year: Int = 2026) = ZonedDateTime.of(year, month, day, hour, 5, 0, 0, zone).toInstant().toEpochMilli()

    @Test fun aYear() {
        val pages = listOf(HistoryPage("1", List(9) { Play(at(3, 10 + it / 3, 23) + it, songs[0]) } + List(12) { Play(at(7, 1, 2) + it, songs[1 + it % 3]) } + Play(at(12, 31, 23), songs[5]) + Play(at(1, 1, 0, 2027), songs[6]) + Play(at(12, 31, 23, 2025), songs[6])))
        val r = Recap.of(2026, pages, library, zone)!!
        assertEquals(22, r.listening.plays); assertEquals(5, r.listening.songCount); assertEquals(1, r.listening.artistCount); assertEquals("Song 0", r.listening.songs[0].what.title)
        assertEquals(LocalDate.of(2026, 3, 10), r.first); assertEquals(5, r.days); assertEquals(3, r.streak)
        assertEquals(LocalDate.of(2026, 7, 1), r.busiest); assertEquals(12 * 200_000L, r.busiestMs)
        assertEquals(6, r.bestMonth); assertEquals(9 * 200_000L, r.months[2]); assertEquals(200_000L, r.months[11])
        assertEquals("After midnight is still night", PartOfDay.NIGHT, r.part)
        assertNull("Too little to tell", Recap.of(2027, pages, library, zone)); assertEquals(listOf(2026), Recap.years(pages, zone))
        assertEquals(24, (0..23).map(PartOfDay::of).size)
    }

    @Test fun whenAYearIsOffered() {
        assertEquals(2026, Recap.offered(LocalDate.of(2026, 12, 1), listOf(2026))); assertEquals(2026, Recap.offered(LocalDate.of(2027, 1, 31), listOf(2027, 2026)))
        assertNull(Recap.offered(LocalDate.of(2027, 2, 1), listOf(2027, 2026))); assertNull("Not enough played", Recap.offered(LocalDate.of(2026, 12, 24), emptyList()))
    }

    @Test fun coversRunIntoEachOther() {
        fun flat(color: Int) = Pixels(IntArray(16) { color }, 4, 4)
        val red = 0xFFFF0000.toInt(); val blue = 0xFF0000FF.toInt()
        val mix = SoftArt.mix(listOf(flat(red), flat(blue)), 2, 3); assertEquals(48, mix.width); assertEquals(72, mix.height)
        fun at(x: Int, y: Int) = mix.argb[y * mix.width + x].let { (it shr 16 and 0xFF) - (it and 0xFF) }
        assertTrue("Red, then blue", at(0, 0) > 150 && at(47, 0) < -150); assertTrue("And the other way round below", at(0, 36) < 0 && at(47, 36) > 0); assertTrue("Soft in between", at(23, 0) in -60..60)
        val apart = SoftArt.mix(listOf(flat(red), flat(blue)), 2, 3, gap = 0xFF000000.toInt()); fun lit(x: Int, y: Int) = apart.argb[y * apart.width + x].let { Triple(it shr 16 and 0xFF, it shr 8 and 0xFF, it and 0xFF) }
        assertTrue("Red at the top right", lit(47, 0).first > 150); assertTrue("Dark next to it", lit(0, 0).toList().all { it < 60 }); assertTrue("Then blue on the left", lit(0, 36).third > 100 && lit(47, 36).toList().all { it < 90 })
    }
}
