package app.materialbox.music

import android.content.ComponentName
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionToken
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import app.materialbox.common.CarCallback
import app.materialbox.common.CarId
import app.materialbox.music.player.CarMusic
import app.materialbox.music.player.PlaybackService
import com.google.common.util.concurrent.ListenableFuture
import java.time.Duration
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Browsing, searching and playing the way a car does it, through the background service. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = CarTest.App::class)
class CarTest {
    class App : MusicApp() {
        lateinit var url: String
        override val container by lazy { AppContainer(this, Services(url, url, url, "$url/unison", "$url/sign"), connectPlayer = false) }
    }

    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()
    private val flac = javaClass.getResource("/tagged.flac")!!.readBytes()
    private lateinit var box: FakeTorBox
    private val controller = Robolectric.buildService(PlaybackService::class.java)
    private val app get() = RuntimeEnvironment.getApplication() as App
    private val container get() = app.container
    private lateinit var browser: MediaBrowser

    @Before fun start() {
        box = FakeTorBox { path, q, _ ->
            fun album(id: Int, name: String) = """{"id":$id,"name":"$name","download_type":"torrent","created_at":"202$id","cached":true,"files":[{"id":0,"name":"$name/01 - First $id.flac","size":${flac.size}},{"id":1,"name":"$name/02 - Second $id.flac","size":${flac.size}}]}"""
            when {
                path.endsWith("/mylist") -> ok("[${album(1, "Ivy Lane - Night Bus")},${album(2, "Moss - Low Tide")}]")
                path == "/shelf/manifest.json" -> 200 to """{"name":"Open Shelf","resources":["search","stream"]}"""
                path == "/shelf/search" -> 200 to """{"tracks":[{"id":"1","title":"Borrowed","artist":"Guest"}]}"""
                path.endsWith("/requestdl") -> ok("\"${box.url}/cdn/${q["file_id"]}\"")
                path.startsWith("/cdn/") -> 200 to flac
                else -> no(404, "NOT_FOUND")
            }
        }
        app.url = box.url
        val service = controller.create().get(); val name = ComponentName(app, PlaybackService::class.java)
        shadowOf(app).setComponentNameAndServiceForBindService(name, service.onBind(Intent(MediaLibraryService.SERVICE_INTERFACE)))
        shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(Intent(OLD).setComponent(name), name, service.onBind(Intent(OLD)))
        until("ready") { container.starting.isCompleted }
        container.scope.launch { container.signIn("tok") }
        until("library") { container.library.state.value.albums.size == 2 }
        browser = wait(MediaBrowser.Builder(app, SessionToken(app, name)).buildAsync())
    }
    @After fun stop() { browser.release(); controller.destroy(); container.scope.cancel(); box.close() }

    private fun until(what: String, done: () -> Boolean) { val end = System.currentTimeMillis() + 20_000; while (!done()) { assertTrue("$what: ${container.own.now.value} ${container.playbackError.value}", System.currentTimeMillis() < end); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(3) } }
    private fun <T> wait(f: ListenableFuture<T>): T { until("an answer") { f.isDone }; return f.get() }
    private fun open(id: String): List<MediaItem> = wait(browser.getChildren(id, 0, Int.MAX_VALUE, null)).value!!
    private fun open(id: CarId) = open(id.toString())
    private val MediaItem.title get() = mediaMetadata.title.toString()
    private fun tap(item: MediaItem) { browser.setMediaItem(item); browser.prepare(); browser.play() }
    private val now get() = container.own.now.value

