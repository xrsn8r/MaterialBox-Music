package app.materialbox.music

import app.materialbox.music.data.Matching
import app.materialbox.music.data.AddonPage
import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.Addons
import app.materialbox.music.data.Album
import app.materialbox.music.data.CoverSearch
import app.materialbox.music.data.Discovery
import app.materialbox.music.data.Owned
import app.materialbox.music.data.Song
import app.materialbox.music.data.merged
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DiscoveryTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val dir = Files.createTempDirectory("discover").toFile()
    @Volatile private var down = false
    private val all = listOf("Night Bus" to "Ivy Lane", "Night Bus (Deluxe Edition)" to "Ivy Lane", "Winter Coat" to "Ivy Lane", "Kites" to "Saltwind", "Lanterns" to "Wren Hollow", "Embers" to "Wren Hollow")
    private fun list(of: List<Pair<String, String>>) = """{"albums":[${of.joinToString(",") { (t, a) -> """{"id":"${t.filter(Char::isLetter)}","title":"$t","artist":"$a"}""" }}],"tracks":[{"id":"1","title":"Harbour","artist":"Ivy Lane"},{"id":"2","title":"New one","artist":"Kestrel"}]}"""
    private val box = FakeTorBox { path, q, _ ->
        when {
            down -> 500 to ""
            path.endsWith("manifest.json") -> 200 to """{"name":"${path[1]}","resources":["search","stream","catalog"]}"""
            path == "/a/catalog" -> 200 to list(listOf("Kites" to "Saltwind", "Night Bus" to "Ivy Lane"))
            path == "/b/catalog" -> 200 to list(listOf("Kites" to "Saltwind", "Sundial" to "Kestrel"))
            // An addon's search is loose: other artists come along too.
            path == "/a/search" -> 200 to list(all.filter { it.second == q["q"] } + ("Sundial" to "Kestrel"))
            path == "/b/search" -> 429 to ""
            path == "/search/artist" -> 200 to """{"data":[{"id":7,"name":"${q["q"]}"}]}"""
            path == "/artist/7/related" -> 200 to """{"data":[{"name":"Wren Hollow"},{"name":"Ivy Lane"}]}"""
            else -> 404 to ""
        }
    }
    @After fun stop() { box.close(); scope.cancel() }

    private fun song(title: String, artist: String) = Song("torrent:1:$title", title, artist, "x", "Night Bus", null, 1, "FLAC", 1)
    private val library = listOf(Album("x", "Night Bus", "Ivy Lane", 2003, listOf("Harbour", "Transfer", "Last Stop", "Window Seat").map { song(it, "Ivy Lane") }))

    @Test fun suggestsAlbumsYouDontHave() = runBlocking {
        var now = 1_000_000L
        val http = OkHttpClient(); val addons = Addons(http, dir, scope); val covers = CoverSearch(http, box.url)
        val file = java.io.File(dir, "discover.json")
        val d = Discovery(file, addons, covers::similar) { now }
        d.refresh(library, listOf("Ivy Lane")); assertTrue("Nothing to ask", d.found.value.isEmpty)
        val a = addons.install("${box.url}/a/manifest.json"); addons.install("${box.url}/b/manifest.json")
        d.refresh(library, listOf("Ivy Lane"))
        assertEquals(mapOf("Discover" to listOf("Kites", "Sundial"), "More from Ivy Lane" to listOf("Winter Coat"), "Because you like Ivy Lane" to listOf("Lanterns", "Embers")), d.found.value.rows.associate { r -> r.title to r.albums.map { it.title } })
        assertEquals(listOf("New one"), d.found.value.songs.map { it.title })
        assertEquals("An addon that's too busy is left alone", 2, box.asked.count { "/b/search" in it })
        // Kept for half a day, also after a restart.
        val asked = box.asked.size; d.refresh(library, listOf("Ivy Lane"))
        val later = Discovery(file, addons, covers::similar) { now }; later.load(); later.refresh(library, emptyList())
        assertEquals(asked, box.asked.size); assertEquals(d.found.value, later.found.value)
        // Off means gone right away, and so is an album that was added since.
        val on = addons.installed.value
        assertTrue(later.found.value.toShow(Owned(library), on.filter { it.key != a.key }).rows.flatMap { it.albums }.none { it.addon == a.key })
        assertEquals(listOf("Sundial"), later.found.value.toShow(Owned(library + Album("y", "Kites", "Saltwind", null, List(4) { song("Kite $it", "Saltwind") })), on).rows.first().albums.map { it.title })
        // Without an answer the old suggestions stay.
        down = true; now += 13 * 60 * 60_000L
        later.refresh(library, listOf("Ivy Lane")); assertEquals(d.found.value, later.found.value)
    }

    @Test fun theFirstAddonsCopyIsUsed() {
        fun song(addon: String, id: String, title: String, ms: Long = 200_000) = Song("addon:$addon:$id", title, "The Drifts", "addon:$addon", "", null, null, "", 0, ms)
        // The second addon finds it at once, the first only further down.
        val pages = listOf(AddonPage(listOf(song("a", "1", "Other"), song("a", "2", "Rain"))), AddonPage(listOf(song("b", "1", "Rain"), song("b", "2", "More"))))
        assertEquals(listOf("addon:a:1", "addon:a:2", "addon:b:2"), pages.merged().songs.map { it.id })
        assertEquals(listOf("addon:b:1", "addon:a:1", "addon:b:2"), pages.reversed().merged().songs.map { it.id })
        // A second more or less is the same take. A longer one isn't, however high the addon is.
        fun pick(vararg s: Song) = Matching.judge("Rain", listOf("The Drifts"), 200_000, s.toList()).sure?.id
        assertEquals("addon:a:1", pick(song("a", "1", "Rain", 201_000), song("b", "1", "Rain")))
        assertEquals("addon:b:1", pick(song("a", "1", "Rain", 203_500), song("b", "1", "Rain")))
        assertEquals("addon:a:2", pick(song("a", "1", "Rain", 201_000), song("a", "2", "Rain"), song("b", "1", "Rain")))
    }

    @Test fun addonsTakeTurnsWithoutRepeating() {
        fun album(addon: String, title: String) = AddonAlbum(addon, "album", title, title, "The Drifts", null, null)
        val page = listOf(AddonPage(albums = listOf(album("a", "One"), album("a", "Two"))), AddonPage(albums = listOf(album("b", "Three"), album("b", "One (Remastered)")))).merged()
        assertEquals(listOf("a One", "b Three", "a Two"), page.albums.map { "${it.addon} ${it.title}" })
    }
}
