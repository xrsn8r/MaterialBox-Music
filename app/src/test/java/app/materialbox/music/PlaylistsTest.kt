package app.materialbox.music

import app.materialbox.music.data.Matching
import app.materialbox.music.data.Playlists
import app.materialbox.music.data.Song
import app.materialbox.music.data.Spotify
import app.materialbox.music.data.SpotifyException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class PlaylistsTest {
    private val id = "1234567890123456789012"; private val other = "abcdefghijabcdefghij12"
    private val file = File(Files.createTempDirectory("lists").toFile(), "playlists.json")
    private val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1))
    @Volatile private var tracks = listOf(Triple("Harbour", "Ivy Lane", 200_000), Triple("Rain - 2011 Remaster", "Saltwind,\u00a0Moss", 180_000), Triple("Kites", "Kestrel", 150_000))
    private val box = FakeTorBox { path, _, _ -> when (path) {
        "/embed/playlist/$id" -> 200 to page(tracks)
        "/embed/playlist/$other" -> 200 to page(List(100) { Triple("Song $it", "Moss", 1000) })
        "/playlist/$other" -> 200 to """<meta name="music:song_count" content="240"/>"""
        else -> 200 to """<script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"status":404}}}</script>"""
    } }
    private fun page(t: List<Triple<String, String, Int>>) = """<html><script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"state":{"data":{"entity":{"type":"playlist","name":"Road trip","coverArt":{"sources":[{"url":"https://img.example/a.jpg"}]},"trackList":[${
        t.joinToString(",") { (n, a, d) -> """{"uri":"spotify:track:$n","title":"$n","subtitle":"$a","duration":$d,"entityType":"track"}""" }}]}}}}}}</script></html>"""
    @After fun stop() { box.close(); scope.cancel() }

    private fun song(title: String, artist: String, seconds: Int = 0, id: String = "torrent:1:$title", album: String = "Night Bus") = Song(id, title, artist, "x", album, null, null, "", 0, seconds * 1000L)
    private fun addon(title: String, artist: String, seconds: Int = 0, album: String = "Night Bus") = song(title, artist, seconds, "addon:k:$title$artist$seconds$album", album)
    private fun sure(title: String, artists: List<String>, seconds: Int, vararg found: Song) = Matching.judge(title, artists, seconds * 1000L, found.toList()).sure

    @Test fun theSameSongIsFoundUnderAnotherSpelling() {
        val by = listOf("Ivy Lane")
        assertEquals("Harbour", sure("Harbour", by, 200, addon("Harbour", "Ivy Lane", 201))?.title)
        assertTrue(sure("Harbour - 2011 Remaster", by, 200, addon("Harbour (Remastered)", "Ivy Lane", 199)) != null)
        assertTrue(sure("Harbour - 2015 - Remaster", by, 200, addon("Harbour", "Ivy Lane", 199)) != null)
        assertTrue(sure("Harbour (feat. Moss)", listOf("Ivy Lane", "Moss"), 200, addon("Harbour", "Ivy Lane, Moss", 200)) != null)
        assertTrue(sure("Harbour (with Moss)", listOf("Ivy Lane", "Moss"), 200, addon("Harbour", "Ivy Lane feat. Moss", 200)) != null)
        assertTrue(sure("Harbour - From \"The Depot\"", by, 200, addon("Harbour", "The Ivy Lane", 200)) != null)
        assertTrue(sure("Harbour, Pt. II", by, 200, addon("Harbour, Part II", "Ivy Lane", 200)) != null)
        assertTrue(sure("Harbour (Live)", by, 200, addon("Harbour - Live", "Ivy Lane", 200)) != null)
        assertTrue(sure("Crème", listOf("Lane, The Creator"), 200, addon("Creme", "Lane, The Creator", 200)) != null)
        assertTrue(sure("Crème", listOf("Lane, The Creator", "Moss"), 200, addon("Creme", "Lane, The Creator feat. Moss", 200)) != null)
    }

    @Test fun anythingElseIsAsked() {
        val by = listOf("Ivy Lane")
        fun no(why: String, title: String, vararg found: Song) = assertNull(why, sure(title, by, 200, *found))
        no("Another length", "Harbour", addon("Harbour", "Ivy Lane", 230))
        no("Live", "Harbour", addon("Harbour (Live at the Depot)", "Ivy Lane", 200))
        no("A live album", "Harbour", song("Harbour", "Ivy Lane", album = "Live at the Depot"))
        no("A remix", "Harbour", addon("Harbour (Moss Remix)", "Ivy Lane", 200))
        no("The plain one instead of the remix", "Harbour - Moss Remix", addon("Harbour", "Ivy Lane", 200))
        no("Sped up", "Harbour", addon("Harbour (Sped Up)", "Ivy Lane", 200))
        no("Karaoke", "Harbour", addon("Harbour (Karaoke Version)", "Ivy Lane", 200))
        no("Somebody else", "Harbour", addon("Harbour", "Saltwind", 200))
        no("A tribute", "Harbour", addon("Harbour", "Ivy Lane Tribute Band", 200))
        no("Another title", "Harbour", addon("Harbour Lights", "Ivy Lane", 200))
        no("Two, and no lengths", "Harbour", addon("Harbour", "Ivy Lane"), addon("Harbour", "Ivy Lane", album = "Best of"))
        val v = Matching.judge("Harbour", by, 200_000, listOf(addon("Window", "Saltwind", 90), addon("Harbour", "Saltwind", 200), addon("Harbour (Live)", "Ivy Lane", 260)))
        assertEquals("The closest first, and nothing unrelated", listOf("Harbour", "Harbour (Live)").toSet(), v.maybe.map { it.title }.toSet())
    }

    @Test fun yourOwnSongsComeFirst() {
        val mine = song("Harbour", "Ivy Lane"); val theirs = addon("Harbour", "Ivy Lane", 200)
        assertEquals(mine, sure("Harbour", listOf("Ivy Lane"), 200, theirs, mine))
        assertEquals("Without a rival, a missing length is fine", 0L, sure("Harbour", listOf("Ivy Lane"), 200, addon("Harbour", "Ivy Lane"))?.durationMs)
    }

    @Test fun knowsSpotifyLinks() {
        listOf("https://open.spotify.com/playlist/$id?si=x", "Look: https://open.spotify.com/intl-de/playlist/$id", "spotify:playlist:$id", "https://spotify.link/abc").forEach { assertTrue(it, Spotify.isLink(it)) }
        listOf("https://example.com/playlist/$id", "magnet:?xt=urn:btih:abc", "").forEach { assertFalse(it, Spotify.isLink(it)) }
    }

    @Test fun saysWhyAPlaylistCantBeRead() = runBlocking {
        val s = Spotify(OkHttpClient(), box.url)
        fun why(link: String) = runBlocking { runCatching { s.read(link) }.exceptionOrNull() as SpotifyException }.message!!
        assertTrue(why("https://open.spotify.com/playlist/${id.reversed()}").contains("make it public")); assertTrue(why("https://open.spotify.com/album/$id").contains("an album")); assertTrue(why("https://example.com").contains("isn't a link"))
        val long = s.read("https://open.spotify.com/playlist/$other"); assertEquals(100, long.songs.size); assertEquals(240, long.total)
        assertEquals(listOf("Saltwind", "Moss"), s.read("spotify:playlist:$id").songs[1].artists)
    }

    @Test fun importsFindsAndKeepsWhatWasChosen() = runBlocking {
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        fun lists() = Playlists(file, scope, Spotify(OkHttpClient(), box.url), { mapOf("a" to song("Harbour", "Ivy Lane")) }, 1) { q ->
            asked += q; listOf(Result.success(if ("Rain" in q) listOf(addon("Rain", "Saltwind", 181)) else listOf(addon("Kites", "Kestrel", 400))))
        }
        val a = lists(); a.load(); val key = a.import("https://open.spotify.com/playlist/$id")
        withTimeout(5_000) { a.all.first { it.single().looking == 0 } }
        val p = a.all.value.single(); assertEquals("Road trip", p.name)
        assertEquals(listOf("torrent:1:Harbour", "Rain", null), p.entries.mapIndexed { i, e -> if (i == 0) e.song?.id else e.song?.title })
        assertEquals("Your own songs need no search", listOf("Saltwind Rain", "Kestrel Kites"), asked.toList())
        assertEquals(listOf("Kites"), p.unsure.map { it.title }); assertEquals(400_000L, p.unsure[0].maybe.single().durationMs)
        a.choose(key, "track:Kites", p.unsure[0].maybe[0]); a.remove(key, "track:Harbour")
        until { file.readText().let { "\"song\"" in it && "track:Harbour" !in it } }
        val b = lists(); b.load(); assertEquals(listOf(true, true), b.all.value.single().entries.map { it.song != null })
        // The playlist changed on Spotify. Your choice stays, and only the new song is looked for.
        tracks = listOf(Triple("Kites", "Kestrel", 150_000), Triple("Transfer", "Moss", 90_000)); asked.clear()
        assertEquals(key, b.import("spotify:playlist:$id")); withTimeout(5_000) { b.all.first { it.single().looking == 0 } }
        assertEquals(listOf("Moss Transfer"), asked.toList()); assertEquals(400_000L, b.all.value.single().entries[0].song?.durationMs); assertEquals(2, b.all.value.single().entries.size)
        b.import("spotify:playlist:$other", key); val both = b.all.value.single()
        assertEquals(102, both.entries.size); assertEquals(140, both.hidden); assertEquals("Road trip", both.name)
        b.delete(key); assertTrue(b.all.value.isEmpty())
    }

    @Test fun yourOwnPlaylists() = runBlocking {
        fun lists() = Playlists(file, scope, Spotify(OkHttpClient(), box.url), { emptyMap() }, 1) { error("Nothing to look for") }
        val a = lists(); a.load(); fun titles() = a.all.value.single().entries.map { it.title }
        val key = a.make(" Late trains ", listOf(song("Harbour", "Ivy Lane"), song("Rain", "Saltwind")))
        a.all.value.single().let { assertEquals("Late trains", it.name); assertEquals(true, it.pinned); assertEquals(0, it.looking) }
        val new = listOf(song("Harbour", "Ivy Lane"), song("Kites", "Kestrel"), song("Kites", "Kestrel"))
        assertEquals("Only what isn't in it yet", listOf("Kites"), a.all.value.single().without(new).map { it.title })
        a.add(key, new); a.add(key, new); assertEquals(listOf("Harbour", "Rain", "Kites"), titles())
        a.move(key, a.all.value.single().entries[2].track, 0); assertEquals(listOf("Kites", "Harbour", "Rain"), titles())
        a.move(key, a.all.value.single().entries[0].track, 99); a.rename(key, "Night trains"); a.remove(key, a.all.value.single().entries[0].track); assertEquals(listOf("Rain", "Kites"), titles())
        until { file.readText().let { "Night trains" in it && "Harbour" !in it } }
        val b = lists(); b.load(); assertEquals(a.all.value, b.all.value)
    }

    @Test fun anUpdateFromSpotifyKeepsWhatYouChanged() = runBlocking {
        val a = Playlists(file, scope, Spotify(OkHttpClient(), box.url), { emptyMap() }, 1) { q -> listOf(Result.success(listOf(addon("Harbour", "Ivy Lane", 200), addon("Rain", "Saltwind", 180), addon("Kites", "Kestrel", 150)).filter { it.title in q })) }
        a.load(); val key = a.import("spotify:playlist:$id"); suspend fun found() = withTimeout(5_000) { a.all.first { it.single().looking == 0 } }.single().entries.map { it.song?.title }
        found(); a.add(key, listOf(song("Lanterns", "Moss"))); a.rename(key, "Mine")
        tracks = tracks + Triple("Transfer", "Moss", 90_000); a.import("spotify:playlist:$id")
        assertEquals(listOf("Harbour", "Rain", "Kites", null, "Lanterns"), found()); assertEquals("Mine", a.all.value.single().name)
        // In your own order, new songs go after the one they follow there.
        a.move(key, "track:Kites", 0); a.move(key, a.all.value.single().entries.last().track, 1); assertEquals(listOf("Kites", "Lanterns", "Harbour", "Rain", null), found())
        tracks = listOf(Triple("Yellow Coat", "Moss", 1), Triple("Harbour", "Ivy Lane", 200_000), Triple("Window", "Moss", 1), Triple("Kites", "Kestrel", 150_000)); a.import("spotify:playlist:$id")
        found(); assertEquals(listOf("Yellow Coat", "Kites", "Lanterns", "Harbour", "Window"), a.all.value.single().entries.map { it.title })
    }

    @Test fun fourCanBePinned() = runBlocking {
        file.parentFile.mkdirs(); file.writeText((1..6).joinToString(",", "[", "]") { """{"id":"$it","name":"List $it"}""" })
        fun lists() = Playlists(file, scope, Spotify(OkHttpClient(), box.url), { emptyMap() }, 1) { listOf(Result.success(emptyList())) }
        fun Playlists.pinned() = all.value.filter { it.pinned == true }.map { it.name }
        val a = lists(); a.load(); assertEquals("Older playlists fill the places", listOf("List 1", "List 2", "List 3", "List 4"), a.pinned())
        a.pin("5", true); assertEquals("There's no room", 4, a.pinned().size)
        a.pin("2", false); a.pin("5", true); assertEquals(listOf("List 1", "List 3", "List 4", "List 5"), a.pinned())
        a.import("spotify:playlist:$id"); assertEquals("A new one waits until there's room", 4, a.pinned().size)
        a.pin("5", false); val key = a.all.value.first().id; a.pin(key, true); a.import("spotify:playlist:$id"); assertTrue("An update keeps it", "Road trip" in a.pinned())
        until { "Road trip" in file.readText() && file.readText().split("\"pinned\":true").size == 5 }
        val b = lists(); b.load(); assertEquals(a.pinned(), b.pinned())
    }

    @Test fun waitsWhenAnAddonDoesntAnswer() = runBlocking {
        var down = true
        val a = Playlists(file, scope, Spotify(OkHttpClient(), box.url), { emptyMap() }, 1) { q -> listOf(if (down) Result.failure(IOException("Too busy")) else Result.success(listOf(addon("Kites", "Kestrel", 150)))) }
        a.load(); a.import("spotify:playlist:$id"); withTimeout(5_000) { a.problem.first { it != null } }
        assertEquals("Too busy", a.problem.value); assertEquals("Not given up on", 3, a.all.value.single().looking)
        down = false; a.look(); withTimeout(5_000) { a.all.first { it.single().looking == 0 } }
        assertNull(a.problem.value); assertEquals(2, a.all.value.single().unsure.size)
        a.lookAgain(a.all.value.single().id); withTimeout(5_000) { a.all.first { it.single().looking == 0 } }
        scope.cancel()
    }

    private fun until(done: () -> Boolean) { val end = System.currentTimeMillis() + 5_000; while (!runCatching(done).getOrDefault(false)) { assertTrue("Took too long", System.currentTimeMillis() < end); Thread.sleep(10) } }
}
