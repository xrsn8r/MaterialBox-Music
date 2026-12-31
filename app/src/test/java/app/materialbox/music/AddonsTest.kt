package app.materialbox.music

import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.AddonException
import app.materialbox.music.data.Addons
import app.materialbox.music.data.Quality
import com.sun.net.httpserver.HttpExchange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class AddonsTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val dir = Files.createTempDirectory("addons").toFile()
    private var box: FakeTorBox? = null
    @After fun stop() { box?.close(); scope.cancel() }

    private fun serve(answer: FakeTorBox.(String, Map<String, String>, HttpExchange) -> Pair<Int, Any>) = FakeTorBox(answer).also { box = it }.url
    private fun addons(now: () -> Long = System::currentTimeMillis) = Addons(OkHttpClient(), dir, scope, now = now)
    private fun said(block: suspend () -> Unit): String = runBlocking { try { block(); "" } catch (e: AddonException) { assertFalse("Never shows the key", "s3cret" in e.stackTraceToString()); e.message!! } }

    private val manifest = """{"id":"a.b","name":"Open Shelf","version":"1","description":"Free music","resources":["search","stream","catalog"],"types":["track","album"]}"""

    @Test fun takesAManifestLinkAndKeepsIt() = runBlocking {
        val url = serve { path, q, _ -> if (path == "/s3cret/manifest.json" && q["k"] == "1") 200 to manifest else 404 to "" }
        val a = addons(); a.load()
        val added = a.install("  $url/s3cret/manifest.json?k=1 ")
        assertEquals("Open Shelf", added.name); assertEquals("127.0.0.1", added.host); assertTrue(added.browsable)
        a.install("$url/s3cret/?k=1"); a.install("$url/s3cret?k=1"); assertEquals("The same one, however it's written", 1, a.installed.value.size)
        val again = addons(); again.load(); assertEquals(added, again.installed.value.single())
        again.remove(added.key); val later = addons(); later.load(); assertTrue(later.installed.value.isEmpty())
    }

    @Test fun saysWhatIsWrongWithALink() {
        val url = serve { path, _, _ ->
            when (path) {
                "/video/manifest.json" -> 200 to """{"name":"Films","types":["movie"],"resources":["stream"]}"""
                "/plugin/manifest.json" -> 200 to """{"name":"P","main":"index.js","resources":["search","stream"]}"""
                "/lyrics/manifest.json" -> 200 to """{"name":"Words","resources":["lyrics"]}"""
                "/page/manifest.json" -> 200 to "<html>"
                "/s3cret/manifest.json" -> 500 to ""
                else -> 404 to ""
            }
        }
        val a = addons()
        assertTrue("MaterialBox" in said { a.install("$url/video/manifest.json") })
        assertTrue("plugin" in said { a.install("$url/plugin/manifest.json") }); assertTrue("plugin" in said { a.install("https://x.example/plugins.json") })
        assertEquals("\"Words\" doesn't offer music to play.", said { a.install("$url/lyrics/manifest.json") })
        assertEquals("There's no addon at that link.", said { a.install("$url/page/manifest.json") })
        assertTrue("error 500" in said { a.install("$url/s3cret/manifest.json") })
        assertEquals("Addon links have to start with https.", said { a.install("http://addon.example/manifest.json") })
        assertEquals("That doesn't look like a link.", said { a.install("not a link") })
        assertTrue(a.installed.value.isEmpty())
    }

    @Test fun readsSearchesAndAlbums() = runBlocking {
        val url = serve { path, q, ex ->
            when {
                path.endsWith("manifest.json") -> 200 to manifest
                path == "/search" -> { assertEquals("paper & boats", q["q"]); 200 to """{"tracks":[{"id":"a/1?x","title":"Rain","artist":"The Meadowlarks","album":"Paper Boats","duration":240,"artworkURL":"https://i.example/1.jpg","format":"flac"},{"title":"no id"},{"id":7,"name":"Number","image":"file:///data/secret"}],
                    "albums":[{"id":"al 1","name":"Paper Boats","artist":"The Meadowlarks","year":"1997","image":"https://i.example/2.jpg"}],"playlists":[{"id":"p","title":"Mix"}],"artists":[]}""" }
                ex.requestURI.rawPath == "/album/al%201" -> 200 to """{"id":"al 1","title":"Paper Boats","artist":"The Meadowlarks","tracks":[{"id":"t1","title":"Rain"},{"id":"t2","title":"Coat","artist":"Guest"}]}"""
                else -> 404 to ""
            }
        }
        val a = addons(); val shelf = a.install("$url/manifest.json")
        val page = a.search(shelf, "paper & boats")
        assertEquals(listOf("Rain", "Number"), page.songs.map { it.title })
        val rain = page.songs[0]
        assertEquals(240_000L, rain.durationMs); assertEquals("FLAC", rain.format); assertEquals("https://i.example/1.jpg", rain.coverUrl); assertTrue(rain.fromAddon)
        assertNull("Only pictures from the web", page.songs[1].coverUrl)
        assertEquals(listOf("album" to "Paper Boats", "playlist" to "Mix"), page.albums.map { it.kind to it.title }); assertEquals(1997, page.albums[0].year)
        val album = a.album(page.albums[0])
        assertEquals(listOf("Rain", "Coat"), album.songs.map { it.title }); assertEquals(listOf(1, 2), album.songs.map { it.track })
        assertEquals("https://i.example/2.jpg", album.songs[0].coverUrl); assertEquals(1997, album.year); assertTrue(album.fromAddon)
        assertTrue("doesn't have this" in said { a.album(AddonAlbum(shelf.key, "album", "gone", "x", null, null, null)) })
    }

    @Test fun asksForStreamsAndReusesThem() = runBlocking {
        var now = 1_800_000_000_000L; var asked = 0; var answer = """{"url":"https://cdn.example/a.flac","expiresAt":1800000600,"headers":{"Referer":"https://x.example/","Bad\nName":"x"}}"""
        val url = serve { path, _, ex -> if (path.endsWith("manifest.json")) 200 to manifest else if (path == "/search") 200 to """{"tracks":[{"id":"a/1?x","title":"Rain"},{"id":"d","title":"Direct","streamURL":"https://cdn.example/d.mp3"}]}""" else { assertEquals("/stream/a%2F1%3Fx", ex.requestURI.rawPath); asked++; 200 to answer } }
        val a = addons { now }; val shelf = a.install("$url/manifest.json")
        val (rain, direct) = a.search(shelf, "x").songs
        assertEquals("https://cdn.example/a.flac", a.stream(rain.id).url); assertEquals(mapOf("Referer" to "https://x.example/"), a.stream(rain.id).headers); assertEquals(1, asked)
        now += 9 * 60_000 + 1; a.stream(rain.id); assertEquals("Asked again shortly before it ends", 2, asked)
        a.stream(rain.id, fresh = true); assertEquals(3, asked)
        a.remember(listOf(direct)); assertEquals("https://cdn.example/d.mp3", a.stream(direct.id).url); assertEquals(3, asked)
        answer = """{"url":"https://cdn.example/a.mp4","decryptionKey":"00"}"""; assertEquals("This song is copy-protected.", said { a.stream(rain.id, true) })
        answer = """{"url":null}"""; assertTrue("doesn't have this song" in said { a.stream(rain.id, true) })
        a.remove(shelf.key); assertEquals("The addon this came from was removed.", said { a.stream(rain.id) })
    }

    @Test fun anAddonThatIsOffIsLeftAlone() = runBlocking {
        var now = 1_800_000_000_000L; var asked = 0
        val url = serve { path, _, _ -> asked++; 200 to if (path.endsWith("manifest.json")) manifest else if (path == "/catalog") """{"tracks":[{"id":"1","title":"Rain"}]}""" else """{"url":"https://cdn.example/a.mp3"}""" }
        val a = addons { now }; val shelf = a.install("$url/manifest.json")
        val page = a.browse(shelf)
        a.stream(page.songs[0].id); val before = asked
        a.turn(shelf.key, false)
        assertEquals("\"Open Shelf\" is turned off in Settings.", said { a.stream(page.songs[0].id) }); assertEquals(before, asked)
        val again = addons { now }; again.load(); assertFalse("Stays off after a restart", again.installed.value.single().on)
        again.turn(shelf.key, true); assertEquals("https://cdn.example/a.mp3", again.stream(page.songs[0].id).url)
    }

    @Test fun keepsYourOrder() = runBlocking {
        val url = serve { path, _, _ -> if (path.endsWith("manifest.json")) 200 to manifest.replace("Open Shelf", path.split('/')[1]) else 200 to """{"tracks":[{"id":"1","title":"Rain","artist":"Moss","duration":200}]}""" }
        val a = addons(); val (one, two, three) = listOf("one", "two", "three").map { a.install("$url/$it/manifest.json") }
        fun Addons.names() = installed.value.map { it.name }
        assertTrue("Nothing to sync until it's changed", a.installed.value.all { it.place == null })
        a.move(three.key, 0); assertEquals(listOf("three", "one", "two"), a.names())
        a.move(one.key, 9); a.turn(two.key, true); a.install("$url/two/manifest.json"); assertEquals("Turning or updating one leaves it where it is", listOf("three", "two", "one"), a.names())
        val again = addons(); again.load(); assertEquals(listOf("three", "two", "one"), again.names())

        // When a song can't play, the others are tried in that order.
        val rain = a.search(one, "rain").songs.single(); a.remember(listOf(rain))
        assertEquals(listOf(three.key, two.key), a.others(rain.id).map(Addons::addonOf))

        // Another device: it takes over the order, and one with an older version of the app doesn't undo it.
        val phone = Addons(OkHttpClient(), java.io.File(dir, "phone"), scope); listOf("one", "two", "three").forEach { phone.install("$url/$it/manifest.json") }
        phone.merge(a.installed.value, emptySet()); assertEquals(listOf("three", "two", "one"), phone.names())
        phone.merge(listOf(three.copy(on = false, place = null)), emptySet()); assertEquals(listOf("three", "two", "one"), phone.names()); assertFalse(phone.installed.value[0].on)
        phone.install("$url/four/manifest.json"); assertEquals("A new one goes last", "four", phone.names().last()); assertEquals(3, phone.installed.value.last().place)
    }

    /** One that takes for ever isn't waited for when another has the song, but it gets its time when nobody has. */
    @Test fun aSlowAddonDoesNotHoldUpTheSong() = runBlocking {
        var lamp = true; var waits = 0
        val url = serve { path, _, _ -> when {
            path.endsWith("manifest.json") -> 200 to manifest.replace("Open Shelf", path.split('/')[1])
            path.startsWith("/slow/stream") -> { waits++; Thread.sleep(1_500); 200 to """{"url":"https://cdn.example/slow"}""" }
            path.startsWith("/lamp/stream") -> 200 to """{"url":"https://cdn.example/lamp"}"""
            path.startsWith("/lamp") && !lamp -> 200 to """{"tracks":[]}"""
            else -> 200 to """{"tracks":[{"id":"1","title":"Rain","artist":"Moss"},{"id":"2","title":"Rain (Live)","artist":"Moss"}]}"""
        } }
        val a = Addons(OkHttpClient(), java.io.File(dir, "slow"), scope, hasteMs = 400)
        val slow = a.install("$url/slow/manifest.json"); a.install("$url/lamp/manifest.json")
        val rain = a.search(slow, "rain").songs.first(); a.remember(listOf(rain))
        fun play(fails: Set<String> = emptySet()) = a.play(rain.id, Quality.LOSSLESS, false, null, { null }) { _, all -> all.first().url.also { if (it in fails) throw java.io.IOException("no") } }
        assertEquals("https://cdn.example/lamp", play()); assertEquals(1, waits)
        a.setStandIn(rain.id, null); lamp = false
        assertEquals("https://cdn.example/slow", play())
        // One that was given up on isn't played again as long as there's another.
        lamp = true; assertTrue(a.giveUpOn(rain.id)); assertFalse(a.giveUpOn(rain.id))
        assertEquals("https://cdn.example/lamp", play()); assertTrue(a.giveUpOn(rain.id))
        // The song isn't asked for any more.
        a.setStandIn(rain.id, null); var tried = 0
        assertTrue(runCatching { a.play(rain.id, Quality.LOSSLESS, false, null, { null }) { _, _ -> tried++; throw java.io.InterruptedIOException("interrupted") } }.exceptionOrNull() is java.io.InterruptedIOException); assertTrue("$tried", tried <= 1)
    }

    @Test fun rememberedSongsSurviveARestart() = runBlocking {
        val url = serve { path, _, _ -> 200 to if (path.endsWith("manifest.json")) manifest else """{"tracks":[{"id":"1","title":"Rain"}]}""" }
        val a = addons(); val song = a.search(a.install("$url/manifest.json"), "x").songs.single()
        a.remember(listOf(song))
        val end = System.currentTimeMillis() + 5_000; while (!java.io.File(dir, "addon-songs.json").exists()) { assertTrue(System.currentTimeMillis() < end); Thread.sleep(10) }
        val again = addons(); again.load(); assertEquals(song, again.songs.value[song.id])
    }
}
