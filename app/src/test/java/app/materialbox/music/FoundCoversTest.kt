package app.materialbox.music

import app.materialbox.music.data.Album
import app.materialbox.music.data.CoverSearch
import app.materialbox.music.data.MusicLibrary
import app.materialbox.music.data.Song
import app.materialbox.music.data.TorBox
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Covers for music from addons that came without one. */
class FoundCoversTest {
    @get:Rule val folder = TemporaryFolder()

    private fun song(id: String, title: String, artist: String? = "Ivy Lane") = Song("addon:$id", title, artist, "addon:a", "", null, null, "", 0)

    @Test fun looksOnceForTheSameSong(): Unit = runBlocking {
        val asked = mutableListOf<String>()
        val library = MusicLibrary(folder.root, TorBox(OkHttpClient(), "http://127.0.0.1:9") { null }, this, { error("Not read for a cover") }, { ByteArray(0) }, { it },
            lookup = { artist, title, single -> asked += "$artist/$title/$single"; if ("Harbour" in title || "Night" in title) byteArrayOf(4) else null })
        library.load()
        assertNull(library.savedCover(song("a:1", "Harbour")))
        assertArrayEquals(byteArrayOf(4), library.cover(song("a:1", "Harbour"))!!.readBytes())
        assertNotNull("From another addon", library.cover(song("b:7", "Harbour"))); assertNotNull(library.savedCover(song("b:7", "Harbour")))
        assertNull(library.cover(song("a:2", "Unknown"))); assertNull("Not asked again", library.cover(song("a:2", "Unknown")))
        assertNull(library.cover(song("a:3", "Harbour", null)))
        assertNotNull(library.cover(Album("addon:a:album:9", "Night Bus", "Ivy Lane", null, emptyList())))
        assertEquals(listOf("Ivy Lane/Harbour/true", "Ivy Lane/Unknown/true", "Ivy Lane/Night Bus/false"), asked)
    }

    @Test fun guestsDontGetInTheWay(): Unit = runBlocking {
        FakeTorBox { path, q, _ ->
            when {
                path == "/pic" -> 200 to byteArrayOf(1, 2)
                q["q"] == "Moe Julia" -> 200 to """{"data":[{"title":"Julia","artist":{"name":"Moe"},"album":{"title":"x","md5_image":"a","cover_xl":"$url/pic"}}]}"""
                else -> 200 to """{"data":[]}"""
            }
        }.use { assertArrayEquals(byteArrayOf(1, 2), CoverSearch(OkHttpClient(), it.url).find("Moe, Ivy Lane", "Julia", true)) }
    }
}
