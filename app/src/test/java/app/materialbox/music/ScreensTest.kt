package app.materialbox.music

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import app.materialbox.music.data.SignInCode
import app.materialbox.music.data.ThemeMode
import app.materialbox.music.player.NowPlaying
import app.materialbox.music.ui.Actions
import app.materialbox.music.ui.AppRoot
import app.materialbox.music.ui.LocalAppContainer
import app.materialbox.music.ui.LocalSheetBackdrop
import app.materialbox.music.ui.MusicTheme
import app.materialbox.music.ui.NowPlayingPage
import app.materialbox.music.ui.SheetBackdrop
import app.materialbox.music.ui.SignInPage
import app.materialbox.music.ui.rememberPlayerSheet
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class ScreensTest {
    @get:Rule val compose = createComposeRule()

    private val names = listOf("Ivy Lane - Night Bus (2003) [FLAC]", "The Meadowlarks - Paper Boats (2019) [FLAC]", "Moss & Ferry - Low Tide (2021)", "Saltwind - Glass Hours (2015) [320]", "Orchard Radio - Third Floor (2024) [FLAC]", "Ivy Lane - Small Weather (2008) [FLAC]", "Quiet Machines - Untitled (2012)")
    private val tracks = listOf("Harbour", "Rain on the Depot", "Last Stop", "Yellow Coat", "Transfer", "Window Seat", "Night Bus", "Morning, Somewhere", "The Long Way Home")
    private val flac = javaClass.getResource("/tagged.flac")!!.readBytes()

    private val torbox = FakeTorBox { path, q, _ ->
        when {
            path.endsWith("/mylist") -> ok(names.withIndex().joinToString(",", "[", "]") { (i, n) ->
                val songs = tracks.mapIndexed { t, s -> """{"id":$t,"name":"$n/0${t + 1} - $s.flac","size":${flac.size}}""" }
                """{"id":${i + 1},"name":"$n","download_type":"torrent","created_at":"2026-01-0${9 - i}","cached":true,"files":[${(songs + if (art(i) != null) listOf("""{"id":50,"name":"$n/cover.jpg","size":9000}""") else emptyList()).joinToString(",")}]}"""
            } )
            path == "/shelf/manifest.json" -> 200 to """{"name":"Open Shelf","resources":["search","stream","catalog"]}"""
            path == "/other/manifest.json" -> 200 to """{"name":"Second Shelf","resources":["search","stream"]}"""
            path == "/shelf/catalog" || path == "/shelf/search" -> 200 to """{"tracks":[${tracks.take(6).mapIndexed { i, t -> """{"id":"$i","title":"$t","artist":"Wren Hollow","duration":${200 + i},"artworkURL":"${self()}/cdn/${i % 4 + 2}/50"}""" }.joinToString(",")}],"albums":[{"id":"1","title":"Lanterns","artist":"Wren Hollow","image":"${self()}/cdn/4/50"},{"id":"2","title":"Far Field","artist":"Wren Hollow","image":"${self()}/cdn/6/50"}]}"""
            path == "/shelf/album/1" -> 200 to """{"title":"Lanterns","artist":"Wren Hollow","year":2020,"tracks":[${tracks.mapIndexed { i, t -> """{"id":"$i","title":"$t","duration":${200 + i}}""" }.joinToString(",")}]}"""
            path == "/get" -> if (q["track_name"] == "Last Stop") 404 to "{}" else 200 to """{"syncedLyrics":"${words.withIndex().joinToString("\\n") { (i, w) -> "[00:%02d.00] %s".format(8 + i * 5, w) }}"}"""
            path == "/search" -> 200 to "[]"
            path.endsWith("/createtorrent") -> ok("""{"torrent_id":90}""")
            path.endsWith("/checkcached") -> ok("""[{"hash":"x"}]""")
            path.endsWith("/requestdl") -> ok("\"${self()}/cdn/${q["torrent_id"]}/${q["file_id"]}\"")
            path.startsWith("/cdn/") -> { val (id, file) = path.removePrefix("/cdn/").split('/').map { it.toInt() }; if (file == 50) 200 to art(id - 1)!! else 200 to flac }
            else -> no(404, "NOT_FOUND")
        }
    }
    private fun self(): String = torbox.url
    private val words = listOf("Streetlights hum on the empty road", "I count the windows going by", "Somebody left a paper crown", "", "And the rain came down on the depot", "The rain came down on me", "Nobody waits for the last one home", "But I will, but I will", "Oh, I will")
    /** The covers of albums 1 to 5. Album 0's is inside its songs, and album 6 has none of its own. */
    private fun art(i: Int): ByteArray? = if (i !in 1..5) null else System.getenv("MB_ART")?.let { File(it, "c$i.jpg").readBytes() } ?: plainCover
    private lateinit var plainCover: ByteArray

    private val container by lazy { AppContainer(RuntimeEnvironment.getApplication(), torbox.url, connectPlayer = false, coverUrl = torbox.url, lyricsUrl = torbox.url) }
    /** The first use of pictures has to be on the main thread, or Robolectric's graphics abort the process. */
    @Before fun warmUp() {
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(java.nio.ByteBuffer.allocateDirect(4))
        plainCover = ByteArrayOutputStream().also { Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF336699.toInt()) }.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }
    @After fun stop() = torbox.close()

    private fun shot(name: String) {
        val dir = System.getenv("MB_SHOTS") ?: return
        val bmp = compose.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun show(mode: ThemeMode = ThemeMode.DARK, content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalAppContainer provides container, LocalSheetBackdrop provides SheetBackdrop()) { MusicTheme(mode) { Surface(Modifier.fillMaxSize()) { content() } } }
    }

    private fun until(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 25_000
        while (!done()) { assertTrue("Took too long", System.currentTimeMillis() < end); shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
    }

    private fun shows(text: String) = until { compose.waitForIdle(); compose.onAllNodesWithText(text).filterToOne(hasText(text)).let { runCatching { it.assertIsDisplayed() }.isSuccess } }

    /** Lets pictures finish loading in the background. */
    private fun settle() = repeat(12) { Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle(); compose.waitForIdle() }

    private fun signIn() {
        container.scope.launch { container.signIn("tok") }
        until { container.library.state.value.albums.size == names.size }
        // Every cover on the first screens, the first one from inside a song.
        until { compose.waitForIdle(); container.library.covers.value >= 3 }
        settle()
    }

    @Test fun signInPages() {
        var code by mutableStateOf<SignInCode?>(null)
        var started = 0
        show { SignInPage(code, null, false) { started++ } }
        shot("signin")
        compose.onNodeWithText("Sign in with TorBox").performClick(); assertEquals(1, started)
        code = SignInCode("d", "482913", "https://torbox.app", 5, 600)
        compose.onNodeWithText("482 913").assertIsDisplayed(); compose.onNodeWithText("Open TorBox").assertIsDisplayed()
        shot("signin-code")
    }

    @Test fun browsingTheLibrary() {
        show { AppRoot(signedIn = true) }
        signIn()
        shows("Shuffle everything")
        shot("home")
        compose.onNodeWithText("Library").let { compose.onNode(hasContentDescription("Library") or hasText("Library")).performClick() }
        compose.waitForIdle(); settle(); shot("library")
        // The real title came out of the song itself, not the folder's name.
        until { compose.waitForIdle(); compose.onAllNodesWithText("Night Bus (Remastered)").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Artists").performClick(); compose.waitForIdle(); shot("artists")
        compose.onNodeWithText("Ivy Lane").performClick(); compose.waitForIdle(); shows("Small Weather"); shot("artist")
        compose.onNodeWithText("Night Bus (Remastered)").performClick(); compose.waitForIdle(); settle()
        compose.onNodeWithText("Harbour").assertExists(); compose.mainClock.advanceTimeBy(1_500); settle(); shot("album")
    }

    @Test fun theMiniPlayerSitsAboveTheTabsAndOpens() {
        show { AppRoot(signedIn = true) }
        signIn()
        val songs = container.library.state.value.albums[1].songs.map { it.id }
        container.player.pretend(NowPlaying(songs, 1, playing = false, durationMs = 224_000))
        settle(); shot("mini")
        compose.onNodeWithText("Rain on the Depot").performClick()
        compose.mainClock.advanceTimeBy(1_000); settle()
        compose.onNodeWithContentDescription("Close player").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(1_500); settle()
        assertTrue(compose.onAllNodes(hasContentDescription("Close player")).fetchSemanticsNodes().isEmpty())
        compose.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick(); settle(); shot("settings")
        shows("63 songs in 7 albums")
    }

    @Test fun addingMusic() {
        show { AppRoot(signedIn = true) }
        signIn()
        compose.onNodeWithContentDescription("Add music").performClick(); settle()
        compose.onNodeWithText("Add to TorBox").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("paper boats"); shows("That doesn't look like a link.")
        compose.onNode(hasSetTextAction()).performTextReplacement("magnet:?xt=urn:btih:${"a".repeat(40)}&dn=Wren+Hollow+-+Lanterns")
        shows("Ready instantly: TorBox already has this."); settle()
        compose.onNodeWithText("Add to TorBox").performClick()
        until { compose.waitForIdle(); container.library.state.value.arriving.isNotEmpty() }
        compose.mainClock.advanceTimeBy(1_500); settle()
        shows("Wren Hollow - Lanterns"); shot("arriving")
        compose.onNodeWithContentDescription("Hide Wren Hollow - Lanterns").performClick()
        until { compose.waitForIdle(); container.library.state.value.arriving.isEmpty() }
    }

    @Test fun theAddForm() {
        container.scope.launch { container.signIn("tok") }
        show { androidx.compose.foundation.layout.Column(Modifier.padding(top = 48.dp)) {
            app.materialbox.music.ui.AddMusic(app.materialbox.music.data.Addition.Magnet("magnet:?xt=urn:btih:${"a".repeat(40)}&dn=Wren+Hollow+-+Lanterns")) {}
            app.materialbox.music.ui.AddMusic(app.materialbox.music.data.Addition.Torrent("Lanterns.torrent", ByteArray(30))) {}
        } }
        shows("Ready instantly: TorBox already has this."); compose.onNodeWithText("Lanterns.torrent").assertIsDisplayed(); shot("add")
    }

    @Test fun aLinkFromAnotherAppOpensTheSheet() {
        show { AppRoot(signedIn = true) }
        signIn()
        container.incoming.value = app.materialbox.music.data.Addition.Torrent("Lanterns.torrent", ByteArray(30))
        shows("Lanterns.torrent"); compose.onNodeWithText("Add to TorBox").assertIsEnabled()
        assertTrue("Nothing is added by itself", torbox.asked.none { "createtorrent" in it })
    }

    @Test fun downloadingAndSorting() {
        show { AppRoot(signedIn = true) }
        signIn()
        val album = container.library.state.value.albums.first { it.title == "Paper Boats" }
        container.offline.pretend(album.songs.mapIndexed { i, s -> s.id to app.materialbox.music.player.Saved(i < 3, if (i == 3) 0.6f else 0f) }.toMap())
        compose.onNode(hasContentDescription("Library") or hasText("Library")).performClick(); settle()
        shows("7 albums"); compose.onNodeWithContentDescription("Sort by", useUnmergedTree = true).performClick(); settle()
        compose.onNodeWithText("Artist").performClick(); compose.waitForIdle()
        compose.onNodeWithText("Downloaded").performClick(); compose.waitForIdle(); shows("3 songs"); shot("downloaded")
        compose.onNodeWithText("Paper Boats").performClick(); compose.waitForIdle(); compose.mainClock.advanceTimeBy(1_500); settle(); shot("album-downloading")
        compose.onNodeWithContentDescription("Downloading album", useUnmergedTree = true).performClick(); shows("Stop downloading?")
    }

    @Test fun addingAndUsingAnAddon() {
        show { AppRoot(signedIn = true) }
        signIn()
        compose.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick(); settle()
        compose.onNode(hasSetTextAction()).performScrollTo().performTextInput("${torbox.url}/shelf/manifest.json")
        compose.onNodeWithText("Add addon").performScrollTo().performClick()
        shows("Home opens with"); settle(); shot("addon-settings")
        compose.onNodeWithContentDescription("Search").performClick(); compose.waitForIdle()
        assertTrue("Nothing is asked before you pick it", torbox.asked.none { "/shelf/catalog" in it || "/shelf/search" in it })
        compose.onNodeWithText("Open Shelf").performClick(); shows("Lanterns"); settle(); shot("addon-search")
        compose.onNodeWithText("Lanterns").performClick(); shows("2020  ·  9 songs"); compose.mainClock.advanceTimeBy(1_500); settle(); shot("addon-album")
        assertTrue(compose.onAllNodes(hasContentDescription("Download album")).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("Play").performClick()
        until { container.addons.songs.value.size == 9 }
    }

    @Test fun choosingWhatHomeOpensWith() {
        show { AppRoot(signedIn = true) }
        signIn()
        var ready = false
        container.scope.launch { container.addons.install("${torbox.url}/shelf/manifest.json"); container.addons.install("${torbox.url}/other/manifest.json"); ready = true }
        until { ready }; settle()
        // Offered on Home, but not asked until it's picked. The one without a page of its own isn't offered.
        shows("Open Shelf"); assertTrue(torbox.asked.none { "/shelf/catalog" in it }); assertTrue(compose.onAllNodesWithText("Second Shelf").fetchSemanticsNodes().isEmpty())
        compose.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick(); settle()
        compose.onAllNodesWithText("Open Shelf").let { it[it.fetchSemanticsNodes().size - 1] }.performScrollTo().performClick(); until { container.settings.prefs.value?.home != null }; settle(); shot("addon-manage")
        compose.onNode(hasContentDescription("Home") or hasText("Home")).performClick(); shows("Lanterns"); compose.mainClock.advanceTimeBy(1_500); settle(); shot("addon-home")
        compose.onNodeWithText("Your library").performClick(); shows("Shuffle everything"); settle(); shot("home-chips")
        val key = container.settings.prefs.value!!.home!!
        container.scope.launch { container.addons.turn(key, false) }
        until { container.addons.installed.value.any { !it.on } }; settle()
        assertTrue("Off: gone from Home", compose.onAllNodesWithText("Open Shelf").fetchSemanticsNodes().isEmpty()); shows("Shuffle everything")
    }

    @Test fun searching() {
        show { AppRoot(signedIn = true) }
        signIn()
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("boats mead")
        compose.waitForIdle()
        shows("Paper Boats")
        settle(); shot("search")
    }

    @Test fun starringSongs() {
        show { AppRoot(signedIn = true) }
        signIn()
        val songs = container.library.state.value.albums[1].songs
        container.player.pretend(NowPlaying(songs.map { it.id }, 1, durationMs = 224_000)); settle()
        compose.onNodeWithText("Rain on the Depot").performClick(); compose.mainClock.advanceTimeBy(1_000); settle()
        compose.onNodeWithContentDescription("Star").performClick(); settle(); shot("starred")
        assertEquals(listOf("Rain on the Depot"), container.liked.songs.value.map { it.title })
        container.liked.toggle(songs[4]); container.liked.toggle(container.library.state.value.albums[3].songs[0])
        container.liked.toggle(songs[2].copy(id = "torrent/999/1", title = "Gone Now"))
        container.liked.toggle(songs[3].copy(id = "addon:zz:QQ", title = "Elsewhere"))
        compose.onNodeWithContentDescription("Close player").performClick(); compose.mainClock.advanceTimeBy(1_500); settle()
        compose.onNode(hasContentDescription("Library") or hasText("Library")).performClick(); settle(); shot("library-liked")
        compose.onNodeWithText("Liked Songs").performClick(); compose.mainClock.advanceTimeBy(1_500); settle(); shot("liked")
        shows("5 songs"); shows("Not in your TorBox any more"); shows("Its addon is off or removed")
        compose.onNodeWithContentDescription("Options for Transfer").performClick(); compose.waitForIdle()
        compose.onNodeWithText("Remove star").performClick(); shows("4 songs")
    }

    @Test fun nowPlaying() = playing(ThemeMode.DARK, "playing-dark")
    @Test fun nowPlayingLight() = playing(ThemeMode.LIGHT, "playing-light")

    @Config(qualifiers = "w891dp-h411dp-land-xxhdpi")
    @Test fun nowPlayingSideways() = playing(ThemeMode.DARK, "playing-wide")

    private fun playing(mode: ThemeMode, name: String) {
        container.scope.launch { container.signIn("tok") }
        until { container.library.state.value.albums.size == names.size }
        val state = container.library.state.value
        val album = state.albums[1]
        container.player.pretend(NowPlaying(album.songs.map { it.id }, 1, durationMs = 224_000, playing = true, shuffle = true), positionMs = 29_000)
        show(mode) {
            val sheet = rememberPlayerSheet()
            LaunchedEffect(Unit) { sheet.open.snapTo(1f) }
            val now by container.player.now.collectAsState()
            Box { NowPlayingPage(now, container.library.state.collectAsState().value.songs.getValue(now.queue[now.index]), sheet, 2673f, Actions({}, {}, { _, _, _ -> })) }
        }
        // The page keeps moving while something plays, so the clock is turned by hand.
        fun look(shot: String) { repeat(6) { compose.mainClock.advanceTimeBy(400); Thread.sleep(60); shadowOf(android.os.Looper.getMainLooper()).idle() }; shot(shot) }
        until { compose.mainClock.advanceTimeBy(100); container.library.coverFile(album.id).exists() }
        look(name)
        compose.onNodeWithContentDescription("Pause").assertIsDisplayed(); compose.onNodeWithText("Rain on the Depot").assertIsDisplayed()

        compose.onNodeWithText("Lyrics").performClick()
        until { compose.mainClock.advanceTimeBy(100); compose.onAllNodesWithText("And the rain came down on the depot").fetchSemanticsNodes().isNotEmpty() }
        look("$name-lyrics")
        assertTrue("The line being sung stands out", compose.onNodeWithText("And the rain came down on the depot").fetchSemanticsNode().config[SemanticsProperties.Selected])
        compose.onNodeWithText("Rain on the Depot").assertIsDisplayed()

        compose.onNodeWithText("Queue").performClick(); look("$name-queue")
        compose.onNodeWithText("Yellow Coat").assertIsDisplayed()

        // A song without lyrics says so.
        compose.onNodeWithText("Lyrics").performClick()
        container.player.pretend(container.player.now.value.copy(index = 2, playing = false))
        until { compose.mainClock.advanceTimeBy(100); compose.onAllNodesWithText("No lyrics for this song").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Lyrics").performClick(); look("$name-paused")
        compose.onNodeWithContentDescription("Play").assertIsDisplayed()

        compose.onNodeWithContentDescription("More").performClick(); repeat(4) { compose.mainClock.advanceTimeBy(200) }
        for (item in listOf("Shuffle", "Repeat", "Go to album", "Go to artist", "Download")) assertTrue(item, compose.onAllNodesWithText(item).fetchSemanticsNodes().isNotEmpty())
        look("$name-menu")
    }
}
