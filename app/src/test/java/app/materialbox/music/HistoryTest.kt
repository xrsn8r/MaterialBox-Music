package app.materialbox.music

import app.materialbox.music.data.Album
import app.materialbox.music.data.History
import app.materialbox.music.data.HistoryPage
import app.materialbox.music.data.LibraryState
import app.materialbox.music.data.Listening
import app.materialbox.music.data.Play
import app.materialbox.music.data.Song
import app.materialbox.common.SyncKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryTest {
    private val dir = File(Files.createTempDirectory("history").toFile(), "history")
    private val scope = CoroutineScope(Dispatchers.Default)
    private var on = true; private var time = 1_000L
    private fun history(dir: File = this.dir) = History(dir, scope, { on }) { time++ }
    private fun song(id: String, title: String = id, artist: String? = "Ivy Lane", album: String = "Night Bus") = Song(id, title, artist, "a:$album", album, null, null, "FLAC", 5, 200_000, streamUrl = "https://example.com/secret")
    private fun History.titles() = pages.value.flatMap { it.plays }.sortedBy { it.at }.map { it.song.title }
    private fun until(done: () -> Boolean) { val end = System.currentTimeMillis() + 5_000; while (!done()) { assertTrue("Took too long", System.currentTimeMillis() < end); Thread.sleep(10) } }
    @After fun stop() = scope.cancel()

    @Test fun aSongCountsOnceHalfOfItWasHeard() = runTest {
        val h = history(); val clock = { testScheduler.currentTime }; val player = FakePlayer(clock)
        backgroundScope.launch { h.listen(player.now, { song(it) }, clock) }; runCurrent()
        fun pass(ms: Long) { advanceTimeBy(ms); runCurrent() }
        player.play(listOf("a", "b", "c")); pass(99_000); assertEquals(emptyList<String>(), h.titles())
        // Neither a pause nor going back counts as listening.
        player.toggle(); pass(500_000); player.toggle(); player.seekTo(0); pass(1_100); assertEquals(listOf("a"), h.titles())
        player.next(); pass(40_000); player.next(); pass(150_000); assertEquals("b was skipped", listOf("a", "c"), h.titles())
        pass(140_000); assertEquals(2, h.titles().size); pass(11_000); assertEquals("On repeat, it counts again", listOf("a", "c", "c"), h.titles())
        on = false; player.play(listOf("d")); pass(150_000); assertEquals(3, h.titles().size)
        assertEquals("Four minutes are enough of a long one", 240_000L, History.enough(3_600_000)); assertEquals(240_000L, History.enough(0))
    }

    @Test fun pagesAreKeptAndMixWithOtherDevices() = runBlocking {
        val a = history(); a.load(); repeat(120) { a.played(song("s$it")) }
        assertEquals(listOf(50, 50, 20), a.pages.value.map { it.plays.size })
        assertTrue(a.pages.value.all { p -> p.plays.all { it.song.streamUrl == null } })
        until { dir.listFiles().orEmpty().count { it.extension == "json" } == 3 && history().let { b -> runBlocking { b.load() }; b.titles().size == 120 } }
        val b = history(); b.load(); b.played(song("later")); assertEquals("It goes on with the last page", listOf(21, 50, 50), b.pages.value.map { it.plays.size }.sorted())
        val other = HistoryPage("other", listOf(Play(5, song("x", "From the PC"))))
        b.merge(listOf(other), emptySet()); assertTrue("From the PC" in b.titles())
        val mine = b.pages.value.first { it.plays.size == 21 }
        b.merge(listOf(mine.copy(plays = mine.plays.take(3))), emptySet()); assertEquals("An older one changes nothing", 122, b.titles().size)
        // Cleared elsewhere, or here.
        b.merge(emptyList(), setOf(mine.id)); assertEquals(101, b.titles().size); b.played(song("new")); assertTrue("A cleared page stays gone", b.pages.value.none { it.id == mine.id })
        b.clear(); assertTrue(b.pages.value.isEmpty()); until { dir.listFiles().orEmpty().none { it.extension == "json" } }
        // A damaged page costs only itself.
        b.played(song("kept")); until { dir.listFiles().orEmpty().any { it.extension == "json" } }; Thread.sleep(50); File(dir, "bad.json").writeText("{oops")
        val c = history(); c.load(); assertEquals(listOf("kept"), c.titles()); assertTrue(c.unreadable)
    }

    @Test fun aPageAlwaysFitsTheSyncServer() {
        // Addons can have very long ids and cover addresses.
        val random = Random(1); fun long(n: Int, from: CharRange = 'A'..'z') = String(CharArray(n) { from.random(random) })
        val h = history(); repeat(120) { h.played(song("addon:" + long(900), long(80, '\u4e00'..'\u9fff')).copy(coverUrl = "https://example.com/" + long(700))) }
        assertEquals(120, h.titles().size)
        val key = SyncKey.new()
        h.pages.value.forEach { p -> val sealed = key.seal(Json.encodeToString(HistoryPage.serializer(), p), "plays"); assertTrue("${p.plays.size} plays take ${sealed.length}", sealed.length < 60_000) }
    }

    @Test fun whatWasPlayedMost() {
        fun play(at: Long, s: Song) = Play(at, s)
        val here = song("torrent:9:1", "Harbour"); val album = Album("a:Night Bus", "Night Bus", "Ivy Lane", 2003, listOf(here))
        val library = LibraryState(listOf(album), loaded = true)
        val old = song("torrent:1:1", "Harbour"); val addon = song("addon:k:1", "Harbour"); val rain = song("addon:k:2", "Rain", "Saltwind feat. Moss", "Glass Hours")
        val l = Listening.since(10, listOf(HistoryPage("1", listOf(play(5, rain), play(6, rain), play(20, old), play(21, rain))), HistoryPage("2", listOf(play(30, addon), play(31, here)))), library)
        assertEquals(4, l.plays); assertEquals(800_000L, l.ms)
        assertEquals("The same song from three places", listOf("Harbour" to 3, "Rain" to 1), l.songs.map { it.what.title to it.plays }); assertEquals("As it's in the library now", here, l.songs[0].what)
        assertEquals(listOf("Ivy Lane" to 3, "Saltwind" to 1), l.artists.map { it.what to it.plays }); assertEquals(listOf(album.id to 3, "a:Glass Hours" to 1), l.albums.map { it.what.id to it.plays })
        assertEquals(listOf(31L, 30L, 21L, 20L), l.latest.map { it.at }); assertEquals(6, Listening.since(0, listOf(HistoryPage("1", List(6) { play(it.toLong(), rain) })), library).plays)
    }

    @Test fun tellsOtherAppsOnlyWhoIsPlayed() {
        val day = 86_400_000L; val now = 1000 * day
        val plays = listOf(Play(now - day, song("a")), Play(now - 2 * day, song("b")), Play(now - 3 * day, song("c", artist = "Saltwind")), Play(now - 300 * day, song("d", artist = "Long Ago")))
        assertEquals(listOf("Listens to: Ivy Lane", "Listens to: Saltwind"), Listening.taste(listOf(HistoryPage("p", plays)), LibraryState(), now))
    }
}
