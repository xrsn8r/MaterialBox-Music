package app.materialbox.music

import app.materialbox.music.data.Addition
import app.materialbox.music.data.Album
import app.materialbox.music.data.CoverSearch
import app.materialbox.music.data.MusicLibrary
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.ReadTags
import app.materialbox.music.data.Song
import app.materialbox.music.data.TorBox
import app.materialbox.music.data.TorBoxException
import app.materialbox.music.ui.Order
import app.materialbox.music.ui.inOrder
import com.sun.net.httpserver.HttpExchange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files
import java.security.MessageDigest

/** Adding music to TorBox, following it until it's here, and finding covers for it. */
class AddingTest {
    private val http = OkHttpClient()
    private val scope = CoroutineScope(Dispatchers.Default)
    private var box: FakeTorBox? = null
    @After fun stop() { box?.close(); scope.cancel() }

    private fun fake(answer: FakeTorBox.(String, Map<String, String>, HttpExchange) -> Pair<Int, Any>) = FakeTorBox(answer).also { box = it }

    private val hash = "a".repeat(40)
    private val info = "d6:lengthi5e4:name5:Album12:piece lengthi16384e6:pieces20:${"x".repeat(20)}e"
    private val torrent = "d8:announce14:http://t.test/13:creation datei1e4:info${info}5:nodesl4:infoee".toByteArray(Charsets.ISO_8859_1)

    @Test fun findsTheLinkInWhatWasPasted() {
        val magnet = Addition.parse("Paper Boats magnet:?xt=urn:btih:$hash&dn=Paper+Boats%20%281997%29 sent from my phone") as Addition.Magnet
        assertEquals("Paper Boats (1997)", magnet.name); assertEquals(hash, magnet.hash)
        assertEquals(Addition.Web("https://shop.example/a.zip?x=1"), Addition.parse("Your order: https://shop.example/a.zip?x=1"))
        assertEquals(hash, Addition.parse(" $hash ")!!.hash)
        assertNull(Addition.parse("paper boats")); assertNull(Addition.parse(""))
    }

    @Test fun readsATorrentsHash() {
        val expected = MessageDigest.getInstance("SHA-1").digest(info.toByteArray(Charsets.ISO_8859_1)).joinToString("") { "%02x".format(it) }
        assertTrue(Addition.isTorrent(torrent)); assertEquals(expected, Addition.Torrent("a", torrent).hash)
        assertFalse(Addition.isTorrent("<!doctype html><html><body>Not found</body></html>".toByteArray()))
        // Broken files have no hash, and don't get stuck.
        for (cut in torrent.indices) Addition.Torrent("a", torrent.copyOf(cut)).hash
        assertNull(Addition.Torrent("a", torrent.copyOf(60)).hash)
    }

    @Test fun sendsEachKindTheWayTorBoxWantsIt() = runBlocking {
        val sent = mutableListOf<Pair<String, String>>()
        val box = fake { path, q, ex ->
            when (path) {
                "/torrents/createtorrent" -> { sent += path to ex.requestBody.readBytes().toString(Charsets.ISO_8859_1); ok("""{"hash":"h","torrent_id":7}""") }
                "/webdl/createwebdownload" -> { sent += path to ex.requestBody.readBytes().decodeToString(); ok("""{"hash":"h","webdownload_id":9}""") }
                "/torrents/checkcached" -> if (q["hash"] == hash) ok("""[{"name":"n","hash":"$hash"}]""") else ok("[]")
                "/files/a.torrent" -> 200 to torrent
                else -> 200 to "<html>"
            }
        }
        val t = TorBox(http, box.url) { "secret-token" }
        assertEquals("torrent:7", t.add(Addition.parse("magnet:?xt=urn:btih:$hash")!!))
        assertTrue("magnet:?xt=urn:btih:$hash" in sent.last().second); assertTrue(Regex("allow_zip\"[^f]*false", RegexOption.DOT_MATCHES_ALL).containsMatchIn(sent.last().second))
        assertEquals("torrent:7", t.add(Addition.Torrent("a.torrent", torrent)))
        assertTrue(torrent.toString(Charsets.ISO_8859_1) in sent.last().second)
        assertEquals("torrent:7", t.add(Addition.Web("${box.url}/files/a.torrent"))); assertTrue("4:info" in sent.last().second)
        assertEquals("webdl:9", t.add(Addition.Web("https://shop.example/a.zip"))); assertEquals("link=https%3A%2F%2Fshop.example%2Fa.zip", sent.last().second)
        try { t.add(Addition.Web("${box.url}/gone.torrent")); fail() } catch (e: TorBoxException) { assertEquals("That link doesn't lead to a torrent file.", e.message) }
        assertTrue(t.isReady(Addition.Magnet("magnet:?xt=urn:btih:$hash"))); assertFalse(t.isReady(Addition.Magnet("magnet:?xt=urn:btih:${"b".repeat(40)}")))
        val asked = box.asked.size; assertFalse(t.isReady(Addition.Web("https://x.example"))); assertEquals(asked, box.asked.size)
    }

