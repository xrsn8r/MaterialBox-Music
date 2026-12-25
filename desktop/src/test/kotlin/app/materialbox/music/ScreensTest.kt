package app.materialbox.music

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.materialbox.music.connect.ConnectDevice
import app.materialbox.music.connect.ConnectState
import app.materialbox.music.data.ThemeMode
import app.materialbox.music.player.NowPlaying
import app.materialbox.music.ui.AppRoot
import app.materialbox.music.ui.BackActions
import app.materialbox.music.ui.LocalAppContainer
import app.materialbox.music.ui.LocalBackActions
import app.materialbox.music.ui.LocalSheetBackdrop
import app.materialbox.music.ui.MusicTheme
import app.materialbox.music.ui.SheetBackdrop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The Windows app's own screens. Pictures go to MB_SHOTS when it's set. */
@OptIn(ExperimentalTestApi::class)
class ScreensTest {
    private val dir = Files.createTempDirectory("mbm").toFile()
    private val names = listOf("Ivy Lane - Night Bus (2003) [FLAC]", "The Meadowlarks - Paper Boats (2019) [FLAC]", "Moss & Ferry - Low Tide (2021)", "Saltwind - Glass Hours (2015) [320]", "Orchard Radio - Third Floor (2024) [FLAC]", "Ivy Lane - Small Weather (2006)", "Kestrel - Undertow (2018)", "Wren Hollow - Lanterns (2020)")
    private val tracks = listOf("Harbour", "Rain on the Depot", "Last Stop", "Yellow Coat", "Transfer", "Window Seat", "Night Bus", "Morning, Somewhere", "The Long Way Home")
    private val words = listOf("Nobody waits for the last one home", "Streetlight counting on the glass", "I keep a coat for the weather", "And a window for the past", "Rain on the depot, rain on the line", "Hold me a seat by the door", "We were the only ones singing", "Now there's nobody singing at all")
    private val box = FakeTorBox { path, q, _ ->
        when {
            path.endsWith("/mylist") -> ok(names.withIndex().joinToString(",", "[", "]") { (i, n) ->
                """{"id":${i + 1},"name":"$n","download_type":"torrent","created_at":"2026-01-0${9 - i}","cached":true,"files":[${tracks.mapIndexed { t, s -> """{"id":$t,"name":"$n/0${t + 1} - $s.flac","size":900}""" }.joinToString(",")},{"id":50,"name":"$n/cover.jpg","size":9000}]}"""
            })
            path.endsWith("/requestdl") -> ok("\"${self()}/cdn/${q["torrent_id"]}/${q["file_id"]}\"")
            path.startsWith("/cdn/") && path.endsWith("/50") -> 200 to cover(path.split('/')[2].toInt())
            path == "/get" -> 200 to """{"trackName":"${q["track_name"]}","artistName":"${q["artist_name"]}","duration":224,"syncedLyrics":"${words.withIndex().joinToString("\\n") { (i, w) -> "[00:%02d.00] $w".format(20 + i * 6) }}"}"""
            else -> no(404, "NOT_FOUND")
        }
    }
    private fun self(): String = box.url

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

    @After fun end() { box.close(); dir.deleteRecursively() }

    private fun DesktopComposeUiTest.shot(name: String) {
        val to = System.getenv("MB_SHOTS") ?: return
        waitForIdle()
        val image = onAllNodes(isRoot()).onFirst().captureToImage()
        File(to, "$name.png").writeBytes(image.png())
    }

    private fun shown(width: Int = 1240, height: Int = 800, theme: ThemeMode = ThemeMode.DARK, block: DesktopComposeUiTest.(AppContainer, BackActions) -> Unit) {
        val app = AppContainer(dir, Services(box.url, box.url, box.url, box.url, box.url), connectPlayer = false)
        runBlocking { app.settings.setFindCovers(false); app.settings.setEndless(false); app.settings.setTheme(theme) }
        app.scope.launch { app.signIn("tok") }
        try {
            runDesktopComposeUiTest(width, height) {
                val back = BackActions()
                setContent {
                    CompositionLocalProvider(LocalAppContainer provides app, LocalBackActions provides back, LocalSheetBackdrop provides SheetBackdrop()) {
                        MusicTheme(theme, false) { AppRoot(signedIn = true) }
                    }
                }
                waitUntil("library", 10_000) { app.library.state.value.albums.size == names.size }
                block(app, back)
            }
        } finally { app.close() }
    }

    /** Like real clicks, on the main thread. */
    private fun SemanticsNodeInteraction.tap(test: DesktopComposeUiTest) { test.runOnUiThread { performClick() }; test.waitForIdle() }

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
        onNode(hasText("Library") and hasClickAction()).tap(this); waitForIdle(); Thread.sleep(400); shot("library")
        onNode(hasText("Settings") and hasClickAction()).tap(this); waitForIdle(); shot("settings")
        onNodeWithText("Change folder").assertExists()
        assertTrue(runOnUiThread { back.back() }); waitForIdle()
        onNode(hasText("Library") and hasClickAction()).assertExists()
        onNode(hasText("Search") and hasClickAction()).tap(this); waitForIdle(); shot("search")
    }

    @Test fun anAlbumWithTheMouse() = shown { app, back ->
        app.pretendPlaying()
        onAllNodesWithText("Paper Boats").onFirst().tap(this); waitForIdle(); Thread.sleep(500); shot("album")
        onNode(hasText("Harbour") and hasClickAction()).let { n -> runOnUiThread { n.performMouseInput { rightClick() } } }; waitForIdle()
        onNodeWithText("Add to queue").assertExists(); shot("album-menu")
        val before = app.player.now.value.queue
        onNodeWithText("Go to artist").tap(this); waitForIdle()
        assertEquals(before, app.player.now.value.queue)
        shot("artist")
        assertTrue(runOnUiThread { back.back() }); waitForIdle(); assertTrue(runOnUiThread { back.back() }); waitForIdle()
        onNode(hasText("Library") and hasClickAction()).assertExists()
    }

    @Test fun thePlayerPage() = shown { app, back ->
        app.pretendPlaying()
        waitUntil("the bar", 5_000) { onAllNodes(hasContentDescription("Play")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Queue").tap(this); waitForIdle(); Thread.sleep(700); shot("player-queue")
        assertTrue(runOnUiThread { back.back() }); waitForIdle(); Thread.sleep(300); shot("player")
        assertTrue(runOnUiThread { back.back() }); waitForIdle()
        onNodeWithContentDescription("Lyrics").tap(this); waitForIdle(); Thread.sleep(700); shot("player-lyrics")
        onNodeWithText(words[4]).assertExists()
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
}
