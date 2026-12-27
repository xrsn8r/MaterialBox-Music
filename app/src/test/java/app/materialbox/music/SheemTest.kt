package app.materialbox.music

import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.AddonException
import app.materialbox.music.data.Addons
import app.materialbox.music.data.CoverSearch
import app.materialbox.music.data.LyricsFinder
import app.materialbox.music.data.Quality
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Addons in Sheem's format, by the examples in its documentation. */
class SheemTest {
    private val dir = Files.createTempDirectory("sheem").toFile()
    private val log = java.util.Collections.synchronizedList(ArrayList<Pair<String, Map<String, String>>>())
    private var box: FakeTorBox? = null
    private var clock = 1_000_000_000L
    @After fun stop() { box?.close(); dir.deleteRecursively() }

    private fun serve(answer: (String, Map<String, String>) -> Pair<Int, Any>) = FakeTorBox { path, q, _ -> log += path to q; answer(path, q) }.also { box = it }.url
    private fun addons(url: String = "http://127.0.0.1:1") = Addons(OkHttpClient(), dir, CoroutineScope(Dispatchers.IO), now = { clock }, catalogue = CoverSearch(OkHttpClient(), "$url/deezer"))
    private fun said(block: suspend () -> Unit): AddonException = runBlocking { try { block(); error("It worked") } catch (e: AddonException) { assertFalse("Never shows the key", "s3cret" in e.stackTraceToString()); e } }
    private fun manifest(can: String, more: String = "") = """{"sheem":1,"id":"com.example.crate","name":"Crate","resources":[$can]$more}"""

    private val deezer = """{"data":[{"id":77,"title":"Paper Boats","isrc":"XX1234567890","duration":201,"explicit_lyrics":false,"artist":{"name":"The Meadowlarks"},"album":{"title":"Low Tide","md5_image":"a","cover_big":"https://img.example/a.jpg"}}]}"""

