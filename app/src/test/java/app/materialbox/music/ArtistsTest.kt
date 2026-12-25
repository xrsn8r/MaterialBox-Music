package app.materialbox.music

import app.materialbox.music.data.Album
import app.materialbox.music.data.Artists
import app.materialbox.music.data.CoverSearch
import app.materialbox.music.data.LibraryState
import app.materialbox.music.data.Song
import app.materialbox.music.ui.Ink
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistsTest {
    private var now = 1_800_000_000_000L
    private var down = false
    private val asked = ArrayList<String>()
    private fun album(title: String, date: String, type: String = "album", cover: Boolean = true) = """{"title":"$title","release_date":"$date","record_type":"$type","md5_image":"${if (cover) "a" else ""}","cover_big":"http://c/$title"}"""
    private val box = FakeTorBox { path, q, _ ->
        asked += path
        when {
            down -> 500 to "{}"
            path == "/search/artist" -> 200 to """{"data":[{"id":1,"name":"Ivy Lane Tribute","nb_fan":9000},{"id":2,"name":"Ivy Lane","nb_fan":10,"picture_xl":"http://p/artist//1000.jpg"},{"id":3,"name":"IVY LANE","nb_fan":500,"picture_xl":"http://p/artist/abc/1000.jpg"}]}"""
            path == "/artist/2/albums" -> 200 to """{"data":[${album("Quiet Rooms", "2001-01-01")}]}"""
            path == "/artist/3/albums" -> 200 to """{"data":[${album("Night Bus (Deluxe Edition)", "2020-05-01")},${album("Night Bus", "2019-05-01")},${album("Harbour", "2022-01-01", "single")},${album("Shoreline", "2024-01-01", cover = false)},${album("Odd", "0000-00-00", "ep")}]}"""
            path.endsWith("/top") -> 200 to """{"data":[{"title":"Rain","duration":200,"album":{"title":"Night Bus","md5_image":"a","cover_medium":"http://c/1"}},{"title":"Rain (2020 Remaster)","duration":201,"album":{"title":"Night Bus"}}]}"""
            path.endsWith("/related") -> 200 to """{"data":[{"name":"Saltwind","picture_medium":"http://p/artist/x/250.jpg"},{"name":"Moss","picture_medium":"http://p/artist//250.jpg"}]}"""
            path == "/v1/signatures" -> when (q["artist"]) {
                "Ivy Lane" -> 200 to """{"artist":{"name":"Ivy Lane"},"signatures":[{"asset":{"url":"http://s/Sig_of_Moss_%26_Ferry.svg"}},{"asset":{"url":"http://s/Ivy_Lane_signature.svg?x=1"}}]}"""
                "Moss" -> 200 to """{"matches":[{"name":"Moss & Ferry"}]}"""
                "Kestrel" -> 200 to """{"artist":{"name":"Kestrels"},"signatures":[{"asset":{"url":"http://s/no.svg"}}]}"""
                else -> 404 to "{}"
            }
            else -> 404 to "{}"
        }
    }
    private val artists = Artists(Files.createTempDirectory("artists").toFile(), CoverSearch(OkHttpClient(), box.url), OkHttpClient(), box.url) { now }
    @After fun stop() = box.close()

    @Test fun findsTheRightArtist() = runBlocking {
        val a = artists.about("Ivy Lane", emptyList())!!
        assertEquals("The best known one of exactly this name", "http://p/artist/abc/1000.jpg", a.photo)
        assertEquals("The newest first, and each once", listOf("Shoreline" to 2024, "Harbour" to 2022, "Night Bus" to 2019, "Odd" to null), a.releases.map { it.title to it.year })
        assertEquals(listOf(true, false, true, false), a.releases.map { it.full }); assertNull(a.releases[0].coverUrl)
        assertEquals(listOf("Rain"), a.top.map { it.title }); assertEquals(200_000L, a.top[0].durationMs)
        assertEquals(listOf("Saltwind" to "http://p/artist/x/250.jpg", "Moss" to null), a.similar.map { it.name to it.photo })
    }

    @Test fun yourAlbumsTellNamesakesApart() = runBlocking {
        val a = artists.about("Ivy Lane", listOf("Quiet Rooms [FLAC]", "Quiet Rooms"))!!
        assertNull("The grey stand-in isn't a photo", a.photo); assertEquals(listOf("Quiet Rooms"), a.releases.map { it.title })
    }

    @Test fun keepsWhatItFound() = runBlocking {
        artists.about("Ivy Lane", emptyList()); val n = asked.size
        artists.about("Ivy Lane", emptyList()); assertEquals(n, asked.size)
        now += 8 * 86_400_000L; down = true
        assertEquals("Last week's, without a connection", "IVY LANE", artists.about("Ivy Lane", emptyList())!!.name)
        assertTrue(runCatching { artists.about("Saltwind", emptyList()) }.exceptionOrNull() is IOException)
        down = false
        assertNull(artists.about("Nobody", emptyList()))
        assertEquals("With guests in the name", "IVY LANE", artists.about("Ivy Lane, Moss", emptyList())!!.name)
    }

    @Test fun onlyTheirOwnSignature() = runBlocking {
        assertEquals("Not the one that belongs to someone else", "http://s/Ivy_Lane_signature.svg?x=1", artists.signature("Ivy Lane"))
        assertNull(artists.signature("Moss")); assertNull(artists.signature("Kestrel")); assertNull(artists.signature("Saltwind"))
    }

    @Test fun knowsWhoseSongItIs() {
        fun song(artist: String?, album: String) = Song("$album-$artist", "Rain", artist, album, album, null, 1, "FLAC", 1)
        val albums = listOf("a" to "Ivy Lane", "b" to "Finch, The Tailor", "c" to "Various Artists", "d" to "Moss").map { (id, by) -> Album(id, id, by, null, listOf(song(null, id))) }
        val library = LibraryState(albums)
        fun of(artist: String?, album: String) = library.artistOf(song(artist, album))
        assertEquals("Ivy Lane", of(null, "a")); assertEquals("Ivy Lane", of("IVY LANE", "x")); assertEquals("Ivy Lane", of("Ivy Lane feat. Kestrel", "a"))
        assertEquals("A comma inside a name", "Finch, The Tailor", of("Finch, The Tailor", "x")); assertEquals("Finch, The Tailor", of("Finch, The Tailor, Moss", "b"))
        assertEquals("Moss", of("Moss, Kestrel", "x")); assertEquals("Nobody you have", "Kestrel, Wren", of("Kestrel, Wren", "x")); assertEquals("Kestrel", of("Kestrel ft. Wren", "x"))
        assertNull(of(null, "c")); assertNull(of(null, "x")); assertEquals("Kestrel", of("Kestrel", "c"))
    }

    @Test fun picturesAreNamedAfterTheArtist() {
        assertTrue(Artists.named("https://s/a/The%20Hollow%20Pines.webp", "The Hollow Pines")); assertTrue(Artists.named("https://s/Hollow_Pines_autograph.svg?u=2", "The Hollow Pines"))
        assertTrue(Artists.named("https://s/%C3%89lise_Marlow%27s_signature.svg", "Élise Marlow"))
        for (no in listOf("https://s/Sig_of_%C3%89lise_Marlow.svg", "https://s/Hollow_Pines_exhibit.jpg", "https://s/%ZZ.svg")) assertFalse(no, Artists.named(no, "The Hollow Pines"))
    }

    @Test fun asksWikimediaForPreviews() {
        assertEquals("https://upload.wikimedia.org/wikipedia/commons/thumb/1/14/Ivy_Lane%27s.svg/500px-Ivy_Lane%27s.svg.png", Artists.preview("https://upload.wikimedia.org/wikipedia/commons/1/14/Ivy_Lane%27s.svg?utm_source=x"))
        for (other in listOf("https://upload.wikimedia.org/wikipedia/commons/1/14/Ivy.png", "http://s/ivy.svg")) assertEquals(other, Artists.preview(other))
    }

    @Test fun inkIsOnlyTheStrokes() {
        val w = 20; val h = 10
        fun picture(paper: Int, ink: Int, at: (Int, Int) -> Boolean) = IntArray(w * h) { if (at(it % w, it / w)) ink else paper }
        val line = { x: Int, y: Int -> x in 4..13 && y in 3..6 && (x + y) % 4 == 0 }
        val black = 0xFF000000.toInt(); val white = -1
        for ((name, paper, ink) in listOf(Triple("transparent", 0, black), Triple("white", white, black), Triple("black", black, white), Triple("grey ink", white, 0xFF666666.toInt()))) {
            val s = Ink.strokes(picture(paper, ink, line), w, h)!!
            assertEquals(name, 10 to 4, s.width to s.height)
            assertEquals(name, 0x00FFFFFF, s.pixels[0]); assertEquals(name, white, s.pixels.first { it ushr 24 > 0 })
        }
        assertNull("An empty page", Ink.strokes(picture(white, white, line), w, h)); assertNull(Ink.strokes(picture(0, 0, line), w, h))
        assertNull("A filled shape", Ink.strokes(picture(white, black) { x, y -> x in 2..17 && y in 2..7 }, w, h))
    }
}
