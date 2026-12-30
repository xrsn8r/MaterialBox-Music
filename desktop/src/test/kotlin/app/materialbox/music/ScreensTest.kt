package app.materialbox.music

import app.materialbox.music.data.Song
import org.junit.Assert.assertNull
import app.materialbox.music.ui.pictureLoader
import coil3.SingletonImageLoader
import org.junit.Assert.assertFalse
import androidx.compose.ui.unit.dp
import app.materialbox.music.ui.Panels
import app.materialbox.music.data.PlayerStyle
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.input.key.Key
import app.materialbox.music.data.Play
import app.materialbox.music.data.HistoryPage
import app.materialbox.music.ui.LocalShare
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.materialbox.music.connect.ConnectDevice
import app.materialbox.music.connect.ConnectState
import app.materialbox.music.data.ThemeMode
import app.materialbox.music.player.NowPlaying
import app.materialbox.music.player.Preset
import app.materialbox.music.ui.AppRoot
import app.materialbox.music.ui.BackActions
import app.materialbox.music.ui.LocalAppContainer
import app.materialbox.music.ui.LocalBackActions
import app.materialbox.common.LocalSheetBackdrop
import app.materialbox.music.ui.MINI_HEIGHT
import app.materialbox.music.ui.MINI_WIDTH
import app.materialbox.music.ui.MiniPlayer
import app.materialbox.music.ui.MusicTheme
import app.materialbox.common.SheetBackdrop
import app.materialbox.music.ui.miniPlace
import java.awt.Point
import java.awt.Rectangle
import java.io.File
import java.nio.file.Files
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Windows app's own screens. Pictures go to MB_SHOTS when it's set. */
@OptIn(ExperimentalTestApi::class)
class ScreensTest {
    private val dir = Files.createTempDirectory("mbm").toFile()
    private var names = listOf("Ivy Lane - Night Bus (2003) [FLAC]", "The Meadowlarks - Paper Boats (2019) [FLAC]", "Moss & Ferry - Low Tide (2021)", "Saltwind - Glass Hours (2015) [320]", "Orchard Radio - Third Floor (2024) [FLAC]", "Ivy Lane - Small Weather (2006)", "Kestrel - Undertow (2018)", "Wren Hollow - Lanterns (2020)")
    private val tracks = listOf("Harbour", "Rain on the Depot", "Last Stop", "Yellow Coat", "Transfer", "Window Seat", "Night Bus", "Morning, Somewhere", "The Long Way Home")
    private val words = listOf("Nobody waits for the last one home", "Streetlight counting on the glass", "I keep a coat for the weather", "And a window for the past", "Rain on the depot, rain on the line", "Hold me a seat by the door", "We were the only ones singing", "Now there's nobody singing at all")
    private val box = FakeTorBox { path, q, ex ->
        when {
            path.endsWith("/mylist") -> ok(names.withIndex().joinToString(",", "[", "]") { (i, n) ->
                """{"id":${i + 1},"name":"$n","download_type":"torrent","created_at":"2026-01-0${(9 - i).coerceAtLeast(1)}","cached":true,"files":[${tracks.mapIndexed { t, s -> """{"id":$t,"name":"$n/0${t + 1} - $s.flac","size":900}""" }.joinToString(",")},{"id":50,"name":"$n/cover.jpg","size":9000}]}"""
            })
            path.endsWith("/requestdl") -> ok("\"${self()}/cdn/${q["torrent_id"]}/${q["file_id"]}\"")
            path.startsWith("/cdn/") && path.endsWith("/50") -> 200 to cover(path.split('/')[2].toInt())
            path == "/get" -> 200 to """{"trackName":"${q["track_name"]}","artistName":"${q["artist_name"]}","duration":224,"syncedLyrics":"${words.withIndex().joinToString("\\n") { (i, w) -> "[00:%02d.00] $w".format(20 + i * 6) }}"}"""
            path == "/search/artist" && q["q"] == "Saltwind" -> 200 to """{"data":[{"id":7,"name":"Saltwind"}]}"""
            path == "/artist/7/albums" -> 200 to """{"data":[${listOf("Tall Grass" to 2L, "Nightswimmers" to 20L).joinToString(",") { (t, d) -> """{"title":"$t","release_date":"${java.time.LocalDate.now().minusDays(d)}","record_type":"album","md5_image":"a","cover_big":"$url/cdn/${d % 7 + 1}/50"}""" }}]}"""
            path.endsWith("/controltorrent") -> { removed += ex.requestBody.readBytes().decodeToString(); ok("null") }
            path == "/search/album" && "Small Weather" in q["q"]!! -> 200 to """{"data":[${(1..5).joinToString(",") { """{"id":$it,"title":"Small Weather","nb_tracks":${10 + it},"artist":{"name":"Ivy Lane"},"md5_image":"a","cover_medium":"$url/cdn/$it/50","cover_xl":"$url/cdn/$it/50"}""" }}]}"""
            path == "/album/1/tracks" -> 200 to """{"data":[${(tracks + "Paper Lanterns" + "Closing Time").joinToString(",") { """{"title":"$it"}""" }}]}"""
            path == "/search" && "Meadowlarks" in q["q"].orEmpty() && ("Paper Boats" in q["q"]!! || "Lantern" in q["q"]!!) -> (if ("Lantern" in q["q"]!!) "Lantern" to 6 else "Paper Boats" to 2).let { (t, c) -> 200 to """{"data":[{"title":"$t","artist":{"name":"The Meadowlarks"},"album":{"title":"$t","md5_image":"a","cover_xl":"$url/cdn/$c/50"}}]}""" }
            path == "/search" && "Meadowlarks" in q["q"].orEmpty() -> 200 to """{"data":[]}"""
            path == "/search/artist" || path == "/search/album" -> 200 to """{"data":[]}"""
            else -> no(404, "NOT_FOUND")
        }
    }
    private fun self(): String = box.url
    private val removed = java.util.concurrent.CopyOnWriteArrayList<String>()

