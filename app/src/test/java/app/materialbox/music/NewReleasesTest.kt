package app.materialbox.music

import app.materialbox.music.data.Album
import app.materialbox.music.data.Artists
import app.materialbox.music.data.CoverSearch
import app.materialbox.music.data.Followed
import app.materialbox.music.data.NewReleases
import app.materialbox.music.data.Owned
import app.materialbox.music.data.Release
import app.materialbox.music.data.Song
import app.materialbox.music.ui.day
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewReleasesTest {
    private var now = 1_800_000_000_000L; private var today = LocalDate.of(2027, 1, 15); private var down = false
    private fun album(title: String, date: String, type: String = "album", cover: String = title) = """{"title":"$title","release_date":"$date","record_type":"$type","md5_image":"a","cover_big":"http://c/$cover"}"""
    private val box: FakeTorBox = FakeTorBox { path, q, _ ->
        when {
            down -> 500 to "{}"
            path == "/search/artist" -> 200 to when (q["q"]) { "Ivy Lane" -> """{"data":[{"id":1,"name":"Ivy Lane","nb_fan":9},{"id":2,"name":"Ivy Lane","nb_fan":5}]}"""; "Saltwind" -> """{"data":[{"id":3,"name":"Saltwind"}]}"""; else -> """{"data":[]}""" }
            path == "/artist/1/albums" -> 200 to """{"data":[${album("Someone else's", "2027-01-10")}]}"""
            path == "/artist/2/albums" -> 200 to """{"data":[${listOf(
                album("Night Bus", "2019-05-01"), album("Together", "2027-01-05", "single"), album("Low Tide", "2027-01-12"),
                // An old album in a new edition isn't new.
                album("Night Bus (Deluxe Edition)", "2027-01-08"), album("Soon", "2027-01-20"), album("Autumn", "2026-09-01"), album("Undated", "0000-00-00"),
            ).joinToString(",")}]}"""
            path == "/artist/3/albums" -> 200 to """{"data":[${album("Together", "2027-01-05", "single")},${album("Harbour", "2026-12-01", "ep")}]}"""
            else -> 404 to "{}"
        }
    }
    @After fun stop() = box.close()
    private val file = File(Files.createTempDirectory("new").toFile(), "releases.json")
    private fun releases() = NewReleases(file, Artists(file.resolveSibling("artists"), CoverSearch(OkHttpClient(), box.url), OkHttpClient(), box.url), { now }, { today }, pauseMs = 0)
    private val who = listOf(Followed("Ivy Lane", listOf("Night Bus")), Followed("Saltwind"), Followed("Nobody Known"))
    private fun NewReleases.titles() = found.value.map { it.title }

    @Test fun findsWhatIsNew() = runBlocking {
        val r = releases(); r.refresh(who)
        assertEquals("The newest first, by the right one of two namesakes, and once for both", listOf("Low Tide", "Together", "Harbour"), r.titles())
        assertEquals(LocalDate.of(2027, 1, 12), r.found.value[0].day); assertEquals(listOf(true, false, false), r.found.value.map { it.full }); assertFalse(r.busy.value)
        val asked = box.asked.size; r.refresh(who); assertEquals("Once a day is enough", asked, box.asked.size)
        today = today.plusDays(5); r.refresh(who); assertEquals("Also when the app stays open", listOf("Soon", "Low Tide"), r.titles().take(2)); assertEquals(asked, box.asked.size)
        // It's announced already, so it's there on its day even without asking.
        today = LocalDate.of(2027, 1, 20); val later = releases(); later.load(); assertEquals("Soon", later.titles().first())
        now += 86_400_000; box.asked.clear(); later.refresh(who); assertTrue("Who's who is known by now: ${box.asked}", box.asked.none { "Ivy" in it || "Saltwind" in it })
        today = LocalDate.of(2027, 6, 1); val old = releases(); old.load(); assertEquals(emptyList<String>(), old.titles())
    }

    @Test fun aBadConnectionLosesNothing() = runBlocking {
        val r = releases(); r.refresh(who); val before = r.titles()
        down = true; now += 86_400_000; r.refresh(who); assertEquals(before, r.titles()); box.asked.clear()
        r.refresh((1..20).map { Followed("Artist $it") }); assertTrue("It gives up soon: ${box.asked.size}", box.asked.size <= 3)
        down = false; r.refresh(who); assertEquals(before, r.titles())
        r.refresh(listOf(Followed("Saltwind"))); assertEquals("Those you no longer play are forgotten", listOf("Together", "Harbour"), r.titles())
    }

    @Test fun whatYouHave() {
        fun song(n: Int) = Song("torrent:1:$n", "Song $n", "Ivy Lane", "a", "Low Tide", n, null, "", 0)
        val owned = Owned(listOf(Album("a", "Low Tide", "Ivy Lane", 2027, (1..8).map(::song))))
        fun r(title: String, full: Boolean) = Release(title, "Ivy Lane", full, 2027, null)
        assertTrue(r("Low Tide", true) in owned); assertTrue("A single that's on it", r("Song 3", false) in owned); assertFalse("An album named after a song isn't that song", r("Song 3", true) in owned)
        assertEquals(listOf("Today", "Yesterday"), listOf(0L, 1L).map { day(today.minusDays(it), today) })
    }
}