    @Test fun browsesAndPlays() {
        val tabs = open(wait(browser.getLibraryRoot(null)).value!!.mediaId)
        assertEquals(listOf("Home", "Albums", "Artists", "Playlists"), tabs.map { it.title }); assertTrue(tabs.all { it.mediaMetadata.isBrowsable == true && it.mediaMetadata.artworkUri != null })
        val albums = open(tabs[1].mediaId); assertEquals(listOf("Low Tide", "Night Bus"), albums.map { it.title })
        val songs = open(albums[1].mediaId); assertEquals(3, songs.size); assertEquals("Shuffle", songs[0].title); assertTrue(songs.all { it.mediaMetadata.isPlayable == true })
        // The song that's tapped begins, and its album goes on around it.
        tap(songs[2]); until("plays") { now.playing && now.index == 1 }
        assertEquals(listOf("torrent:1:0", "torrent:1:1"), now.queue); assertTrue(!now.shuffle)
        tap(songs[0]); until("shuffled") { now.playing && now.shuffle && now.queue.size == 2 }
        val artist = open(open(tabs[2].mediaId).first { it.title == "Moss" }.mediaId); assertEquals(listOf("Shuffle", "Low Tide"), artist.map { it.title })
        // Home plays at once, and knows what was played.
        until("remembered") { container.settings.prefs.value?.recent?.isNotEmpty() == true }
        val home = open(tabs[0].mediaId); val first = home.first()
        assertEquals("album", CarId.parse(first.mediaId)!!.kind); assertTrue(first.title.startsWith("Night Bus")); assertEquals("Jump back in", first.mediaMetadata.extras!!.getString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE)); assertTrue(home.all { it.mediaMetadata.isPlayable == true })
        // Nothing here any more.
        assertTrue(wait(browser.getChildren(CarId("album", "gone").toString(), 0, 10, null)).resultCode != LibraryResult.RESULT_SUCCESS)
    }

    @Test fun likedSongsAndTheStar() {
        assertTrue(open(CarId("lists")).none { it.title == "Liked Songs" })
        container.liked.toggle(container.song("torrent:2:1")!!)
        val liked = open(CarId("lists")).first { it.title == "Liked Songs" }; assertEquals("1 song", liked.mediaMetadata.subtitle.toString())
        tap(open(liked.mediaId).last()); until("plays") { now.playing && now.queue == listOf("torrent:2:1") }
        fun star() = browser.mediaButtonPreferences.first { "Liked" in it.displayName }
        until("a filled star") { star().displayName == "Remove from Liked Songs" }
        wait(browser.sendCustomCommand(star().sessionCommand!!, Bundle.EMPTY)); until("no star") { container.liked.songs.value.isEmpty() && star().displayName == "Add to Liked Songs" }
    }

    @Test fun findsByTextAndByVoice() {
        container.scope.launch { container.addons.install("${box.url}/shelf/manifest.json") }; until("addon") { container.addons.installed.value.isNotEmpty() }
        wait(browser.search("second", null)); val found = wait(browser.getSearchResult("second", 0, 50, null)).value!!
        assertTrue("${found.map { it.title }}", found.map { it.mediaMetadata.extras!!.getString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE) }.containsAll(listOf("Songs", "From your addons")))
        fun say(words: String) { browser.setMediaItem(MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery(words).build()).build()); browser.prepare(); browser.play() }
        say("the album Low Tide by Moss"); until("the album") { now.playing && now.queue == listOf("torrent:2:0", "torrent:2:1") && !now.shuffle }
        say("Ivy Lane"); until("the artist") { now.playing && now.shuffle && now.queue.all { it.startsWith("torrent:1:") } }
        say("Borrowed"); until("from an addon") { now.queue.singleOrNull()?.let(container::song)?.title == "Borrowed" }
        say(""); until("just something") { now.queue.isNotEmpty() }
    }

    @Test fun coversAreForThoseWhoWereShownThem() {
        val cover = open(CarId("albums")).first().mediaMetadata.artworkUri!!
        fun read(uri: Uri): ByteArray? { var out: ByteArray? = null; var over = false; Thread { out = runCatching { app.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }.getOrNull(); over = true }.start(); until("read") { over }; return out }
        val picture = read(cover); assertNotNull(picture); assertNotNull(BitmapFactory.decodeByteArray(picture, 0, picture!!.size))
        assertEquals(null, read(Uri.Builder().scheme("content").authority(cover.authority).appendPath("guess").appendPath(cover.lastPathSegment).build()))
        // Another app may control the player, but not look around.
        val stranger = MediaSession.ControllerInfo.createTestOnlyControllerInfo("com.example.other", 1, 99_999, 8, 8, false, Bundle.EMPTY, true)
        val session = controller.get().onGetSession(stranger) as MediaLibraryService.MediaLibrarySession; val asks = CarCallback(container.scope, CarMusic(app, container))
        assertEquals(LibraryResult.RESULT_ERROR_PERMISSION_DENIED, wait(asks.onGetLibraryRoot(session, stranger, null)).resultCode)
        assertEquals(LibraryResult.RESULT_ERROR_PERMISSION_DENIED, wait(asks.onGetChildren(session, stranger, CarId("albums").toString(), 0, 9, null)).resultCode)
        val auto = MediaSession.ControllerInfo.createTestOnlyControllerInfo("com.google.android.projection.gearhead", 1, 99_998, 8, 8, false, Bundle.EMPTY, true)
        assertEquals(LibraryResult.RESULT_SUCCESS, wait(asks.onGetLibraryRoot(session, auto, null)).resultCode)
    }

    /** Android Auto still speaks Android's older language. */
    @Test fun theOldWayWorksToo() {
        var up = false; lateinit var old: android.media.browse.MediaBrowser
        old = android.media.browse.MediaBrowser(app, ComponentName(app, PlaybackService::class.java), object : android.media.browse.MediaBrowser.ConnectionCallback() { override fun onConnected() { up = true } }, null)
        old.connect(); until("connected") { up }
        fun list(id: String): List<android.media.browse.MediaBrowser.MediaItem> { var got: List<android.media.browse.MediaBrowser.MediaItem>? = null; old.subscribe(id, object : android.media.browse.MediaBrowser.SubscriptionCallback() { override fun onChildrenLoaded(p: String, c: MutableList<android.media.browse.MediaBrowser.MediaItem>) { got = c } }); until("list") { got != null }; return got!! }
        val tabs = list(old.root); assertEquals(4, tabs.size); assertTrue(old.extras!!.getBoolean("android.media.browse.SEARCH_SUPPORTED"))
        val album = list(tabs[1].mediaId!!).last(); assertEquals("Night Bus", album.description.title.toString()); assertEquals("content", album.description.iconUri!!.scheme)
        // Its remote control isn't simulated here, so playing goes the new way.
        tap(MediaItem.Builder().setMediaId(list(album.mediaId!!).last().mediaId!!).build()); until("plays") { now.playing && now.queue.size == 2 && now.index == 1 }
        old.disconnect()
    }

    private companion object { const val OLD = "android.media.browse.MediaBrowserService" }
}
