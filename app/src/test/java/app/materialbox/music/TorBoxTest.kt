package app.materialbox.music

import app.materialbox.music.data.Download
import app.materialbox.music.data.FileRef
import app.materialbox.music.data.MusicLibrary
import app.materialbox.music.data.ReadTags
import app.materialbox.music.data.RemoteFile
import app.materialbox.music.data.Tags
import app.materialbox.music.data.TorBox
import app.materialbox.music.data.TorBoxException
import app.materialbox.music.player.Links
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files

class TorBoxTest {
    private val http = OkHttpClient()
    private var box: FakeTorBox? = null
    @After fun stop() { box?.close() }

    private fun torbox(token: String? = "secret-token", answer: FakeTorBox.(String, Map<String, String>, com.sun.net.httpserver.HttpExchange) -> Pair<Int, Any>) =
        FakeTorBox(answer).also { box = it }.let { TorBox(http, it.url) { token } }

    @Test fun signsInWithACode() = runBlocking {
        var polls = 0
        val t = torbox(null) { path, _, ex ->
            when (path) {
                "/user/auth/device/start" -> ok("""{"device_code":"dev-1","code":"123456","interval":5,"expires_in":600,"verification_url":"https://torbox.app/x","verification_url_complete":"https://torbox.app/x?code=123456"}""")
                else -> { assertTrue("dev-1" in ex.requestBody.readBytes().decodeToString()); if (polls++ == 0) no(400, "DEVICE_CODE_NOT_USED") else ok("""{"access_token":"tok","token_type":"bearer"}""") }
            }
        }
        val code = t.startSignIn()
        assertEquals("123456", code.code); assertEquals("https://torbox.app/x?code=123456", code.page)
        assertNull(t.finishSignIn(code))
        assertEquals("tok", t.finishSignIn(code))
    }

    @Test fun aUsedCodeIsAnError() = runBlocking {
        val t = torbox(null) { path, _, _ -> if (path.endsWith("start")) ok("""{"device_code":"d","code":"1","verification_url":"u"}""") else no(400, "DEVICE_CODE_USED", "Start again.") }
        try { t.finishSignIn(t.startSignIn()); fail() } catch (e: TorBoxException) { assertEquals("Start again.", e.message) }
    }

