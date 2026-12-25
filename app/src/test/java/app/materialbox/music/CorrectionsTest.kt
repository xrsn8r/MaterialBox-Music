package app.materialbox.music

import app.materialbox.music.data.Album
import app.materialbox.music.data.AlbumFix
import app.materialbox.music.data.CleanUp
import app.materialbox.music.data.Corrections
import app.materialbox.music.data.CoverSearch
import app.materialbox.music.data.Download
import app.materialbox.music.data.Fixes
import app.materialbox.music.data.MusicLibrary
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.RemoteFile
import app.materialbox.music.data.SongFix
import app.materialbox.music.data.TorBox
import app.materialbox.music.data.corrected
import app.materialbox.music.sync.Change
import app.materialbox.music.sync.SyncedCorrections
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Details corrected by hand, and tidying up the library. */
class CorrectionsTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val dir = Files.createTempDirectory("fix").toFile()
    private var box: FakeTorBox? = null
    @After fun stop() { box?.close(); scope.cancel(); dir.deleteRecursively() }

    private fun download(id: Long, name: String, vararg files: String, type: String = "torrent", size: Long = 900) =
        Download(type, id, name, "2026-01-0$id", files.mapIndexed { i, f -> RemoteFile(i.toLong(), "$name/$f", size) })
    private fun albums(vararg d: Download) = MusicLibrary.build(d.toList(), emptyMap())
    private val bus = arrayOf("01 - Harbour.flac", "02 - Depot.flac", "03 - Last Stop.flac", "04 - Yellow Coat.flac", "05 - Transfer.flac")

    @Test fun laysCorrectionsOverTheAlbum() {
        val a = albums(download(1, "Ivy Lne - Nite Bus (2003)", *bus)).single()
        val ids = a.songs.map { it.id }
        val b = listOf(a).corrected(Fixes(mapOf(ids[0] to SongFix(title = "Harbor", track = 9), ids[1] to SongFix(artist = "Ivy Lane feat. Saltwind")), mapOf(ids[0] to AlbumFix(ids, "Night Bus", "Ivy Lane", 2004)))).single()
        assertEquals(listOf("Night Bus", "Ivy Lane", 2004, a.id), listOf(b.title, b.artist, b.year, b.id))
        assertEquals("Moved to its new place", listOf("Depot", "Last Stop", "Yellow Coat", "Transfer", "Harbor"), b.songs.map { it.title })
        assertEquals("Ivy Lane feat. Saltwind", b.songs[0].artist); assertTrue(b.songs.drop(1).all { it.artist == "Ivy Lane" }); assertTrue(b.songs.all { it.album == "Night Bus" })
        assertEquals("Nothing else is touched", listOf(a), listOf(a).corrected(Fixes(mapOf("torrent:77:1" to SongFix("X")))))
    }

    @Test fun sameNameMakesPartsOneAlbum() {
        val parts = albums(download(1, "Ivy Lane - Night Bus", *bus.take(2).toTypedArray()), download(2, "Ivy Lane - Nite Bus", *bus.drop(3).toTypedArray()))
        assertEquals(2, parts.size)
        val wrong = parts.first { it.title == "Nite Bus" }
        val whole = parts.corrected(Fixes(albums = mapOf("x" to AlbumFix(wrong.songs.map { it.id }, "Night Bus")))).single()
        assertEquals(listOf("Harbour", "Depot", "Yellow Coat", "Transfer"), whole.songs.map { it.title })
    }

    @Test fun keepsThemAndUndoesThem() = runBlocking {
        val file = File(dir, "corrections.json")
        val c = Corrections(file, scope); c.load()
        c.fix("torrent:1:0", SongFix("Harbor")); c.fix(AlbumFix(listOf("torrent:1:0", "torrent:1:1"), "Night Bus"))
        c.fix(AlbumFix(listOf("torrent:1:1", "torrent:1:2"), "Night Bus II"))
        assertEquals("The newer one replaces it", listOf("Night Bus II"), c.all.value.albums.values.map { it.title })
        withTimeout(5_000) { while (runCatching { "Night Bus II" !in file.readText() }.getOrDefault(true)) delay(10) }
        val again = Corrections(file, scope); again.load(); assertEquals(c.all.value, again.all.value)
        again.fix("torrent:1:0", SongFix()); again.fix(AlbumFix(listOf("torrent:1:2"))); assertTrue(again.all.value.isEmpty)
        val broken = File(dir, "broken.json").apply { writeText("{nope") }
        assertTrue(Corrections(broken, scope).also { it.load() }.unreadable)
    }

    @Test fun syncs() = runBlocking {
        val here = Corrections(File(dir, "a"), scope).also { it.load() }; val there = Corrections(File(dir, "b"), scope).also { it.load() }
        here.fix("torrent:1:0", SongFix("Harbor", track = 2)); here.fix(AlbumFix(listOf("torrent:1:0"), "Night Bus", cover = "https://x.example/c.jpg"))
        val sent = SyncedCorrections(here).entries()
        SyncedCorrections(there).apply(sent.map { (id, v) -> Change(id, v) })
        assertEquals(here.all.value, there.all.value)
        SyncedCorrections(there).apply(sent.keys.map { Change(it, null) }); assertTrue(there.all.value.isEmpty)
    }

    @Test fun showsTheChosenCover() = runBlocking {
        val t = FakeTorBox { path, _, _ ->
            when {
                path.endsWith("/mylist") -> ok("""[{"id":1,"name":"Ivy Lane - Night Bus","download_type":"torrent","created_at":"2026-01-01","cached":true,"files":[${bus.withIndex().joinToString(",") { (i, f) -> """{"id":$i,"name":"Ivy Lane - Night Bus/$f","size":9}""" }},{"id":50,"name":"Ivy Lane - Night Bus/cover.jpg","size":9}]}]""")
                path == "/new.jpg" -> 200 to byteArrayOf(5, 5)
                else -> no(404, "NOT_FOUND")
            }
        }.also { box = it }
        val fixes = Corrections(File(dir, "c.json"), scope).also { it.load() }; val http = OkHttpClient()
        val lib = MusicLibrary(File(dir, "lib"), TorBox(http, t.url) { "t" }, scope, { null }, { byteArrayOf(1) }, { it }, fixes = { fixes.all.value }, picture = CoverSearch(http, t.url)::picture)
        lib.load(); lib.refresh()
        assertEquals(null, lib.state.value.error)
        val album = lib.state.value.albums.single(); assertArrayEquals(byteArrayOf(1), lib.cover(album)!!.readBytes())
        val ids = album.songs.map { it.id }
        fixes.fix(AlbumFix(ids, title = "Night Buses", cover = "${t.url}/new.jpg")); lib.correct()
        lib.refresh(thorough = true)
        val now = lib.state.value.albums.single(); assertEquals("Night Buses", now.title)
        assertArrayEquals(byteArrayOf(5, 5), lib.cover(now)!!.readBytes()); assertArrayEquals("Also in the notification", byteArrayOf(5, 5), lib.savedCover(now.songs[0])!!.readBytes())
        val own = lib.keepPicture(byteArrayOf(8))!!; fixes.fix(AlbumFix(ids, cover = own)); assertArrayEquals(byteArrayOf(8), lib.cover(now)!!.readBytes())
        fixes.fix(AlbumFix(ids, cover = "own:elsewhere")); assertArrayEquals("On another device only", byteArrayOf(1), lib.cover(now)!!.readBytes())
    }

    @Test fun findsCopies() {
        val good = download(1, "Ivy Lane - Night Bus (2003) [FLAC]", *bus); val small = download(2, "Ivy Lane - Night Bus [320]", *bus.map { it.replace("flac", "mp3") }.toTypedArray(), size = 300)
        val other = download(3, "Ivy Lane - Small Weather", *bus)
        val copies = CleanUp.copies(albums(small, good, other)).single()
        assertEquals("The better one first", listOf("torrent:1", "torrent:2"), copies.albums.map { it.songs[0].id.substringBeforeLast(':') })
        assertTrue(CleanUp.copies(albums(good, other)).isEmpty())
    }

    @Test fun neverRemovesAnythingElse() {
        val both = download(1, "Ivy Lane - Discography", *(bus.map { "Night Bus/$it" } + bus.map { "Small Weather/$it" }).toTypedArray())
        val single = download(2, "Ivy Lane - Night Bus", *bus)
        val all = albums(both, single)
        val inBoth = all.first { a -> a.songs[0].id.startsWith("torrent:1:") }; val alone = all.first { a -> a.songs[0].id.startsWith("torrent:2:") }
        assertNotNull(CleanUp.inTheWay(inBoth, all, listOf(both, single)))
        assertNull(CleanUp.inTheWay(alone, all, listOf(both, single)))
        val film = single.copy(files = single.files + RemoteFile(90, "Ivy Lane - Night Bus/Live.MKV", 5))
        assertNotNull(CleanUp.inTheWay(alone, all, listOf(both, film)))
    }

    @Test fun deletesOnlyThatDownload() = runBlocking {
        val sent = CopyOnWriteArrayList<String>()
        val t = FakeTorBox { path, _, ex -> sent += "$path ${ex.requestBody.readBytes().decodeToString()}"; ok("null") }.also { box = it }
        val torbox = TorBox(OkHttpClient(), t.url) { "t" }
        torbox.delete("torrent", 7); torbox.delete("usenet", 8); torbox.delete("webdl", 9)
        assertTrue(sent[0], sent[0].endsWith("""torrents/controltorrent {"torrent_id":7,"operation":"delete","all":false}"""))
        assertTrue(sent[1], sent[1].endsWith("""usenet/controlusenetdownload {"usenet_id":8,"operation":"delete","all":false}"""))
        assertTrue(sent[2], sent[2].endsWith("""webdl/controlwebdownload {"webdl_id":9,"operation":"delete","all":false}"""))
    }

    @Test fun findsMissingSongs() = runBlocking {
        var broken = false
        val t = FakeTorBox { path, q, _ ->
            when {
                broken -> 500 to ""
                path == "/search/album" && "Night Bus" in q["q"]!! -> 200 to """{"data":[
                    {"id":1,"title":"Night Bus (Deluxe Edition)","nb_tracks":9,"artist":{"name":"Ivy Lane"}},{"id":2,"title":"Night Bus","nb_tracks":7,"artist":{"name":"Ivy Lane"}},
                    {"id":3,"title":"Night Bus","nb_tracks":1,"artist":{"name":"Ivy Lane"}},{"id":4,"title":"Night Bus","nb_tracks":5,"artist":{"name":"Someone Else"}}]}"""
                path == "/search/album" && "Small Weather" in q["q"]!! -> 200 to """{"data":[{"id":5,"title":"Small Weather","nb_tracks":5,"artist":{"name":"Ivy Lane"}},{"id":6,"title":"Small Weather (Deluxe)","nb_tracks":12,"artist":{"name":"Ivy Lane"}}]}"""
                path == "/album/2/tracks" -> 200 to """{"data":[${(listOf("Harbour", "Depot (Remastered)", "Last Stop", "Yellow Coat", "Transfer", "Window Seat", "Night Bus")).joinToString(",") { """{"title":"$it"}""" }}]}"""
                else -> 200 to """{"data":[]}"""
            }
        }.also { box = it }
        val mine = albums(download(1, "Ivy Lane - Night Bus", *bus), download(2, "Ivy Lane - Small Weather", *bus), download(3, "Kestrel - Undertow", *bus))
        var time = 1_000_000_000_000L
        fun cleanUp() = CleanUp(File(dir, "clean.json"), CoverSearch(OkHttpClient(), t.url), { time }, 0)
        val c = cleanUp(); c.look(mine)
        val gap = c.state.value.gaps.single()
        assertEquals("Night Bus", gap.album.title); assertEquals(listOf("Window Seat", "Night Bus"), gap.missing); assertEquals(7, gap.total); assertEquals(0, c.state.value.left)
        val asked = t.asked.size; c.hide(gap.key)
        val later = cleanUp(); later.look(mine); assertEquals("Remembered", asked, t.asked.size); assertEquals(1, later.state.value.gaps.size); assertTrue(gap.key in later.state.value.hidden)
        broken = true; time += 40L * 24 * 60 * 60_000; later.look(mine)
        assertTrue(later.state.value.problem); assertEquals("What was known stays", 1, later.state.value.gaps.size)
        assertFalse(later.state.value.left > 0)
    }
}