    private fun item(id: Int, name: String, files: String?, more: String = "") = """{"id":$id,"name":"$name","download_type":"torrent","created_at":"2026-01-0$id"$more,"files":${files ?: "null"}}"""
    private fun song(name: String, id: Int = 0) = """{"id":$id,"name":"$name","size":5}"""

    @Test fun followsWhatWasAddedUntilItsSongsAreHere() = runBlocking {
        val film = item(3, "Film", null, ""","progress":0.5,"download_state":"downloading"""")
        var list = "[$film]"
        val box = fake { path, _, _ -> if (path.endsWith("createtorrent")) { list = "[$film,${item(1, "", null, ""","progress":0,"download_state":"metaDL"""")}]"; ok("""{"torrent_id":1}""") } else ok(list) }
        val dir = Files.createTempDirectory("lib").toFile()
        fun library() = MusicLibrary(dir, TorBox(http, box.url) { "t" }, scope, { null }, { ByteArray(0) }, { it })
        val lib = library(); lib.load(); lib.refresh()
        assertTrue("Films on their way aren't music", lib.state.value.arriving.isEmpty())
        lib.add(Addition.parse("magnet:?xt=urn:btih:$hash&dn=Paper+Boats")!!)
        assertEquals("Paper Boats", lib.state.value.arriving.single().name); assertNull(lib.state.value.arriving.single().progress)
        assertTrue(box.asked.last().contains("bypass_cache=true"))
        list = "[${item(1, "The Meadowlarks - Paper Boats", null, ""","progress":0.4,"download_state":"downloading"""")}]"
        // Closing the app in between doesn't lose track.
        val again = library(); again.load(); assertEquals("Paper Boats", again.state.value.arriving.single().name)
        again.refresh(quiet = true); assertEquals(0.4f, again.state.value.arriving.single().progress)
        list = "[${item(1, "The Meadowlarks - Paper Boats", null, ""","progress":0.4,"download_state":"failed (Aborted)"""")}]"
        again.refresh(quiet = true); assertEquals("TorBox couldn't fetch this", again.state.value.arriving.single().problem)
        list = "[${item(1, "The Meadowlarks - Paper Boats", "[${song("The Meadowlarks - Paper Boats/01 - Rain.flac")}]", ""","cached":true""")}]"
        again.refresh(quiet = true)
        assertTrue(again.state.value.arriving.isEmpty()); assertEquals("Paper Boats", again.state.value.albums.single().title)
        val later = library(); later.load(); assertTrue(later.state.value.arriving.isEmpty())
    }

    @Test fun saysWhenThereIsNoMusicInIt() = runBlocking {
        val box = fake { path, _, _ -> if (path.endsWith("createtorrent")) ok("""{"torrent_id":1}""") else ok("[${item(1, "Film", "[${song("Film/film.mkv")}]", ""","cached":true""")}]") }
        val lib = MusicLibrary(Files.createTempDirectory("lib").toFile(), TorBox(http, box.url) { "t" }, scope, { null }, { ByteArray(0) }, { it })
        lib.load(); lib.add(Addition.Magnet("magnet:?xt=urn:btih:$hash"))
        assertNotNull(lib.state.value.arriving.single().problem)
        lib.dismiss("torrent:1"); assertTrue(lib.state.value.arriving.isEmpty()); lib.refresh(); assertTrue(lib.state.value.arriving.isEmpty())
    }

    @Test fun downloadedSongsStayWhenTorBoxLetsGo() = runBlocking {
        var list = "[${item(1, "Ivy Lane - Night Bus", "[${song("Ivy Lane - Night Bus/01 - Harbour.flac")},${song("Ivy Lane - Night Bus/02 - Rain.flac", 1)}]", ""","cached":true""")}]"
        val box = fake { _, _, _ -> ok(list) }
        var saved = setOf("torrent:1:1")
        val lib = MusicLibrary(Files.createTempDirectory("lib").toFile(), TorBox(http, box.url) { "t" }, scope, { null }, { ByteArray(0) }, { it }, { saved })
        lib.load(); lib.refresh(); assertEquals(2, lib.state.value.songs.size)
        list = "[]"; lib.refresh()
        assertEquals(setOf("torrent:1:1"), lib.state.value.songs.keys); assertEquals("Night Bus", lib.state.value.albums.single().title)
        saved = emptySet(); lib.refresh(); assertTrue(lib.state.value.albums.isEmpty())
    }

    @Test fun coversAreLookedUpWhenThereAreNone() = runBlocking {
        val box = fake { _, _, _ ->
            ok("[${item(1, "Ivy Lane - Night Bus", "[${song("Ivy Lane - Night Bus/01 - Harbour.flac")}]", ""","cached":true""")},${item(2, "Moss - Tide.mp3", "[${song("Moss - Tide.mp3")}]", ""","cached":true""")},${item(4, "Saltwind - Glass.mp3", "[${song("Saltwind - Glass.mp3")}]", ""","cached":true""")}]")
        }
        val asked = mutableListOf<String>()
        var offline = true
        val dir = Files.createTempDirectory("lib").toFile()
        fun library() = MusicLibrary(dir, TorBox(http, box.url) { "t" }, scope, { ReadTags(app.materialbox.music.data.Tags(), if (it.title == "Tide") byteArrayOf(7) else null) }, { ByteArray(0) }, { it }) { artist, title, single ->
            asked += "$artist/$title/$single"
            if (offline) throw java.io.IOException("offline") else if (title == "Night Bus" && !single) byteArrayOf(9) else null
        }
        val lib = library(); lib.load(); lib.refresh()
        val album = lib.state.value.albums.first { it.title == "Night Bus" }
        val singles = lib.state.value.albums.first { it.id == MusicParser.LOOSE }
        assertNull(lib.cover(album)); offline = false
        assertNull("Just tried", lib.cover(album)); assertEquals(1, asked.size)
        lib.forgetMissingCovers()
        assertArrayEquals(byteArrayOf(9), lib.cover(album)!!.readBytes()); assertEquals("Ivy Lane/Night Bus/false", asked.last())
        // Each single has its own cover: one from inside the file, one nowhere to be found.
        assertArrayEquals(byteArrayOf(7), lib.cover(singles.songs.first { it.title == "Tide" })!!.readBytes())
        val glass = singles.songs.first { it.title == "Glass" }
        assertNull(lib.cover(glass)); assertEquals("Saltwind/Glass/true", asked.last())
        val n = asked.size
        val again = library(); again.load(); assertNull(again.cover(glass)); assertEquals("Not looked for on every start", n, asked.size)
    }

    @Test fun onlyTakesTheRightCover() = runBlocking {
        val box = fake { path, q, _ ->
            fun album(title: String, artist: String, pic: String) = """{"title":"$title","md5_image":"${if (pic == "none") "" else "m"}","cover_xl":"${box!!.url}/pic/$pic","artist":{"name":"$artist"}}"""
            when {
                path.startsWith("/pic/") -> 200 to path.substringAfterLast('/').toByteArray()
                "busy" in q["q"].orEmpty() -> 200 to """{"error":{"code":4,"message":"Quota limit exceeded"}}"""
                path == "/search" -> 200 to """{"data":[{"title":"Tide","artist":{"name":"Moss"},"album":{"md5_image":"m","cover_xl":"${box!!.url}/pic/single"}}]}"""
                else -> 200 to """{"data":[${album("Paper Boats Live", "The Meadowlarks", "live")},${album("Paper Boats", "Someone Else", "other")},${album("Paper Boats", "Meadowlarks", "none")},${album("Paper Boats (Deluxe Edition)", "The Meadowlarks", "right")}]}"""
            }
        }
        val search = CoverSearch(http, box.url)
        assertEquals("right", search.find("The Meadowlarks", "Paper Boats (2011 Remaster)", false)!!.decodeToString())
        assertEquals("single", search.find("Moss", "Tide", true)!!.decodeToString())
        assertNull(search.find("Nobody", "Paper Boats", false))
        try { search.find("busy", "x", false); fail() } catch (_: java.io.IOException) {}
        assertEquals("Paper Boats", CoverSearch.core("Paper Boats - 2011 Remaster")); assertEquals("Boats (Live)", CoverSearch.core("Boats (Live)")); assertEquals("beyonce", CoverSearch.plain("Beyoncé"))
    }

    @Test fun sortsAlbums() {
        fun album(title: String, artist: String?, year: Int?, at: String) = Album("$title$at", title, artist, year, emptyList<Song>(), null, at)
        val all = listOf(album("Zoo", "The Ants", 2001, "2026-01-01"), album("The Bay", "Moss", null, "2026-03-01"), album("Éclair", null, 2020, "2026-02-01"))
        assertEquals(listOf("The Bay", "Éclair", "Zoo"), all.inOrder(Order.TITLE).map { it.title })
        assertEquals(listOf("Zoo", "The Bay", "Éclair"), all.inOrder(Order.ARTIST).map { it.title })
        assertEquals(listOf("Éclair", "Zoo", "The Bay"), all.inOrder(Order.NEWEST).map { it.title })
        assertEquals(listOf("The Bay", "Éclair", "Zoo"), all.inOrder(Order.ADDED).map { it.title })
    }
}