    @Test fun readsEveryPageAndSkipsUnfinishedOnes() = runBlocking {
        fun item(id: Int, type: String, more: String) = """{"id":$id,"name":"n$id","download_type":"$type","created_at":"2026-01-01",$more}"""
        val file = """[{"id":0,"name":"n/a.flac","size":5,"short_name":"a.flac"}]"""
        val t = torbox { _, q, ex ->
            assertEquals("Bearer secret-token", ex.requestHeaders.getFirst("Authorization")); assertEquals("true", q["files"])
            if (q["offset"] == "0") ok("[" + (1..1000).joinToString(",") { item(it, "torrent", """"cached":true,"files":$file""") } + "]")
            else ok("[${item(1, "usenet", """"progress":1,"files":$file""")},${item(2, "webdl", """"progress":0.4,"cached":false,"files":$file""")},${item(3, "webdl", """"cached":true,"files":null""")}]")
        }
        val all = t.downloads()
        assertEquals(1001, all.size)
        assertEquals(RemoteFile(0, "n/a.flac", 5), all.last().files.single()); assertEquals("usenet", all.last().type)
    }

    @Test fun asksForLinksByKindAndReusesThem() {
        val t = torbox { path, q, _ -> ok("\"https://cdn.example/$path/${q["torrent_id"] ?: q["usenet_id"] ?: q["web_id"]}/${q["file_id"]}\"") }
        var now = 0L
        val links = Links(t) { now }
        assertEquals("https://cdn.example//torrents/requestdl/7/2", links.get(FileRef("torrent", 7, 2)))
        assertEquals("https://cdn.example//usenet/requestdl/7/2", links.get(FileRef("usenet", 7, 2)))
        assertEquals("https://cdn.example//webdl/requestdl/7/2", links.get(FileRef("webdl", 7, 2)))
        links.get(FileRef("torrent", 7, 2)); assertEquals(3, box!!.asked.size)
        now = 3 * 3_600_000L
        links.get(FileRef("torrent", 7, 2)); assertEquals(4, box!!.asked.size)
    }

    @Test fun errorsNeverShowTheToken() {
        val t = torbox { _, _, _ -> 502 to "<html>" }
        fun message(block: () -> Unit): String = try { block(); "" } catch (e: Exception) { e.stackTraceToString() }
        val bad = message { t.link(FileRef("torrent", 1, 1)) }
        assertTrue(bad, "error 502" in bad); assertFalse("secret-token" in bad)
        box!!.close()
        val gone = message { t.link(FileRef("torrent", 1, 1)) }
        assertTrue(gone, "Can't reach TorBox" in gone); assertFalse("secret-token" in gone)
    }

    @Test fun libraryKeepsWhatItLearned() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default)
        val dir = Files.createTempDirectory("lib").toFile()
        val t = torbox { _, _, _ ->
            ok("""[{"id":1,"name":"Ivy Lane - Night Bus","download_type":"torrent","created_at":"2026-01-01","cached":true,"files":[
                {"id":0,"name":"Ivy Lane - Night Bus/01 - Harbour.flac","size":5},{"id":1,"name":"Ivy Lane - Night Bus/cover.jpg","size":5},{"id":2,"name":"Ivy Lane - Night Bus/notes.pdf","size":5}]},
                {"id":2,"name":"Film","download_type":"torrent","cached":true,"files":[{"id":0,"name":"Film/film.mkv","size":5}]}]""")
        }
        var fetched = 0
        fun library() = MusicLibrary(dir, t, scope, { ReadTags(Tags("Harbour (Live)", durationMs = 1000), null) }, { fetched++; byteArrayOf(1, 2, 3) }, { it })
        val first = library(); first.load(); assertFalse(first.state.value.loaded)
        first.refresh()
        val album = first.state.value.albums.single()
        assertEquals("Night Bus", album.title)
        assertArrayEquals(byteArrayOf(1, 2, 3), first.cover(album, deep = true)!!.readBytes())
        first.cover(album, deep = true); assertEquals(1, fetched)
        first.learn("torrent:1:0", ReadTags(Tags("Harbour (Live)", durationMs = 1000), null))
        assertEquals("Harbour (Live)", first.state.value.songs["torrent:1:0"]!!.title)
        kotlinx.coroutines.delay(2_600)
        val again = library(); again.load()
        assertEquals("Harbour (Live)", again.state.value.albums.single().songs.single().title)
        again.clear(); assertTrue(again.state.value.albums.isEmpty())
        val empty = library(); empty.load(); assertFalse(empty.state.value.loaded)
        scope.cancel()
    }

    @Test fun aFailedRefreshKeepsTheLibrary() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default)
        var broken = false
        val t = torbox { _, _, _ -> if (broken) no(429, "RATE_LIMIT_EXCEEDED") else ok("""[{"id":1,"name":"A - B","download_type":"torrent","cached":true,"files":[{"id":0,"name":"A - B/01 - x.mp3","size":5}]}]""") }
        val lib = MusicLibrary(Files.createTempDirectory("lib").toFile(), t, scope, { null }, { ByteArray(0) }, { null })
        lib.load(); lib.refresh(); broken = true; lib.refresh()
        assertEquals(1, lib.state.value.albums.size); assertEquals("TorBox is getting too many requests. Try again in a minute.", lib.state.value.error); assertFalse(lib.state.value.refreshing)
        scope.cancel()
    }

    @Test fun songIdsSurviveBeingWritten() {
        assertEquals(FileRef("usenet", 812, 3), FileRef.parse(FileRef("usenet", 812, 3).toString()))
        assertNull(FileRef.parse("nonsense")); assertNull(FileRef.parse("torrent:x:1"))
        assertEquals(Download("torrent", 1, "a"), Download("torrent", 1, "a", "", emptyList()))
    }
}
