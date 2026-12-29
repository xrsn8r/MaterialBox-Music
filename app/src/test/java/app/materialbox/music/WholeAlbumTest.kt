package app.materialbox.music

import app.materialbox.music.data.Fixes
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.launch
import kotlinx.coroutines.CompletableDeferred
import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.Addons
import app.materialbox.music.data.Album
import app.materialbox.music.data.CoverSearch
import app.materialbox.music.data.MusicLibrary
import app.materialbox.music.data.ReadTags
import app.materialbox.music.data.Tags
import app.materialbox.music.data.TorBox
import app.materialbox.music.data.turnedAround
import app.materialbox.music.data.Owned
import app.materialbox.music.data.Song
import app.materialbox.music.data.filledFrom
import app.materialbox.music.data.joined
import app.materialbox.music.data.looksPartial
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class WholeAlbumTest {
    private fun album(id: String, title: String, vararg songs: String, numbered: Boolean = false, artist: String = "Ivy Lane", added: String = id) =
        Album(id, title, artist, null, songs.mapIndexed { i, s -> Song("torrent:$id:$i", s, artist, id, title, null, if (numbered) i + 1 else null, "M4A", 1) }, addedAt = added)
    private val ten = Array(10) { "Song number ${'a' + it}" }

    @Test fun songsAddedOneByOneBecomeOneAlbum() {
        val all = listOf(album("3", "Night Bus", "Transfer"), album("2", "Kites", *ten, artist = "Saltwind"), album("1", "NIGHT BUS", "Harbour (feat. Moss)")).joined()
        assertEquals(listOf("1", "2"), all.map { it.id }); assertEquals(listOf("Harbour (feat. Moss)", "Transfer"), all[0].songs.map { it.title })
        assertTrue(all[0].songs.all { it.albumId == "1" })
        // Two copies of an album, or two whole ones that share a name, stay apart.
        assertEquals(2, listOf(album("1", "Night Bus", *ten), album("2", "Night Bus", ten[0], ten[1])).joined().size)
        assertEquals("The same song twice", listOf("1"), listOf(album("1", "Night Bus", "Harbour"), album("2", "Night Bus", "Harbour")).joined().map { it.id })
        assertEquals(2, listOf(album("1", "Hits", *ten), album("2", "Hits", *Array(10) { "Other ${'a' + it}" })).joined().size)
    }

    @Test fun guestsDontMakeAnotherAlbum() {
        val all = listOf(album("1", "Night Bus", "Harbour", artist = "Ivy Lane, Moss"), album("2", "Night Bus", "Transfer"), album("3", "Night Bus", "Rain", artist = "Ivy Lane feat. Saltwind"), album("4", "Night Bus", "Kites", artist = "Saltwind")).joined()
        assertEquals(listOf("Saltwind" to 1, "Ivy Lane" to 3), all.map { it.artist to it.songs.size })
        assertEquals("Ivy Lane, Moss", all[1].songs.first { it.title == "Harbour" }.artist)
    }

    @Test fun titleAndArtistAreTurnedAround() {
        val known = album("1", "Night Bus", *ten); val swapped = album("2", "Ivy Lane", "Ivy Lane", artist = "Harbour")
        val a = listOf(known, swapped).turnedAround(emptySet())[1]
        assertEquals(listOf("Harbour", "Ivy Lane", "Harbour", "Ivy Lane"), listOf(a.title, a.artist, a.songs[0].title, a.songs[0].artist))
        assertEquals("Its tags know better", swapped, listOf(known, swapped).turnedAround(setOf(swapped.songs[0].id))[1])
    }

    /** Each song arrives as "Title - Artist/Title - Artist.m4a" with a cover beside it, the way it went wrong. */
    @Test fun loneSongsFindTheirAlbumByTheirTags() = runBlocking {
        val songs = listOf("Harbour" to "Ivy Lane", "Transfer" to "Ivy Lane, Moss", "Rain" to "Ivy Lane")
        val box = FakeTorBox { path, _, _ -> if (path.endsWith("/mylist") && !path.contains("web") && !path.contains("usenet")) ok(songs.withIndex().joinToString(",", "[", "]") { (i, s) ->
            val n = "${s.first} - ${s.second}"; """{"id":${i + 1},"name":"$n","download_type":"torrent","created_at":"2026-01-0${i + 1}","cached":true,"files":[{"id":0,"name":"$n/$n.m4a","size":9},{"id":1,"name":"$n/cover.jpg","size":9}]}""" }) else ok("[]") }
        val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1))
        val library = MusicLibrary(Files.createTempDirectory("lone").toFile(), TorBox(OkHttpClient(), box.url) { "t" }, scope,
            { s -> val (title, artist) = songs[s.id.split(':')[1].toInt() - 1]; ReadTags(Tags(title, artist, "Night Bus", null, 2003), null) }, { ByteArray(1) }, { it })
        library.refresh()
        withTimeout(10_000) { library.state.first { it.albums.singleOrNull()?.songs?.size == 3 } }
        val album = library.state.value.albums.single()
        assertEquals("Night Bus", album.title); assertEquals("Ivy Lane", album.artist); assertEquals(listOf("Harbour", "Rain", "Transfer"), album.songs.map { it.title })
        scope.cancel(); box.close()
    }

    @Test fun songsWithoutAnyNamesAreLookedUp() = runBlocking {
        val songs = listOf("Harbour - Ivy Lane", "Transfer - Ivy Lane", "Rain - Ivy Lane", "Unheard - Nobody")
        var looked = 0
        val box = FakeTorBox { path, q, _ -> when {
            path == "/search" -> { looked++; 200 to if ("artist:\"Ivy Lane\"" in q["q"]!!) {
                val t = q["q"]!!.substringAfter("track:\"").dropLast(1)
                """{"data":[{"title":"$t","artist":{"name":"Ivy Lane"},"album":{"title":"$t, the single"}},{"title":"$t","artist":{"name":"Ivy Lane"},"album":{"title":"Night Bus"}}]}""" } else """{"data":[]}""" }
            path.endsWith("/mylist") -> ok(songs.withIndex().joinToString(",", "[", "]") { (i, n) -> """{"id":${i + 1},"name":"$n","download_type":"torrent","created_at":"2026-01-0${i + 1}","cached":true,"files":[{"id":0,"name":"$n/$n.m4a","size":9}]}""" })
            else -> ok("[]") } }
        val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1)); val dir = Files.createTempDirectory("nameless").toFile()
        val blank = { s: Song -> ReadTags(Tags(durationMs = 5), null) }
        fun library() = MusicLibrary(dir, TorBox(OkHttpClient(), box.url) { "t" }, scope, { blank(it) }, { ByteArray(1) }, { it }, identify = CoverSearch(OkHttpClient(), box.url)::albumsOf)
        val library = library(); library.refresh()
        withTimeout(10_000) { library.state.first { s -> s.albums.any { it.songs.size == 3 } } }
        val album = library.state.value.albums.first { it.songs.size == 3 }
        assertEquals("Night Bus", album.title); assertEquals("Ivy Lane", album.artist); assertEquals(setOf("Harbour", "Transfer", "Rain"), album.songs.map { it.title }.toSet())
        assertTrue("Put together, so there may be more", album.looksPartial)
        library.learn("torrent:2:0", ReadTags(Tags(durationMs = 9), null))
        assertEquals("Playing it doesn't undo that", 3, library.state.value.album(album.id)!!.songs.size); assertEquals(9L, library.state.value.songs["torrent:2:0"]!!.durationMs)
        scope.cancel(); box.close()
    }

    /** There's no album called "Harbour": it's a song on "Night Bus". */
    /** Leaving the page just as an album's real name was read: the name still arrives. */
    @Test fun aNameIsShownEvenWhenThePageWasLeft() = runBlocking {
        val box = FakeTorBox { path, _, _ -> if (path.endsWith("/mylist") && !path.contains("web") && !path.contains("usenet")) ok("""[{"id":1,"name":"Ivy Lane - Night Bus","download_type":"torrent","created_at":"2026-01-01","cached":true,"files":[{"id":0,"name":"Ivy Lane - Night Bus/01 - Harbour.flac","size":9},{"id":1,"name":"Ivy Lane - Night Bus/02 - Transfer.flac","size":9}]}]""") else if (path.endsWith("/mylist")) ok("[]") else no(404, "NOT_FOUND") }
        val scope = CoroutineScope(Dispatchers.Default)
        val building = CompletableDeferred<Unit>(); val go = CountDownLatch(1); var hold = false
        val library = MusicLibrary(Files.createTempDirectory("left").toFile(), TorBox(OkHttpClient(), box.url) { "t" }, scope, { ReadTags(Tags(album = "Night Bus (Remastered)"), byteArrayOf(7)) }, { ByteArray(1) }, { it },
            fixes = { if (hold) { building.complete(Unit); go.await() }; Fixes() })
        withTimeout(10_000) { library.refresh() }
        val album = library.state.value.albums.single(); assertEquals("Night Bus", album.title)
        hold = true
        val page = launch(Dispatchers.IO) { library.cover(album) }
        building.await(); page.cancel(); hold = false; go.countDown(); page.join()
        withTimeout(10_000) { library.cover(library.state.value.albums.single()) }
        assertEquals("Night Bus (Remastered)", library.state.value.albums.single().title)
        scope.cancel(); box.close()
    }

    @Test fun aLoneSongGetsTheCoverOfItsAlbum() = runBlocking {
        val box = FakeTorBox { path, q, _ -> when {
            path.startsWith("/pic") -> 200 to "right".toByteArray()
            path == "/search" && "Harbour" in q["q"]!! -> 200 to """{"data":[{"title":"Harbour","duration":177,"artist":{"name":"Ivy Lane"},"album":{"title":"Night Bus","md5_image":"m","cover_xl":"http://${host()}/pic"}}]}"""
            path.startsWith("/search") -> 200 to """{"data":[]}"""
            path.endsWith("/mylist") -> ok("""[{"id":1,"name":"Harbour - Ivy Lane","download_type":"torrent","created_at":"2026-01-01","cached":true,"files":[{"id":0,"name":"Harbour - Ivy Lane/Harbour - Ivy Lane.m4a","size":9}]}]""")
            else -> ok("[]") } }
        host = { box.url.removePrefix("http://") }
        val search = CoverSearch(OkHttpClient(), box.url)
        // Its tags name the song and take that for the album's name too, as stores do. Its length isn't in the file.
        for (tags in listOf(Tags("Harbour", "Ivy Lane", "Harbour"), Tags())) {
            val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1))
            val library = MusicLibrary(Files.createTempDirectory("cover").toFile(), TorBox(OkHttpClient(), box.url) { "t" }, scope, { ReadTags(tags, null) }, { ByteArray(1) }, { it }, identify = search::albumsOf, lookup = search::find)
            library.refresh()
            withTimeout(10_000) { library.state.first { s -> s.songs.values.singleOrNull()?.let { it.title == "Harbour" && it.artist == "Ivy Lane" && (tags.album != null || it.durationMs == 177_000L) } == true } }
            assertEquals("right", library.cover(library.state.value.albums.single())!!.readText())
            scope.cancel()
        }
        box.close()
    }
    private var host: () -> String = { "" }

    @Test fun aWholeAlbumStillGetsItsOrder() {
        val full = album("addon:k:album:x", "Night Bus", "Rain", "Harbour", numbered = true)
        assertEquals(listOf("Rain" to 1, "Harbour" to 2), album("1", "Night Bus", "Harbour", "Rain").filledFrom(full)!!.songs.map { it.title to it.track })
        assertNull(album("1", "Night Bus", "Harbour", "Rain", numbered = true).filledFrom(full))
    }

    @Test fun oneSongIsNotTheAlbum() {
        val offered = AddonAlbum("k", "album", "x", "Night Bus", "Ivy Lane", null, null)
        assertFalse(offered in Owned(listOf(album("1", "Night Bus", "Harbour")))); assertTrue(offered in Owned(listOf(album("1", "Night Bus", *ten))))
        assertTrue("Numbers are missing", album("1", "Night Bus", *ten, numbered = true).let { a -> a.copy(songs = a.songs.drop(4)) }.looksPartial)
        assertFalse(album("1", "Night Bus", *ten, numbered = true).looksPartial)
    }

    @Test fun theAddonsFillInTheRest() = runBlocking {
        val box = FakeTorBox { path, _, _ ->
            when (path) {
                "/manifest.json" -> 200 to """{"name":"Open Shelf","resources":["search","stream"]}"""
                "/search" -> 200 to """{"albums":[{"id":"0","title":"Night Bus Live","artist":"Ivy Lane"},{"id":"1","title":"Night Bus (Deluxe Edition)","artist":"Ivy Lane"}]}"""
                "/album/1" -> 200 to """{"title":"Night Bus","artist":"Ivy Lane","year":2003,"tracks":[{"id":"1","title":"Rain"},{"id":"2","title":"HARBOUR ft. Moss"},{"id":"3","title":"Transfer"}]}"""
                else -> 404 to ""
            }
        }
        val addons = Addons(OkHttpClient(), Files.createTempDirectory("whole").toFile(), CoroutineScope(Dispatchers.Default))
        val mine = album("1", "Night Bus", "Harbour (feat. Moss)")
        assertNull("No addons", addons.whole(mine)); addons.install("${box.url}/manifest.json")
        val filled = mine.filledFrom(addons.whole(mine)!!)!!
        assertEquals(listOf("Rain", "Harbour (feat. Moss)", "Transfer"), filled.songs.map { it.title })
        assertEquals("Your own copy is the one that plays", listOf(true, false, true), filled.songs.map { it.fromAddon })
        assertEquals("1", filled.id); assertEquals(listOf(1, 2, 3), filled.songs.map { it.track }); assertEquals(2003, filled.year)
        val asked = box.asked.size; addons.whole(mine); assertEquals("Only asked once", asked, box.asked.size)
        assertNull("Another album with the same name", addons.whole(album("2", "Night Bus", "Something else")))
        box.close()
    }
}