    private fun cover(i: Int): ByteArray {
        val pairs = listOf(0xFF1B2A49 to 0xFFE07A3F, 0xFF7FB7BE to 0xFFF6E7CB, 0xFF22577A to 0xFF80ED99, 0xFF3D2C4E to 0xFFD65DB1, 0xFFB23A48 to 0xFFFCB9B2, 0xFF264653 to 0xFFE9C46A, 0xFF0B132B to 0xFF5BC0BE, 0xFF5F0F40 to 0xFFFB8B24)
        val (a, b) = pairs[(i - 1) % pairs.size]
        val picture = ImageBitmap(600, 600)
        Canvas(picture).apply {
            drawRect(0f, 0f, 600f, 600f, Paint().apply { shader = LinearGradientShader(Offset.Zero, Offset(500f, 600f), listOf(Color(a), Color(b))) })
            drawCircle(Offset(150f + i * 40, 380f), 130f, Paint().apply { color = Color(b) })
        }
        return picture.png()
    }

    private fun ImageBitmap.png() = Image.makeFromBitmap(asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes

    private var shared: ImageBitmap? = null

    init { SingletonImageLoader.setSafe(::pictureLoader) }

    @After fun end() { box.close(); dir.deleteRecursively() }

    private fun DesktopComposeUiTest.shot(name: String) {
        val to = System.getenv("MB_SHOTS") ?: return
        waitForIdle()
        val image = onAllNodes(isRoot()).onFirst().captureToImage()
        File(to, "$name.png").writeBytes(image.png())
    }

    private fun shown(width: Int = 1240, height: Int = 800, theme: ThemeMode = ThemeMode.DARK, black: Boolean = false, /** Your library and what's playing beside each page. */ panels: Boolean = false, block: DesktopComposeUiTest.(AppContainer, BackActions) -> Unit) {
        val app = AppContainer(dir, Services(box.url, box.url, box.url, box.url, box.url, brainz = box.url), connectPlayer = false)
        runBlocking { app.settings.setFindCovers(false); app.settings.setEndless(false); app.settings.setTheme(theme) }
        app.saveDesk(app.desk.value.copy(library = panels, playing = panels))
        app.scope.launch { app.signIn("tok") }
        try {
            runDesktopComposeUiTest(width, height, testTimeout = 3.minutes) {
                val back = BackActions()
                setContent {
                    CompositionLocalProvider(LocalAppContainer provides app, LocalBackActions provides back, LocalSheetBackdrop provides SheetBackdrop(), LocalShare provides { image, _ -> shared = image }) {
                        MusicTheme(theme, black) { AppRoot(signedIn = true) }
                    }
                }
                waitUntil("library", 10_000) { app.library.state.value.albums.size == names.size }
                block(app, back)
            }
        } finally { app.close() }
    }

    /** Scrolls Home until this shows up. It may still have to be worked out. */
    private fun DesktopComposeUiTest.findOnHome(text: String) {
        waitUntil(text, 15_000) { runCatching { onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(text)) }.isSuccess && onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
    }

    private fun tab(name: String) = hasContentDescription(name) and hasClickAction()

    /** Like real clicks, on the main thread. */
    private fun SemanticsNodeInteraction.tap(test: DesktopComposeUiTest) { fetchSemanticsNode(); test.runOnUiThread { performClick() }; test.waitForIdle() }

    /** For what may be behind the player bar at the moment. */
    private fun SemanticsNodeInteraction.press(test: DesktopComposeUiTest) { performSemanticsAction(SemanticsActions.OnClick); test.waitForIdle() }

    private fun AppContainer.pretendPlaying(playing: Boolean = false): List<String> {
        val songs = library.state.value.albums.first { it.title == "Night Bus" }.songs.map { it.id }
        own.pretend(NowPlaying(songs, 1, playing = playing, durationMs = 224_000), 41_000)
        return songs
    }

    @Test fun theShell() = shown { app, back ->
        shot("home")
        app.liked.toggle(app.library.state.value.songs.values.first())
        app.pretendPlaying()
        waitUntil("the bar", 5_000) { onAllNodes(hasContentDescription("Pause") or hasContentDescription("Play")).fetchSemanticsNodes().isNotEmpty() }
        waitUntil("liked songs", 5_000) { onAllNodesWithText("Liked Songs").fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(600); shot("home-playing")
        onNode(tab("Library")).tap(this); waitForIdle(); Thread.sleep(400); shot("library")
        onNode(tab("Settings")).tap(this); waitForIdle(); shot("settings")
        onNode(hasText("Downloads and storage") and hasClickAction()).tap(this); waitForIdle(); Thread.sleep(400); shot("settings-open")
        onNodeWithText("Change folder").assertExists()
        onNode(hasText("Playback") and hasClickAction()).tap(this); waitForIdle(); Thread.sleep(400); onNodeWithText("Crossfade").performScrollTo(); app.settings.let { kotlinx.coroutines.runBlocking { it.setCrossfade(5) } }; waitUntil("the length", 5_000) { onAllNodesWithText("5 s").fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(400); shot("settings-playback")
        assertTrue(runOnUiThread { back.back() }); waitForIdle()
        onNode(tab("Library")).assertExists()
        onNode(tab("Search")).tap(this); waitForIdle()
        waitUntil("artists", 5_000) { onAllNodesWithText("Your artists").fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(500); shot("search")
        onNode(hasText("2010s")).tap(this); waitUntil("the decade", 5_000) { onAllNodesWithContentDescription("Shuffle").fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(500); shot("decade")
    }

    @Test fun newReleases() = shown { app, back ->
        app.settings.let { runBlocking { it.setFindCovers(true) } }
        waitUntil("something new", 20_000) { app.newReleases.found.value.size == 2 && !app.newReleases.busy.value }
        onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText("New releases")); waitForIdle(); Thread.sleep(500); shot("home-releases")
        onNodeWithText("See all").press(this); waitUntil("the page", 5_000) { onAllNodesWithText("This week").fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(600); shot("releases")
        assertTrue(runOnUiThread { back.back() }); waitUntil("Home", 5_000) { onAllNodesWithText("See all").fetchSemanticsNodes().isNotEmpty() }
        onNode(tab("Settings")).tap(this); onNode(hasText("ListenBrainz") and hasClickAction()).tap(this); waitForIdle(); Thread.sleep(400); onNodeWithText("Get your token").performScrollTo(); shot("brainz")
    }

    @Test fun cleaningUpAndCorrecting() {
        names = names + "Ivy Lane - Night Bus (2003) [320]" + "Tape 7"
        shown { app, _ ->
            fun there(text: String) = waitUntil(text, 10_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
            runBlocking { app.settings.setFindCovers(true) }
            val copies = app.library.state.value.albums.filter { it.title == "Night Bus" }; assertEquals(2, copies.size)
            app.liked.toggle(copies[0].songs[0]); app.liked.toggle(copies[1].songs[1]); val list = app.playlists.make("Mine", copies[0].songs.take(2) + copies[1].songs.take(1))
            onNode(tab("Settings")).tap(this); onNode(hasText("TorBox") and hasClickAction()).tap(this); waitForIdle(); Thread.sleep(400)
            onNodeWithText("Clean up").tap(this); there("Albums you have twice"); there("Paper Lanterns"); Thread.sleep(800); shot("clean-up")
            onAllNodesWithText("Remove").onLast().tap(this); there("Remove this copy?"); Thread.sleep(300); shot("clean-up-remove")
            assertTrue("Nothing goes without a yes", removed.isEmpty())
            onNodeWithText("Remove from TorBox").tap(this); waitUntil("gone", 10_000) { app.library.state.value.albums.count { it.title == "Night Bus" } == 1 }
            assertEquals(1, removed.size); val kept = app.library.state.value.albums.first { it.title == "Night Bus" }
            assertTrue(removed[0], "\"torrent_id\":${kept.songs[0].id.split(':')[1]}," !in removed[0] && "\"all\":false" in removed[0])
            waitUntil("stars", 5_000) { app.liked.songs.value.all { it.id in app.library.state.value.songs } && app.playlists.all.value.first { it.id == list }.entries.all { it.song!!.id in app.library.state.value.songs } }
            assertEquals(2, app.liked.songs.value.size)
            // An album with missing songs opens.
            onNodeWithText("Small Weather").tap(this); waitUntil("the album", 5_000) { onAllNodesWithContentDescription("Edit details").fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test fun startingFresh() {
        names = names.take(2) + "The Lamp (Unabridged)"
        shown { app, _ ->
            fun there(text: String) = onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
            onNode(tab("Settings")).tap(this); onNode(hasText("TorBox") and hasClickAction()).tap(this); waitForIdle(); Thread.sleep(400)
            onNodeWithText("Start fresh").performScrollTo().tap(this); waitUntil("the list", 10_000) { there("Delete 2 downloads") && there("Maybe not music") }; Thread.sleep(500); shot("start-fresh")
            onNodeWithText("Delete 2 downloads", substring = true).tap(this); waitUntil("the question", 5_000) { there("Delete 2 downloads?") }; Thread.sleep(300); shot("start-fresh-sure")
            assertTrue("Nothing goes without a yes", removed.isEmpty())
            onNodeWithText("Delete for good").tap(this); waitUntil("gone", 15_000) { app.fresh.state.value.let { it.left == null && it.deleted == 2 } }
            assertEquals(2, removed.size); assertTrue("$removed", removed.all { "\"all\":false" in it && "\"torrent_id\":3" !in it })
            assertTrue(app.library.state.value.albums.none { it.title == "Paper Boats" }); waitUntil("told", 5_000) { there("2 downloads deleted.") }
        }
    }
    @Test fun editingAnAlbum() = shown { app, _ ->
        fun there(text: String) = waitUntil(text, 10_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        val album = app.library.state.value.albums.first { it.title == "Small Weather" }
        onNode(tab("Library")).tap(this); onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText("Small Weather")); onAllNodesWithText("Small Weather").onLast().tap(this)
        waitUntil("the page", 5_000) { onAllNodesWithContentDescription("Edit details").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Edit details").tap(this); there("Edit album")
        waitUntil("covers", 10_000) { onAllNodesWithContentDescription("Small Weather by Ivy Lane").fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(700)
        onAllNodesWithContentDescription("Small Weather by Ivy Lane").onFirst().tap(this)
        onNode(hasSetTextAction() and hasText("Title")).performTextReplacement("Smaller Weather"); Thread.sleep(1200); waitForIdle(); shot("edit-album")
        onNodeWithText("Save").tap(this); waitUntil("the new name", 5_000) { app.library.state.value.album(album.id)?.title == "Smaller Weather" }
        assertTrue(app.library.keyOf(app.library.state.value.album(album.id)!!).startsWith("http")); Thread.sleep(700); shot("edited-album")
        onNodeWithContentDescription("Options for Harbour").tap(this); there("Edit details"); onNodeWithText("Edit details").tap(this); there("Edit song"); Thread.sleep(500); shot("edit-song")
        app.corrections.fix(app.corrections.all.value.albums.values.single().copy(title = null, cover = null)); waitUntil("as it was", 5_000) { app.library.state.value.album(album.id)?.title == "Small Weather" }
    }

    /** The other styles are for the phone. */
    @Test fun thePlayerHasOneStyle() = shown { app, _ ->
        app.pretendPlaying(); waitUntil("the bar", 5_000) { onAllNodesWithText("Rain on the Depot").fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithText("Rain on the Depot").onLast().tap(this); Thread.sleep(700); waitForIdle()
        for (s in listOf(PlayerStyle.SPOTIFY, PlayerStyle.MB)) {
            runBlocking { app.settings.setPlayerStyle(s) }; waitUntil("$s", 5_000) { app.settings.prefs.value?.playerStyle == s }; Thread.sleep(900); waitForIdle(); shot("style-${s.name.lowercase()}")
            assertEquals(0, onAllNodesWithText("Now playing").fetchSemanticsNodes().size)
            assertTrue("$s", onAllNodesWithContentDescription("Volume").fetchSemanticsNodes().isNotEmpty() && onAllNodesWithContentDescription("More").fetchSemanticsNodes().isNotEmpty())
        }
    }

    @Test fun pullingTheCoverAside() = shown(840, 1000) { app, _ ->
        val songs = app.library.state.value.albums.map { it.songs[1].id }; app.own.pretend(NowPlaying(songs, 1, durationMs = 224_000), 41_000)
        waitUntil("the bar", 5_000) { onAllNodesWithText("Rain on the Depot").fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithText("Rain on the Depot").onLast().tap(this); Thread.sleep(700); waitForIdle()
        onAllNodes(isRoot()).onFirst().performMouseInput { moveTo(Offset(420f, 400f)); press(); repeat(8) { moveBy(Offset(-32f, 0f)) } }; waitForIdle(); Thread.sleep(300); shot("player-swipe")
        onAllNodes(isRoot()).onFirst().performMouseInput { repeat(8) { moveBy(Offset(32f, 0f)) }; release() }; waitForIdle()
    }

    @Test fun theEqualizer() = shown { app, _ ->
        app.pretendPlaying()
        fun there(text: String) = waitUntil(text, 5_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        there("Rain on the Depot"); onAllNodesWithText("Rain on the Depot").onLast().tap(this); Thread.sleep(700); waitForIdle()
        onNodeWithContentDescription("More").tap(this); there("Equalizer"); onNodeWithText("Equalizer").tap(this); there("More bass"); Thread.sleep(500); shot("equalizer-off")
        onNodeWithText("More bass").tap(this); waitUntil("bass", 5_000) { app.sound.equalizer.value.preset == Preset.BASS }; Thread.sleep(700); waitForIdle(); shot("equalizer-bass")
        // Pulled up with the mouse, half a decibel at a time.
        onNodeWithContentDescription("2.5 kilohertz").performMouseInput { moveTo(center); press(); repeat(8) { moveBy(Offset(0f, -5f)) } }; waitForIdle(); Thread.sleep(300); shot("equalizer-drag")
        onNodeWithContentDescription("2.5 kilohertz").performMouseInput { release() }
        val e = app.sound.equalizer.value; assertTrue("$e", e.on && e.preset == null && e.gains[4] in 3f..7f); assertEquals(6f, e.gains[0], 0f)
        onNodeWithContentDescription("60 hertz").performSemanticsAction(SemanticsActions.SetProgress) { it(-20f) }; assertEquals(-12f, app.sound.equalizer.value.gains[0], 0f)
        waitUntil("saved", 5_000) { app.settings.prefs.value?.equalizer == app.sound.equalizer.value }
    }

    @Test fun theSleepTimerAndTheHistory() = shown { app, _ ->
        app.pretendPlaying(); runOnUiThread { app.library.state.value.albums.take(4).forEachIndexed { i, a -> repeat(4 - i) { a.songs.take(4).forEach { app.history.played(it, 204_000) } } } }
        fun texts() = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().flatMap { it.config[SemanticsProperties.Text] }.map { it.text }
        // It failed on GitHub twice: the page came without its songs. What the background was doing should tell why.
        fun busy() = Thread.getAllStackTraces().filter { (t, at) -> "Dispatcher-worker" in t.name && at.any { "materialbox" in it.className } }.map { (t, at) -> "${t.name} ${at.take(12)}" }
        fun there(text: String) = try { waitUntil(text, 15_000) { text in texts() } } catch (e: ComposeTimeoutException) { throw AssertionError("No “$text” in ${texts()}, ${app.history.pages.value.sumOf { it.plays.size }} plays, busy: ${busy()}", e) }
        waitUntil("the bar", 5_000) { onAllNodesWithText("Rain on the Depot").fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithText("Rain on the Depot").onLast().tap(this); Thread.sleep(700); waitForIdle()
        onNodeWithContentDescription("More").tap(this); there("Sleep timer"); Thread.sleep(300); shot("player-menu"); onNodeWithText("Sleep timer").tap(this); there("End of this song"); Thread.sleep(500); shot("sleep")
        onNodeWithText("45 minutes").tap(this); there("Stops in 45 min"); Thread.sleep(600); shot("sleep-on")
        onNodeWithText("Stops in 45 min").tap(this); there("Turn off"); Thread.sleep(500); shot("sleep-change"); onNodeWithText("Turn off").tap(this)
        waitUntil("off", 5_000) { app.connect.sleep.value == null && onAllNodesWithText("Turn off").fetchSemanticsNodes().isEmpty() }
        onNodeWithContentDescription("Close player").tap(this); Thread.sleep(700); waitForIdle()
        onNodeWithContentDescription("Listening history").tap(this); there("30 days"); there("Songs"); Thread.sleep(500); shot("history")
    }

    /** Until everything has faded in. Only matters when pictures are taken. */
    private fun forThePicture(ms: Long) = Thread.sleep(if (System.getenv("MB_SHOTS") != null) ms else 100)

    /** Two years of listening. */
    private fun AppContainer.listenedForAges(test: DesktopComposeUiTest) {
        val songs = library.state.value.albums.flatMap { it.songs }; val day = 24 * 60 * 60_000L; val now = System.currentTimeMillis()
        val plays = (0 until 700).flatMap { d -> List(1 + d * 7 % 5) { n -> Play(now - d * day - n * 200_000L - 3 * 3_600_000L, songs[(d * n + d % 11) % songs.size].copy(durationMs = 204_000)) } }
        test.runOnUiThread { history.merge(plays.chunked(50).mapIndexed { i, p -> HistoryPage("p$i", p) }, emptySet()) }
    }

    @Test fun playlistsThatFillThemselves() = shown { app, _ ->
        fun there(text: String) = waitUntil(text, 10_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        app.listenedForAges(this)
        findOnHome("On repeat"); app.pretendPlaying(); forThePicture(2_500); shot("home-for-you")
        onNodeWithText("Most played").press(this); there("Your favourites of all time"); forThePicture(1_800); shot("smart-most")
        onNodeWithContentDescription("Back").assertExists()
    }

    @Test fun theYear() = shown { app, _ ->
        fun there(text: String) = waitUntil(text, 10_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        app.listenedForAges(this); onNodeWithContentDescription("Listening history").tap(this)
        val year = java.time.LocalDate.now().year - 1
        waitUntil("the year", 10_000) { onAllNodesWithText("$year").fetchSemanticsNodes().isNotEmpty() }; forThePicture(1_500); shot("history-years")
        onNodeWithText("$year").tap(this); there("Your\n$year"); forThePicture(1_800); shot("recap-1")
        listOf("You listened for", "Nobody was played more than", "Your top songs", "The album you kept coming back to", "Your time for music is", "Save picture").forEachIndexed { i, text ->
            // With the mouse, and with the keyboard.
            if (i % 2 == 0) onNodeWithContentDescription("Next page").tap(this) else runOnUiThread { onRoot().performKeyInput { pressKey(Key.DirectionRight) } }
            there(text); waitUntil("page ${i + 2}", 5_000) { onAllNodesWithContentDescription("Page ${i + 2} of 7").fetchSemanticsNodes().isNotEmpty() }; forThePicture(1_700); shot("recap-${i + 2}")
        }
        // The picture to share, wider than the card on the screen.
        onNodeWithText("Save picture").tap(this); waitUntil("the picture", 5_000) { shared != null }
        val picture = shared!!; assertEquals(1080, picture.width); assertTrue("${picture.height} high", picture.height > 800); System.getenv("MB_SHOTS")?.let { File(it, "recap-shared.png").writeBytes(picture.png()) }
    }

    /** Home and the year's first page in the other looks. */
    private fun looks(name: String, theme: ThemeMode, black: Boolean) = shown(theme = theme, black = black) { app, _ ->
        app.listenedForAges(this); app.pretendPlaying(); forThePicture(2_500); shot("home-$name"); findOnHome("in music, so far")
        onNodeWithText("in music, so far").press(this); waitUntil("the year", 10_000) { onAllNodesWithText("Your\n${java.time.LocalDate.now().year}").fetchSemanticsNodes().isNotEmpty() }; forThePicture(1_800)
        runOnUiThread { onRoot().performKeyInput { pressKey(Key.DirectionRight) } }; waitUntil("page 2", 5_000) { onAllNodesWithContentDescription("Page 2 of 7").fetchSemanticsNodes().isNotEmpty() }; forThePicture(2_200); shot("recap-$name")
    }

    @Test fun homeInLight() = looks("light", ThemeMode.LIGHT, false)
    /** Your library and what's playing, next to Home. */
    @Test fun addonSongsWithoutACoverGetOne() = shown(1560, 620, panels = true) { app, _ ->
        runBlocking { app.settings.setFindCovers(true) }
        fun song(id: Int, title: String, cover: String? = null) = Song("addon:a:$id", title, "The Meadowlarks, Ivy Lane", "addon:a", "", null, null, "", 0, coverUrl = cover)
        val songs = listOf(song(1, "Paper Boats"), song(2, "Lantern", "${box.url}/gone.jpg"), song(3, "Nowhere"))
        app.addons.remember(songs); app.own.pretend(NowPlaying(songs.map { it.id }, 0, durationMs = 224_000), 41_000)
        waitUntil("both covers", 15_000) { songs.take(2).all { app.library.savedCover(it) != null } }
        Thread.sleep(800); shot("addon-covers")
        assertNull("A song nobody knows keeps the note", app.library.savedCover(songs[2]))
    }
    @Test fun panelsBesideThePage() = shown(1560, 620, panels = true) { app, _ ->
        fun there(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        app.pretendPlaying(); waitUntil("the panels", 10_000) { there("Your library") && there("Next up") }
        onNode(hasContentDescription("Refresh")).tap(this); waitUntil("refreshed", 10_000) { onAllNodes(hasContentDescription("Refresh")).fetchSemanticsNodes().isNotEmpty() }
        onNode(hasContentDescription("Hide your library")).tap(this); waitUntil("no library", 10_000) { !there("Your library") }; onNode(tab("Search")).tap(this); onNode(tab("Home")).tap(this); assertFalse(app.desk.value.library)
        onNode(hasContentDescription("Hide what's playing")).tap(this); waitUntil("nothing beside it", 10_000) { !there("Next up") }; assertFalse(app.desk.value.playing)
        onNode(hasContentDescription("Show your library")).tap(this); waitUntil("the library again", 10_000) { there("Your library") }
    }
    /** How a large window looks. Drawing it takes long without a graphics card, so only when there's somewhere to put it. */
    private fun large(what: DesktopComposeUiTest.(AppContainer) -> Unit) { if (System.getenv("MB_SHOTS") != null) shown(2300, 1240, panels = true) { app, _ -> mainClock.autoAdvance = false; app.pretendPlaying(); what(app) } }
    @Test fun aLargeHome() = large { app -> app.listenedForAges(this); forThePicture(1_500); shot("wide-home") }
    @Test fun whatFitsBesideAPage() {
        assertEquals(Panels(false, false), Panels.fitting(1100.dp, true, true)); assertEquals(Panels(false, true), Panels.fitting(1300.dp, true, true))
        assertEquals(Panels(true, false), Panels.fitting(1200.dp, true, false)); assertEquals(Panels(true, true), Panels.fitting(1900.dp, true, true))
    }
    @Test fun homeInBlack() = looks("black", ThemeMode.DARK, true)

    @Test fun makingAPlaylist() = shown { app, _ ->
        fun lists() = app.playlists.all.value
        fun there(text: String) = waitUntil(text, 5_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        // Empty, from the library.
        onNode(tab("Library")).tap(this); there("Playlists"); onNodeWithText("Playlists").tap(this); there("New playlist"); onNodeWithText("New playlist").tap(this); there("Create"); shot("playlist-name")
        onNode(hasSetTextAction()).performTextInput("Late trains"); onNodeWithText("Create").tap(this); there("No songs in it yet"); Thread.sleep(400); shot("playlist-empty")
        assertEquals("Late trains", lists().single().name)
        // With an album, from its page.
        onNode(tab("Home")).tap(this); waitForIdle(); Thread.sleep(400)
        onAllNodesWithText("Paper Boats").onFirst().tap(this); waitUntil("the pick", 5_000) { onAllNodes(hasContentDescription("Play Paper Boats")).fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithText("Paper Boats").onFirst().tap(this); waitForIdle(); Thread.sleep(500)
        onAllNodesWithContentDescription("Add to playlist").onLast().tap(this); there("0 songs"); Thread.sleep(500); shot("playlist-add")
        onAllNodesWithText("New playlist").onLast().tap(this); there("Create"); onNode(hasSetTextAction()).performTextInput("Boats"); onNodeWithText("Create").tap(this)
        waitUntil("made", 5_000) { lists().any { it.name == "Boats" && it.entries.size > 5 } }; Thread.sleep(500)
        onNode(tab("Library")).tap(this); there("No songs in it yet"); onNodeWithContentDescription("Back").tap(this); there("Playlists"); Thread.sleep(500); onNodeWithText("Playlists").tap(this); there("Boats"); shot("library-playlists"); onAllNodesWithText("Boats").onFirst().tap(this); waitForIdle(); Thread.sleep(600); shot("playlist-own")
        onNodeWithContentDescription("Playlist options").tap(this); there("Rename"); shot("playlist-menu"); onNodeWithText("Rename").tap(this); there("Rename playlist")
        onNode(hasSetTextAction()).performTextReplacement("Ferries"); onAllNodesWithText("Rename").onLast().tap(this); waitUntil("renamed", 5_000) { lists().any { it.name == "Ferries" } }
        onNodeWithContentDescription("Playlist options").tap(this); there("Edit songs"); onNodeWithText("Edit songs").tap(this); there("Done"); Thread.sleep(500); shot("playlist-edit")
        onNodeWithText("Done").tap(this); waitForIdle(); onNodeWithContentDescription("Playlist options").assertExists()
    }

    @Test fun anAlbumWithTheMouse() = shown { app, back ->
        app.pretendPlaying()
        // The pill shows it at the top of Home, and its cover there opens it.
        onAllNodesWithText("Paper Boats").onFirst().tap(this); waitUntil("the pick", 5_000) { onAllNodes(hasContentDescription("Play Paper Boats")).fetchSemanticsNodes().isNotEmpty() }; forThePicture(900); shot("home-pick")
        onAllNodesWithText("Paper Boats").onFirst().tap(this); waitForIdle(); Thread.sleep(700); shot("album")
        onNode(hasText("Harbour") and hasClickAction()).let { n -> runOnUiThread { n.performMouseInput { rightClick() } } }; waitForIdle()
        onNodeWithText("Add to queue").assertExists(); shot("album-menu")
        val before = app.player.now.value.queue
        onNodeWithText("Go to artist").tap(this); waitForIdle()
        assertEquals(before, app.player.now.value.queue)
        shot("artist")
        assertTrue(runOnUiThread { back.back() }); waitForIdle(); assertTrue(runOnUiThread { back.back() }); waitForIdle()
        onNode(tab("Library")).assertExists()
    }

    @Test fun thePlayerPage() = shown { app, back ->
        app.pretendPlaying()
        waitUntil("the bar", 5_000) { onAllNodes(hasContentDescription("Play")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Queue").tap(this); waitForIdle(); Thread.sleep(700); shot("player-queue")
        assertTrue(runOnUiThread { back.back() }); waitForIdle(); Thread.sleep(300); shot("player")
        assertTrue(runOnUiThread { back.back() }); waitForIdle()
        onNodeWithContentDescription("Lyrics").tap(this); waitUntil("the lyrics", 15_000) { onAllNodesWithText(words[4]).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(700); shot("player-lyrics")
    }

    @Test fun playingOnThePhone() = shown { app, back ->
        val songs = app.pretendPlaying()
        val phone = ConnectDevice("p", "Pixel", phone = true); val pc = ConnectDevice("me", "Desk-pc", phone = false, self = true)
        runOnUiThread { app.connect.pretend(ConnectState(ConnectState.Status.ONLINE, listOf(phone, pc), elsewhere = phone), NowPlaying(songs, 2, durationMs = 224_000), level = 0.4f) }
        waitUntil("the phone", 5_000) { onAllNodesWithText("Pixel").fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(400); shot("connect-bar")
        onNodeWithContentDescription("Connect").tap(this); waitForIdle(); Thread.sleep(700); shot("connect")
        onNodeWithText("Paused").assertExists(); onNodeWithText("This PC").assertExists()
        assertTrue(runOnUiThread { back.back() })
    }

    @Test fun aSmallWindow() = shown(840, 600) { app, _ ->
        app.pretendPlaying()
        waitUntil("the bar", 5_000) { onAllNodes(hasContentDescription("Play")).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(500); shot("small")
        onAllNodesWithText("Rain on the Depot").onFirst().tap(this); waitForIdle(); Thread.sleep(500); shot("small-player")
    }

    @Test fun inLight() = shown(theme = ThemeMode.LIGHT) { app, _ ->
        app.pretendPlaying(); Thread.sleep(500); shot("light")
        app.own.setVolume(30)
        onNodeWithContentDescription("Mute").tap(this); assertEquals(0, app.own.volume.value)
        onNodeWithContentDescription("Unmute").tap(this); assertEquals(30, app.own.volume.value)
    }

    @Test fun theMiniPlayer() {
        val app = AppContainer(dir, Services(box.url, box.url, box.url, box.url, box.url, brainz = box.url), connectPlayer = false)
        runBlocking { app.settings.setFindCovers(false) }
        app.scope.launch { app.signIn("tok") }
        var opened = 0; var closed = 0
        try {
            runDesktopComposeUiTest(MINI_WIDTH, MINI_HEIGHT, testTimeout = 3.minutes) {
                setContent { CompositionLocalProvider(LocalAppContainer provides app) { MusicTheme(ThemeMode.DARK, false) { MiniPlayer(null, { opened++ }, { closed++ }) } } }
                waitUntil("library", 10_000) { app.library.state.value.albums.size == names.size }
                onNodeWithText("Nothing playing").assertExists(); shot("mini-empty")
                app.pretendPlaying()
                waitUntil("the song", 5_000) { onAllNodesWithText("Rain on the Depot").fetchSemanticsNodes().isNotEmpty() }
                Thread.sleep(700); shot("mini")
                onRoot().performMouseInput { moveTo(center) }; waitForIdle(); shot("mini-over")
                onNodeWithContentDescription("Close").tap(this); assertEquals(1, closed)
                onAllNodes(hasContentDescription("Open MB Music")).onFirst().tap(this); assertEquals(1, opened)
            }
        } finally { app.close() }
    }

    @Test fun theMiniPlayerIsNeverOutOfSight() {
        val main = Rectangle(0, 0, 1920, 1040); val screens = listOf(Rectangle(0, 0, 1920, 1080), Rectangle(1920, 0, 1280, 1024))
        val corner = Point(1920 - MINI_WIDTH - 16, 1040 - MINI_HEIGHT - 16)
        assertEquals(corner, miniPlace(null, null, screens, main))
        assertEquals(Point(2000, 40), miniPlace(2000, 40, screens, main))
        assertEquals("That screen is gone", corner, miniPlace(2000, 40, screens.take(1), main))
        assertEquals(corner, miniPlace(1900, 1070, screens, main))
    }
}