    @Test fun takesAddonsThatOnlyHaveFilesOrLyrics() = runBlocking {
        var m = manifest("\"stream\"")
        val url = serve { path, _ -> if (path.endsWith("/manifest.json")) 200 to m else 404 to "" }
        val a = addons(); a.load()
        assertTrue(a.install("$url/s3cret/manifest.json").plays)
        m = manifest("\"lyrics\""); a.install("https://music.sheem.co/addons?add=" + java.net.URLEncoder.encode("$url/words/manifest.json", "UTF-8")).let { assertFalse(it.plays); assertTrue(it.sings) }
        val again = addons(); again.load(); assertEquals(a.installed.value, again.installed.value)
        assertTrue("Isn't asked for songs", a.search(a.installed.value.last(), "x").isEmpty)
        m = manifest("\"search\""); assertTrue("neither songs nor lyrics" in said { a.install("$url/b/manifest.json") }.message!!)
        m = manifest("\"stream\"").replace(":1,", ":2,"); assertTrue("newer version" in said { a.install("$url/c/manifest.json") }.message!!)
        m = manifest("\"stream\"", ""","needsConfig":true,"configure":"https://example.com/setup""""); assertEquals("https://example.com/setup", said { a.install("$url/d/manifest.json") }.setUp)
        assertEquals(2, a.installed.value.size)
    }

    @Test fun describesASongFromTheCatalogue() = runBlocking {
        var code = 200
        val url = serve { path, _ -> when (path) {
            "/s3cret/manifest.json" -> 200 to manifest("\"stream\""); "/deezer/search" -> 200 to deezer
            "/deezer/search/album" -> 200 to """{"data":[{"id":5,"title":"Low Tide","artist":{"name":"The Meadowlarks"}}]}"""
            "/deezer/album/5/tracks" -> 200 to """{"data":[{"id":77,"title":"Paper Boats","isrc":"XX1234567890","duration":201,"explicit_lyrics":false,"track_position":3,"disk_number":1,"artist":{"name":"The Meadowlarks"}}]}"""
            "/s3cret/stream" -> code to """{"streams":[{"url":"https://x.example/atmos","format":"eac3","atmos":true},{"url":"https://x.example/a.flac","format":"flac"},{"url":"file:///etc/passwd","format":"mp3"},{"url":"https://x.example/a.mp3","format":"mp3","expires":1000100}]}"""
            else -> 404 to "" } }
        val a = addons(url); val crate = a.install("$url/s3cret/manifest.json")
        val page = a.search(crate, "paper boats"); val song = page.songs.single()
        assertEquals("Low Tide", song.album); assertEquals(201_000, song.durationMs)
        val album = a.album(page.albums.single())
        assertEquals("The same song, found another way", song.id, album.songs.single().id); assertEquals(3, album.songs.single().track)

        a.remember(listOf(song))
        val all = a.streams(song.id, Quality.LOSSLESS)
        assertEquals(listOf("https://x.example/a.flac", "https://x.example/a.mp3", "https://x.example/atmos"), all.map { it.url })
        val q = log.last().second
        assertEquals(mapOf("title" to "Paper Boats", "artist" to "The Meadowlarks", "album" to "Low Tide", "duration" to "201", "isrc" to "XX1234567890", "deezer" to "77", "explicit" to "0"), q)
        // The first one didn't open, so it goes last until there are new addresses.
        a.failed(song.id, all[0]); assertEquals("https://x.example/a.mp3", a.stream(song.id).url)
        clock += 3_600_000; assertEquals("https://x.example/a.flac", a.stream(song.id).url)
        assertEquals("Only the file it began with", listOf("https://x.example/a.mp3"), a.streams(song.id, Quality.LOSSLESS, fresh = true, only = all[1].what).map { it.url })
        assertTrue(said { a.streams(song.id, Quality.LOW, only = "ogg/////") }.broken)
        code = 401; assertTrue("login" in said { a.stream(song.id, fresh = true) }.message!!)
        code = 404; assertTrue(said { a.stream(song.id, fresh = true) }.gone)
        code = 500; said { a.stream(song.id, fresh = true) }.let { assertTrue(it.broken); assertFalse(it.gone) }
    }

    @Test fun showsItsOwnLibrary() = runBlocking {
        fun track(n: Int) = """{"id":"t/$n","title":"Song $n","artists":[{"name":"Ivy Lane"},{"name":"Saltwind"}],"album":{"title":"Harbour"},"duration":180.5}"""
        val url = serve { path, q -> when (path) {
            "/manifest.json" -> 200 to manifest("\"stream\",\"catalog\",\"search\"", ""","catalogs":[{"id":"new","type":"album","name":"New in"},{"id":"all","type":"track","name":"Everything"},{"id":"x","type":"film","name":"No"}]""")
            "/catalog/new" -> 200 to """{"items":[{"type":"album","id":"al","title":"Harbour","subtitle":"Ivy Lane"}]}"""
            "/catalog/all" -> 200 to q["skip"]!!.toInt().let { s -> """{"tracks":[${(s until s + 2).joinToString(",") { track(it) }}],"more":${s < 2}}""" }
            "/album/al" -> 200 to """{"item":{"type":"album","id":"al","title":"Harbour","subtitle":"Ivy Lane","cover":"https://img.example/h.jpg"},"tracks":[${track(1)},${track(2)}]}"""
            "/artist/iv" -> 200 to """{"item":{"type":"artist","id":"iv","title":"Ivy Lane"},"tracks":[${track(1)}],"albums":[{"type":"album","id":"al","title":"Harbour"}]}"""
            "/search" -> 200 to """{"tracks":[${track(1)}],"albums":[],"artists":[{"type":"artist","id":"iv","title":"Ivy Lane"}]}"""
            "/stream" -> 200 to """{"streams":[]}"""
            else -> 404 to "" } }
        val a = addons(url); val crate = a.install("$url/manifest.json")
        val home = a.browse(crate)
        assertEquals("New in", home.rows.single().title); assertEquals("Everything", home.albums.single().title)
        assertEquals(listOf("Song 0", "Song 1", "Song 2", "Song 3"), a.album(home.albums.single()).songs.map { it.title })
        val album = a.album(home.rows.single().albums.single()); assertEquals("Ivy Lane, Saltwind", album.songs[0].artist); assertEquals(180_500, album.songs[0].durationMs); assertEquals("https://img.example/h.jpg", album.songs[1].coverUrl)
        val found = a.search(crate, "song"); assertEquals(album.songs[0].id, found.songs.single().id)
        assertEquals("Harbour", a.artist(found.albums.single()).albums.single().title)
        assertTrue("Has it, but no file", said { a.stream(found.songs.single().id) }.gone); assertEquals(mapOf("id" to "t/1"), log.last().second)
        // Another addon can be asked for the same recording by describing it.
        a.remember(found.songs); val other = a.others(found.songs.single().id).first()
        said { a.stream(other) }; assertEquals("Ivy Lane", log.last().second["artist"]); assertEquals("Song 1", log.last().second["title"]); assertNull(log.last().second["id"])
    }

    @Test fun asksForLyrics() = runBlocking {
        var answer = 200 to """{"format":"lrc","text":"[00:12.40]First line\n[00:16.90]Second line"}"""
        val url = serve { path, _ -> when (path) { "/manifest.json" -> 200 to manifest("\"lyrics\""); "/lyrics" -> answer; else -> 404 to "" } }
        val a = addons(url); val crate = a.install("$url/manifest.json")
        val finder = LyricsFinder(File(dir, "l"), emptyList(), more = { a.lyrics() })
        val got = finder.find("Ivy Lane", "Harbour", "Harbour", 180_000).lyrics!!
        assertTrue(got.timed); assertEquals("Crate", got.source); assertEquals("First line", got.lines.first { it.text.isNotEmpty() }.text)
        assertEquals("180", log.last().second["duration"])
        answer = 404 to ""; assertNull(finder.find("Ivy Lane", "Another", "", 0).lyrics)
        a.turn(crate.key, false); val n = log.size; finder.find("Ivy Lane", "Third", "", 0); assertEquals("Off means it stays quiet", n, log.size)
    }

    /** Against Sheem's own example addon, when MB_SHEEM_EXAMPLE is its address. */
    @Test fun worksWithTheirExample() = runBlocking {
        val url = System.getenv("MB_SHEEM_EXAMPLE"); assumeTrue(url != null)
        val a = addons(); val folder = a.install("$url/manifest.json")
        val page = a.search(folder, "harbour"); assertTrue(page.songs.isNotEmpty())
        val home = a.browse(folder); assertEquals("Albums", home.rows.single().title)
        val album = a.album(home.rows.single().albums.first()); assertTrue(album.songs.isNotEmpty())
        assertEquals(album.songs.size, a.album(home.albums.single()).songs.size)
        fun bytes(id: String) = java.net.URL(a.stream(id).url).readBytes().size
        assertTrue(bytes(page.songs.first().id) > 10)
        val described = Addons.songId(folder, app.materialbox.music.data.Sheem.describe("Harbour Lights", listOf("Ivy Lane"), "Harbour", 0))
        assertTrue(bytes(described) > 10)
        assertTrue(said { a.stream(Addons.songId(folder, app.materialbox.music.data.Sheem.describe("Nowhere", listOf("Nobody"), "", 0))) }.gone)
        assertTrue(said { a.album(AddonAlbum(folder.key, "album", "none", "x", null, null, null)) }.gone)
    }
}
