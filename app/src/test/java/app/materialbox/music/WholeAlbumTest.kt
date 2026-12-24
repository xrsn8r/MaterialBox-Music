package app.materialbox.music

import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.Addons
import app.materialbox.music.data.Album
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
        Album(id, title, artist, null, songs.mapIndexed { i, s -> Song("$id/$s", s, artist, id, title, null, if (numbered) i + 1 else null, "M4A", 1) }, addedAt = added)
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
