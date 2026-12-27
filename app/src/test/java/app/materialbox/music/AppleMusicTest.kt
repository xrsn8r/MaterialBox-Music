package app.materialbox.music

import app.materialbox.music.data.AppleMusic
import app.materialbox.music.data.CoverSearch
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AppleMusicTest {
    private var box: FakeTorBox? = null
    private val requests = mutableListOf<String>()
    @After fun stop() { box?.close() }

    private var catalogue = true; private var search: String? = null
    private fun deezerSong(title: String, album: String, id: Int, seconds: Int) = """{"title":"$title","duration":$seconds,"artist":{"name":"Ivy Lane"},"album":{"title":"$album","id":$id}}"""
    private fun track(title: String, album: Int, id: Int, ms: Int, rating: String = "explicit", name: String = "Small Weather") =
        """{"wrapperType":"track","trackName":"$title","artistName":"Ivy Lane","collectionName":"$name","collectionId":$album,"trackId":$id,"trackTimeMillis":$ms,"trackExplicitness":"$rating"}"""
    private fun record(name: String, id: Int, songs: Int, rating: String = "explicit") =
        """{"wrapperType":"collection","collectionName":"$name","artistName":"Ivy Lane","collectionId":$id,"trackCount":$songs,"collectionExplicitness":"$rating"}"""

    private fun finder() = FakeTorBox { path, q, _ ->
        requests += path + (q["upc"]?.let { "?$it" } ?: "")
        fun list(vararg s: String) = 200 to """{"data":[${s.joinToString(",")}]}"""
        fun apple(vararg s: String) = 200 to """{"resultCount":${s.size},"results":[${s.joinToString(",")}]}"""
        when {
            path == "/apple/search" -> search?.let { apple(it) } ?: (403 to "")
            path == "/apple/lookup" -> when (q["upc"]) {
                "111" -> apple(record("Small Weather", 11, 9, "cleaned"), record("Small Weather", 10, 9), track("Harbour", 11, 71, 200_000, "cleaned"), track("Harbour (Live)", 10, 69, 200_500), track("Harbour", 10, 70, 201_000))
                "222" -> apple(record("Harbour - Single", 20, 1), track("Harbour", 20, 80, 200_000, name = "Harbour - Single"))
                "333" -> apple(record("Small Weather (Deluxe Edition)", 30, 14))
                else -> apple()
            }
            !catalogue -> 500 to ""
            path == "/search" -> list(deezerSong("Harbour (Live)", "Live at the Pier", 9, 200), deezerSong("Harbour", "Harbour", 2, 200), deezerSong("Harbour", "Small Weather", 1, 200))
            path == "/search/album" -> list("""{"id":3,"title":"Small Weather (Deluxe Edition)","nb_tracks":14,"artist":{"name":"Ivy Lane"}}""", """{"id":1,"title":"Small Weather","nb_tracks":9,"artist":{"name":"Ivy Lane"}}""", """{"id":4,"title":"Small Weather","nb_tracks":9,"artist":{"name":"Someone Else"}}""")
            path.startsWith("/album/") -> 200 to """{"upc":"${path.last().toString().repeat(3)}"}"""
            else -> 404 to ""
        }
    }.also { box = it }.let { AppleMusic(OkHttpClient(), CoverSearch(OkHttpClient(), it.url), it.url + "/apple") }

    @Test fun findsTheSongOnItsOwnAlbum() = runBlocking {
        val a = finder()
        // Not the clean version, the live one, or the single.
        val link = a.song("Harbour", "Ivy Lane feat. Saltwind", "Small Weather", 200_000)
        assertEquals("https://music.apple.com/album/10?i=70", link.url); assertTrue(link.exact)
        assertEquals("One release was enough", listOf("/search", "/album/1", "/apple/lookup?111"), requests)
        a.song("Harbour", "Ivy Lane feat. Saltwind", "Small Weather", 200_000); assertEquals("Remembered", 3, requests.size)
        assertEquals("https://music.apple.com/album/20?i=80", a.song("Harbour", "Ivy Lane", "Harbour", 200_000).url)
    }

    @Test fun findsTheRightEditionOfAnAlbum() = runBlocking {
        val a = finder()
        assertEquals("https://music.apple.com/album/10", a.album("Small Weather", "Ivy Lane", 9).url)
        assertEquals("https://music.apple.com/album/30", a.album("Small Weather (Deluxe Edition)", "Ivy Lane", 14).url)
        assertFalse("A live album is another one", a.album("Small Weather (Live)", "Ivy Lane", 9).exact)
    }

    @Test fun sharesASearchWhenItIsNotSure() = runBlocking {
        val a = finder()
        val link = a.song("Harbour & Co", "Ivy Lane", null, 0)
        assertFalse(link.exact); assertEquals("https://music.apple.com/search?term=Ivy%20Lane%20Harbour%20%26%20Co", link.url)
        assertFalse("Another recording", a.song("Harbour", "Ivy Lane", "Small Weather", 320_000).exact)
        // Asked again later, since Apple's own search may answer then.
        search = track("Harbour", 40, 90, 320_000); assertEquals("https://music.apple.com/album/40?i=90", a.song("Harbour", "Ivy Lane", "Small Weather", 320_000).url)
        catalogue = false; assertEquals("Without the catalogue", "https://music.apple.com/album/40?i=90", a.song("Harbour", "Ivy Lane", null, 320_500).url)
        search = null; assertThrows(IOException::class.java) { runBlocking { a.song("Harbour", "Ivy Lane", null, 319_000) } }; Unit
    }

    /** Only when requests for, as it uses the real services: MB_REAL=1. */
    @Test fun findsRealMusic() = runBlocking {
        org.junit.Assume.assumeTrue(System.getenv("MB_REAL") != null)
        val http = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build(); val a = AppleMusic(http, CoverSearch(http))
        listOf(listOf("One More Time", "Daft Punk", "Discovery", "320"), listOf("Dreams - 2004 Remaster", "Fleetwood Mac", "Rumours", "257"), listOf("CUFF IT", "Beyoncé", "RENAISSANCE", "225"), listOf("BIRDS OF A FEATHER", "Billie Eilish", "HIT ME HARD AND SOFT", "210"), listOf("Motion Sickness", "Phoebe Bridgers", "Stranger in the Alps", "229"))
            .forEach { (t, by, on, s) -> println("REAL $t -> ${a.song(t, by, on, s.toLong() * 1000)}"); println("REAL $on -> ${a.album(on, by, 12)}") }
    }
}
