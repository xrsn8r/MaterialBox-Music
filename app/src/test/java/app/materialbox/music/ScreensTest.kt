package app.materialbox.music

import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertTextContains
import app.materialbox.music.data.Film
import app.materialbox.common.Family
import org.robolectric.Robolectric
import androidx.test.core.app.ApplicationProvider
import androidx.core.os.bundleOf
import android.os.Bundle
import android.net.Uri
import android.content.pm.SigningInfo
import android.content.pm.Signature
import android.content.pm.PackageInfo
import android.content.pm.ApplicationInfo
import android.content.ContentValues
import android.content.ContentProvider
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.hasAnyAncestor
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.swipe
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.background
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.DisposableEffect
import app.materialbox.music.ui.AlbumPage
import app.materialbox.music.ui.LocalHidden
import app.materialbox.music.ui.LocalClipPlayer
import app.materialbox.music.ui.ClipPlayer
import app.materialbox.music.data.CoverSearch
import app.materialbox.music.data.Album
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextClearance
import app.materialbox.music.data.Smart
import app.materialbox.music.data.Play
import app.materialbox.music.data.HistoryPage
import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import app.materialbox.music.connect.ConnectDevice
import app.materialbox.music.connect.ConnectState
import app.materialbox.music.data.SignInCode
import app.materialbox.music.data.Song
import app.materialbox.music.data.PlayerStyle
import app.materialbox.music.data.ThemeMode
import app.materialbox.music.player.FileSound
import app.materialbox.music.player.NowPlaying
import app.materialbox.music.player.Preset
import app.materialbox.music.ui.Actions
import app.materialbox.music.ui.AppRoot
import app.materialbox.music.ui.ArtistScreen
import app.materialbox.music.ui.FindLyrics
import app.materialbox.music.ui.LocalAppContainer
import app.materialbox.music.ui.LocalAskPasskey
import app.materialbox.music.ui.LocalOpenArtist
import app.materialbox.common.LocalSheetBackdrop
import app.materialbox.music.ui.AlbumScreen
import app.materialbox.music.ui.MusicTheme
import app.materialbox.music.ui.NowPlayingPage
import app.materialbox.common.SheetBackdrop
import app.materialbox.music.ui.SignInPage
import app.materialbox.music.ui.SongRow
import app.materialbox.music.ui.decades
import app.materialbox.music.ui.rememberPlayerSheet
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class ScreensTest {
    @get:Rule val compose = createComposeRule()

    private val names = listOf("Ivy Lane - Night Bus (2003) [FLAC]", "The Meadowlarks - Paper Boats (2019) [FLAC]", "Moss & Ferry - Low Tide (2021)", "Saltwind - Glass Hours (2015) [320]", "Orchard Radio - Third Floor (2024) [FLAC]", "Ivy Lane - Small Weather (2008) [FLAC]", "Quiet Machines - Untitled (2012)")
    private val tracks = listOf("Harbour", "Rain on the Depot", "Last Stop", "Yellow Coat", "Transfer", "Window Seat", "Night Bus", "Morning, Somewhere", "The Long Way Home")
    private val flac = javaClass.getResource("/tagged.flac")!!.readBytes()

    @Volatile private var oneSong = false
    /** TorBox answers once this is open. */
    private val gate = java.util.concurrent.CountDownLatch(1); private var held = false
    private val torbox = FakeTorBox { path, q, ex ->
        if (held) gate.await()
        when {
            path.endsWith("/edittorrent") -> ok("null")
            path.endsWith("/mylist") && oneSong -> ok("""[{"id":9,"name":"Wren Hollow - Lanterns","download_type":"torrent","created_at":"2026-01-01","cached":true,"files":[{"id":3,"name":"Wren Hollow - Lanterns/Yellow Coat.flac","size":${flac.size}}]}]""")
            path.endsWith("/mylist") -> ok(names.withIndex().joinToString(",", "[", "]") { (i, n) ->
                val songs = tracks.mapIndexed { t, s -> """{"id":$t,"name":"$n/0${t + 1} - $s.flac","size":${flac.size}}""" }
                """{"id":${i + 1},"name":"$n","download_type":"torrent","created_at":"2026-01-0${9 - i}","cached":true,"files":[${(songs + if (art(i) != null) listOf("""{"id":50,"name":"$n/cover.jpg","size":9000}""") else emptyList()).joinToString(",")}]}"""
            } )
            path == "/attic/manifest.json" -> 200 to """{"name":"The Attic","resources":["search","stream"]}"""
            path == "/shelf/manifest.json" -> 200 to """{"name":"Open Shelf","resources":["search","stream","catalog"]}"""
            path == "/crate/manifest.json" -> 200 to """{"sheem":1,"id":"com.example.crate","name":"Crate","configure":"https://example.com/setup","resources":["stream","search"]}"""
            path == "/crate/search" -> 200 to """{"tracks":[],"albums":[],"artists":[{"type":"artist","id":"w","title":"Wren Hollow","cover":"${self()}/cdn/3/50"}]}"""
            path == "/crate/artist/w" -> 200 to """{"item":{"type":"artist","id":"w","title":"Wren Hollow"},"albums":[{"type":"album","id":"l","title":"Lanterns","subtitle":"Wren Hollow","cover":"${self()}/cdn/3/50"}],"tracks":[${tracks.take(5).mapIndexed { i, t -> """{"id":"$i","title":"$t","artists":[{"name":"Wren Hollow"}],"duration":${200 + i}}""" }.joinToString(",")}]}"""
            path == "/words/manifest.json" -> 200 to """{"sheem":1,"id":"com.example.words","name":"Words","resources":["lyrics"]}"""
            path == "/new/manifest.json" -> 200 to """{"sheem":1,"id":"com.example.new","name":"My Server","resources":["stream"],"needsConfig":true,"configure":"https://example.com/setup"}"""
            path == "/other/manifest.json" -> 200 to """{"name":"Second Shelf","resources":["search","stream"]}"""
            path == "/shelf/catalog" || path == "/shelf/search" -> 200 to """{"tracks":[${tracks.take(6).mapIndexed { i, t -> """{"id":"$i","title":"$t","artist":"Wren Hollow","duration":${200 + i},"artworkURL":"${self()}/cdn/${i % 4 + 2}/50"}""" }.joinToString(",")}],"albums":[{"id":"1","title":"Lanterns","artist":"Wren Hollow","image":"${self()}/cdn/4/50"},{"id":"2","title":"Far Field","artist":"Wren Hollow","image":"${self()}/cdn/6/50"}]}"""
            path == "/shelf/album/1" -> 200 to """{"title":"Lanterns","artist":"Wren Hollow","year":2020,"tracks":[${tracks.mapIndexed { i, t -> """{"id":"$i","title":"$t","duration":${200 + i}}""" }.joinToString(",")}]}"""
            path == "/get" -> if (q["track_name"] == "Last Stop") 404 to "{}" else 200 to """{"trackName":"${q["track_name"]}","artistName":"${q["artist_name"]}","duration":${q["duration"] ?: 224},"syncedLyrics":"${words.withIndex().joinToString("\\n") { (i, w) -> "[00:%02d.00] %s".format(8 + i * 5, w) }}"}"""
            path == "/search" && "limit" !in q && "Depot" in q["q"].orEmpty() -> 200 to "[" + listOf(Triple("Rain on the Depot", 224, "Nobody waits for the last one home"), Triple("Rain on the Depot (Live)", 301, "Good evening, thank you all")).joinToString(",") { (t, s, w) ->
                """{"trackName":"$t","artistName":"The Meadowlarks","albumName":"Paper Boats","duration":$s,"syncedLyrics":"[00:02.00] $w\n[00:09.00] And the rain came down","plainLyrics":"$w\nAnd the rain came down"}""" } + "]"
            path == "/search" -> 200 to "[]"
            path == "/apple/search" && q["entity"] == "song" && "Depot" in q["term"]!! -> 200 to """{"results":[{"wrapperType":"track","trackName":"Rain on the Depot","artistName":"The Meadowlarks","collectionName":"Paper Boats","collectionId":7,"trackId":70}]}"""
            path == "/apple/search" -> 200 to """{"results":[]}"""
            path == "/search/artist" && q["q"] == "The Meadowlarks" -> 200 to """{"data":[{"id":5,"name":"The Meadowlarks","nb_fan":9,"picture_xl":"${self()}/cdn/3/50"}]}"""
            path == "/search/artist" && newOnes && q["q"] in listOf("Ivy Lane", "Saltwind") -> 200 to """{"data":[{"id":${if (q["q"] == "Saltwind") 71 else 72},"name":"${q["q"]}"}]}"""
            path == "/artist/71/albums" -> 200 to """{"data":[${new("Tall Grass", 2, "album", 4)},${new("Nightswimmers", 20, "single", 5)}]}"""
            path == "/artist/72/albums" -> 200 to """{"data":[${new("Every Lamp in the House", 0, "album", 3)},${new("Night Bus", 5, "album", 2)},${new("Salt Roads", 61, "ep", 1)}]}"""
            path == "/brainz/1/validate-token" -> 200 to if (ex.requestHeaders.getFirst("Authorization") == "Token good") """{"valid":true,"user_name":"alex"}""" else """{"valid":false}"""
            path == "/brainz/1/submit-listens" -> { heard += ex.requestBody.readBytes().decodeToString(); 200 to "{}" }
            path == "/search/artist" -> 200 to """{"data":[]}"""
            path == "/search/album" && "Nothing Like It" in q["q"].orEmpty() -> 200 to """{"data":[]}"""
            path == "/search/album" && "Paper Kites" in q["q"].orEmpty() -> 200 to """{"data":[${listOf("Paper Kites (Original Motion Picture Soundtrack)" to "Ivy Lane", "Paper Kites (Original Score)" to "Wren Hollow", "Paper Kites (Piano Covers)" to "Moss").mapIndexed { i, (t, n) -> """{"title":"$t","artist":{"name":"$n"},"record_type":"album","nb_tracks":14,"md5_image":"a","cover_big":"${self()}/cdn/${i + 2}/50"}""" }.joinToString(",")}]}"""
            path == "/artist/5/albums" -> 200 to """{"data":[${listOf("Paper Boats" to "album", "Lantern Season" to "album", "Quiet Rooms" to "album", "Undertow" to "album", "Harbour" to "single", "Kite Weather" to "ep").mapIndexed { i, (t, k) -> """{"title":"$t","release_date":"${2024 - i}-01-01","record_type":"$k","md5_image":"a","cover_big":"${self()}/cdn/${i % 4 + 2}/50"}""" }.joinToString(",")}]}"""
            path == "/artist/5/top" -> 200 to """{"data":[${listOf("Rain on the Depot", "Harbour", "Yellow Coat", "Kite Weather", "Window Seat", "Undertow").mapIndexed { i, t -> """{"title":"$t","duration":${200 + i * 9},"album":{"title":"${if (i % 2 == 0) "Paper Boats" else "Lantern Season"}","md5_image":"a","cover_medium":"${self()}/cdn/${i % 4 + 2}/50"}}""" }.joinToString(",")}]}"""
            path == "/artist/5/related" -> 200 to """{"data":[${listOf("Wren Hollow", "Saltwind", "Moss & Ferry", "Kestrel").mapIndexed { i, n -> """{"name":"$n","picture_medium":"${self()}/cdn/${i + 2}/50"}""" }.joinToString(",")}]}"""
            path == "/unison/lyrics/search" && duet -> 200 to """{"success":true,"data":[{"id":1,"song":"${q["song"]}","artist":"${q["artist"]}","format":"ttml","syncType":"richsync","effectiveScore":1,"lyrics":"<tt><body dur='224s'>${words.withIndex().joinToString("") { (i, l) ->
                // The fifth goes on while the sixth is sung.
                val pace = if (i == 4) 1.1 else 0.4; val all = l.split(" ")
                "<p begin='${8 + i * 5}' end='${8 + i * 5 + all.size * pace}' ttm:agent='v${i % 2 + 1}'>" + all.withIndex().joinToString(" ") { (n, w) -> "<span begin='${8 + i * 5 + n * pace}' end='${8 + i * 5 + (n + 1) * pace}'>$w</span>" } + "</p>" }}</body></tt>"}]}"""
            path == "/unison/lyrics/search" && byWord && q["song"] != "Last Stop" -> 200 to """{"success":true,"data":[{"id":1,"song":"${q["song"]}","artist":"${q["artist"]}","format":"ttml","syncType":"richsync","effectiveScore":1,"lyrics":"<tt><body dur='224s'>${words.withIndex().joinToString("") { (i, l) -> "<p begin='${8 + i * 5}'>" + l.split(" ").withIndex().joinToString(" ") { (n, w) -> "<span begin='${8 + i * 5 + n * 0.4}'>$w</span>" } + "</p>" }}</body></tt>"}]}"""
            path == "/sign/v1/signatures" -> 200 to """{"artist":{"name":"${q["artist"]}"},"signatures":[{"asset":{"url":"${self()}/sign/${if (q["artist"] == "Nobody Special") "Nobody_Special_signature.svg" else "The%20Meadowlarks.png"}"}}]}"""
            path.startsWith("/sign/The") -> 200 to scribble
            path.startsWith("/sign/Nobody") -> 200 to """<svg xmlns="http://www.w3.org/2000/svg" width="300" height="120" viewBox="0 0 300 120"><path d="M20 90C40 0 60 0 60 95C90 40 110 40 110 95C150 10 190 10 180 95C220 60 240 70 280 50" fill="none" stroke="#000" stroke-width="5"/></svg>"""
            path == "/ai/key" -> 200 to """{"data":{}}"""
            path == "/ai/models" -> 200 to """{"data":[{"id":"~a/quick-latest","name":"Example: Quick Latest","pricing":{"prompt":"0.0000005","completion":"0.000002"}},{"id":"~b/deep-latest","name":"Sample: Deep Latest","pricing":{"prompt":"0.000003","completion":"0.000015"}},{"id":"c/small:free","name":"Demo: Small","pricing":{"prompt":"0","completion":"0"}}]}"""
            path == "/ai/chat/completions" -> 200 to """{"choices":[{"finish_reason":"stop","message":{"content":"{\"name\":\"Rain on glass\",\"songs\":[${
                listOf("Harbour" to "Ivy Lane", "Rain on the Depot" to "Saltwind", "Yellow Coat" to "Orchard Radio", "Window Seat" to "The Meadowlarks", "Night Bus" to "Moss & Ferry", "Paper Crown" to "Kestrel")
                    .joinToString(",") { (t, a) -> """{\"title\":\"$t\",\"artist\":\"$a\"}""" }}]}"}}]}"""
            path == "/embed/playlist/1234567890123456789012" -> 200 to """<script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"state":{"data":{"entity":{"name":"Late trains","coverArt":{"sources":[]},"trackList":[${
                listOf(Triple("Harbour", "Ivy Lane", 0), Triple("Rain on the Depot", "Wren Hollow", 201), Triple("Yellow Coat - Live", "Wren Hollow", 288), Triple("Last Stop", "Saltwind", 0), Triple("Paper Crown", "Kestrel", 190))
                    .joinToString(",") { (t, a, d) -> """{"uri":"spotify:track:$t","title":"$t","subtitle":"$a","duration":${d * 1000}}""" }}]}}}}}}</script>"""
            path.endsWith("/createtorrent") -> ok("""{"torrent_id":90}""")
            path.endsWith("/checkcached") -> ok("""[{"hash":"x"}]""")
            path.endsWith("/requestdl") -> ok("\"${self()}/cdn/${q["torrent_id"]}/${q["file_id"]}\"")
            // Its tags would name it after the sample file.
            path.startsWith("/cdn/9/") -> 404 to ""
            path.startsWith("/cdn/") -> { val (id, file) = path.removePrefix("/cdn/").split('/').map { it.toInt() }; if (file == 50) 200 to art(id - 1)!! else 200 to flac }
            else -> no(404, "NOT_FOUND")
        }
    }
    private fun self(): String = torbox.url
    private val words = listOf("Streetlights hum on the empty road", "I count the windows going by", "Somebody left a paper crown", "", "And the rain came down on the depot", "The rain came down on me", "Nobody waits for the last one home", "But I will, but I will", "Oh, I will")
    /** The covers of albums 1 to 5. Album 0's is inside its songs, and album 6 has none of its own. */
    private fun art(i: Int): ByteArray? = if (i !in 1..5) null else System.getenv("MB_ART")?.let { File(it, "c$i.jpg").readBytes() } ?: plainCover
    private lateinit var plainCover: ByteArray
    private lateinit var scribble: ByteArray
    /** Whether two of the artists put out something lately. */
    private var newOnes = false
    private val heard = java.util.concurrent.CopyOnWriteArrayList<String>()
    private fun new(title: String, daysAgo: Long, kind: String, cover: Int) = """{"title":"$title","release_date":"${java.time.LocalDate.now().minusDays(daysAgo)}","record_type":"$kind","md5_image":"a","cover_big":"${self()}/cdn/$cover/50"}"""
    /** Whether it has a song for two. */
    @Volatile private var duet = false
    /** Whether the second lyrics collection has times for every word. */
    private var byWord = false

    private val container by lazy { AppContainer(RuntimeEnvironment.getApplication(), Services(torbox.url, torbox.url, torbox.url, torbox.url + "/unison", torbox.url + "/sign", torbox.url, torbox.url + "/ai", torbox.url + "/brainz", torbox.url + "/apple"), connectPlayer = false) }
    /** The first use of pictures has to be on the main thread, or Robolectric's graphics abort the process. */
    @Before fun warmUp() {
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(java.nio.ByteBuffer.allocateDirect(4))
        // There's no service here to play with.
        shadowOf(RuntimeEnvironment.getApplication()).declareComponentUnbindable(android.content.ComponentName(RuntimeEnvironment.getApplication(), app.materialbox.music.player.PlaybackService::class.java))
        // Black on white with wide edges, like a scan.
        scribble = ByteArrayOutputStream().also { out ->
            val page = Bitmap.createBitmap(900, 500, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }
            val path = android.graphics.Path().apply { moveTo(180f, 300f); cubicTo(200f, 60f, 260f, 60f, 250f, 320f); cubicTo(300f, 180f, 330f, 190f, 340f, 300f); cubicTo(380f, 210f, 420f, 220f, 400f, 300f); cubicTo(470f, 190f, 500f, 230f, 480f, 300f); cubicTo(560f, 90f, 600f, 90f, 560f, 310f); cubicTo(640f, 230f, 660f, 260f, 740f, 220f) }
            android.graphics.Canvas(page).drawPath(path, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = 9f; strokeCap = android.graphics.Paint.Cap.ROUND })
            page.compress(Bitmap.CompressFormat.PNG, 100, out)
        }.toByteArray()
        plainCover = ByteArrayOutputStream().also { Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF336699.toInt()) }.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }
    @After fun stop() {
        // Kept from one test to the next otherwise.
        kotlinx.coroutines.runBlocking { container.settings.setStyle(app.materialbox.music.data.AppStyle.MATERIAL) }
        gate.countDown(); container.scope.cancel(); torbox.close()
    }

    private fun shot(name: String, top: Boolean = false) {
        val dir = System.getenv("MB_SHOTS") ?: return
        val bmp = (if (top) compose.onNode(androidx.compose.ui.test.isDialog()) else compose.onAllNodes(isRoot()).onFirst()).captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private var blackTheme = false
    private fun show(mode: ThemeMode = ThemeMode.DARK, content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalAppContainer provides container, LocalSheetBackdrop provides remember { SheetBackdrop() }) { val style = container.settings.prefs.collectAsState().value?.style ?: app.materialbox.music.data.AppStyle.MATERIAL; MusicTheme(mode, blackTheme, style) { Surface(Modifier.fillMaxSize()) { content() } } }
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

    /** Shows an album at the top of Home, from its card there, and then opens it. */
    private fun card(title: String) = repeat(2) { tapCard(title) }
    private fun tapCard(title: String) {
        // The first row on Home that goes sideways.
        val row = hasScrollToNodeAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)
        compose.onAllNodes(row).onFirst().performScrollToNode(hasText(title)); settle()
        compose.onAllNodes(hasText(title) and hasAnyAncestor(row)).onFirst().performClick(); compose.mainClock.advanceTimeBy(1_500); settle()
    }

    /** Opens a group on the settings page. */
    private fun open(group: String) { compose.onNode(hasText(group) and hasClickAction()).performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; compose.waitForIdle(); compose.mainClock.advanceTimeBy(600); settle() }

    @Test fun settingsInGroups() {
        show { AppRoot(signedIn = true) }
        signIn()
        compose.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick(); settle(); shot("settings")
        listOf("TorBox", "Addons", "Sync", "Downloads and storage", "Playback", "Covers and lyrics", "ListenBrainz", "AI", "Appearance", "Updates").forEach { compose.onNode(hasText(it) and hasClickAction()).assertExists() }
        listOf("Refresh library", "Endless queue", "LRCLIB", "Pure black", "Only on Wi-Fi", "Check for updates").forEach { assertTrue(it, compose.onAllNodesWithText(it).fetchSemanticsNodes().isEmpty()) }
        open("Playback"); compose.onNodeWithText("Endless queue").assertExists(); compose.onNodeWithText("Listening history").performScrollTo().assertIsDisplayed(); shot("settings-playback")
        open("Playback"); assertTrue(compose.onAllNodesWithText("Endless queue").fetchSemanticsNodes().isEmpty())
        // Opening one that's low on the page brings what's in it up, above the bar.
        compose.onNode(hasText("ListenBrainz") and hasClickAction()).performScrollTo(); settle(); val before = compose.onNode(hasText("ListenBrainz") and hasClickAction()).fetchSemanticsNode().boundsInRoot.top
        compose.onNode(hasText("ListenBrainz") and hasClickAction()).performClick(); compose.mainClock.advanceTimeBy(1_500); settle(); shot("settings-into-view")
        val after = compose.onNode(hasText("ListenBrainz") and hasClickAction()).fetchSemanticsNode().boundsInRoot.top; assertTrue("$before $after", after < before - 100); compose.onNodeWithText("Get your token").assertIsDisplayed(); open("ListenBrainz")
        open("Covers and lyrics"); compose.onNodeWithText("Unison").performScrollTo(); settle(); shot("settings-lyrics"); open("Covers and lyrics")
        open("Downloads and storage"); compose.onNodeWithText("Only on Wi-Fi").performScrollTo(); settle(); shot("settings-storage"); open("Downloads and storage")
        open("Appearance"); compose.onNodeWithText("Pure black").performScrollTo().performClick(); until { compose.waitForIdle(); container.settings.prefs.value?.pureBlack == true }; settle(); shot("settings-look")
        open("Updates"); compose.onNodeWithText("Check for updates").performScrollTo().assertIsDisplayed()
    }

    @Test fun newReleases() {
        newOnes = true
        show { AppRoot(signedIn = true) }
        signIn()
        until { compose.waitForIdle(); container.newReleases.found.value.size == 5 && !container.newReleases.busy.value }; settle()
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("New releases")); compose.onAllNodes(hasScrollToNodeAction()).onFirst().performTouchInput { swipeUp(centerY, centerY - 700f, 400) }; settle(); shot("home-releases")
        assertEquals("What you have isn't offered", listOf("Every Lamp in the House", "Tall Grass", "Nightswimmers", "Salt Roads"), container.newReleases.found.value.map { it.title } - "Night Bus")
        compose.onNodeWithText("See all").performClick(); settle(); compose.mainClock.advanceTimeBy(1_500); settle()
        shows("This week"); shows("Tall Grass"); shot("releases"); assertTrue(compose.onAllNodes(hasText("In your library", substring = true)).fetchSemanticsNodes().isNotEmpty())
        // Without an addon there's still the artist.
        compose.onNodeWithText("Tall Grass").performClick(); settle(); compose.mainClock.advanceTimeBy(1_500); until { compose.waitForIdle(); compose.onAllNodesWithText("This week").fetchSemanticsNodes().isEmpty() && compose.onAllNodesWithText("Saltwind").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun cleaningUpFromSettings() {
        show { AppRoot(signedIn = true) }
        signIn()
        compose.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick(); settle()
        open("TorBox"); compose.onNodeWithText("Clean up").performScrollTo().performClick(); settle(); compose.mainClock.advanceTimeBy(1_500); settle()
        until { compose.waitForIdle(); container.cleanUp.state.value.left == 0 }; settle(); shot("clean-up")
        assertTrue(compose.onAllNodesWithText("Clean up").fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun correctingAnAlbum() {
        show { val state = container.library.state.collectAsState().value; state.albums.firstOrNull { it.songs[0].id.startsWith("torrent:1:") }?.let { a -> androidx.compose.runtime.key(a.id) { app.materialbox.music.ui.EditAlbum(a) {} } } }
        container.scope.launch { container.signIn("tok") }; until { compose.waitForIdle(); compose.onAllNodesWithText("Edit album").fetchSemanticsNodes().isNotEmpty() }; settle(); shot("edit-album")
        compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[1].performTextReplacement("Saltwind"); compose.onNodeWithText("Save").performScrollTo().performClick()
        until { compose.waitForIdle(); container.library.state.value.albums.any { it.songs[0].id.startsWith("torrent:1:") && it.artist == "Saltwind" } }
    }

    @Test fun connectingListenBrainz() {
        show { AppRoot(signedIn = true) }
        signIn(); listenedForAges()
        compose.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick(); settle()
        open("ListenBrainz"); compose.onNodeWithText("Get your token").performScrollTo(); shot("brainz")
        fun enter(token: String) { compose.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextReplacement(token); compose.onNodeWithText("Connect").performScrollTo().performClick() }
        enter("wrong"); until { compose.waitForIdle(); compose.onAllNodesWithText("ListenBrainz doesn't know this token.").fetchSemanticsNodes().isNotEmpty() }
        enter("good"); until { compose.waitForIdle(); container.settings.prefs.value?.brainzUser == "alex" }; settle()
        compose.onNodeWithText("Send my earlier listening").performScrollTo(); settle(); shot("brainz-connected")
        assertTrue("Nothing is sent unasked", heard.isEmpty())
        compose.onNodeWithText("Send my earlier listening").performClick(); until { heard.isNotEmpty() && container.brainz.state.value.waiting == 0 }; assertTrue(heard.size > 5)
        compose.onNodeWithText("Remove").performScrollTo().performClick(); until { compose.waitForIdle(); container.settings.prefs.value?.brainzToken == null }; settle(); compose.onNodeWithText("Get your token").assertExists()
    }

    @Test fun makingAPlaylist() {
        val table = java.io.File.createTempFile("playlist", ".csv"); var asked = ""
        val system = object : androidx.activity.result.ActivityResultRegistryOwner { override val activityResultRegistry = object : androidx.activity.result.ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: androidx.activity.result.contract.ActivityResultContract<I, O>, input: I, options: androidx.core.app.ActivityOptionsCompat?) { asked = "$input"; dispatchResult(requestCode, android.app.Activity.RESULT_OK, android.content.Intent().setData(android.net.Uri.fromFile(table))) }
        } }
        show { androidx.compose.runtime.CompositionLocalProvider(androidx.activity.compose.LocalActivityResultRegistryOwner provides system) { AppRoot(signedIn = true) } }
        signIn()
        fun text(t: String) = compose.onAllNodesWithText(t).onLast()
        fun wait(t: String) = until { compose.waitForIdle(); compose.mainClock.advanceTimeBy(100); compose.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasContentDescription("Library") or hasText("Library")).performClick(); settle()
        compose.onNode(hasText("Playlists") and hasClickAction()).performScrollTo().performClick(); settle(); shot("playlists-none")
        // Asking for the name is left to the Windows app's tests: a dialog with a text field never comes to rest here.
        compose.onNodeWithText("New playlist").assertIsDisplayed(); compose.runOnUiThread { container.playlists.make("Late trains") }
        wait("Late trains"); text("Late trains").performClick(); wait("No songs in it yet"); compose.mainClock.advanceTimeBy(1_500); settle(); shot("playlist-empty")
        val lists = container.playlists; fun titles() = lists.all.value.first { it.name == "Late trains" }.entries.map { it.title }
        // From the menu of a song, and a whole album at once.
        val album = container.library.state.value.albums.first { it.title == "Paper Boats" }
        fun back() { compose.onAllNodesWithContentDescription("Back").onLast().performScrollTo().performClick(); settle(); compose.mainClock.advanceTimeBy(1_000); settle() }
        back(); compose.onNode(hasContentDescription("Home") or hasText("Home")).performClick(); settle()
        // The pill shows it, and its title opens it.
        card("Paper Boats"); wait("Rain on the Depot"); compose.mainClock.advanceTimeBy(1_500); settle(); shot("album-add")
        compose.onNodeWithContentDescription("Options for Rain on the Depot").performScrollTo().performClick(); settle()
        text("Add to playlist").performClick(); wait("Late trains"); compose.mainClock.advanceTimeBy(1_000); settle()
        text("Late trains").performClick(); until { compose.waitForIdle(); titles() == listOf("Rain on the Depot") }; settle()
        compose.mainClock.advanceTimeBy(1_000); settle()
        compose.onAllNodesWithContentDescription("Add to playlist").onLast().performScrollTo().performClick(); wait("Late trains"); compose.mainClock.advanceTimeBy(1_000); settle(); text("Late trains").performClick()
        until { compose.waitForIdle(); titles().size == album.songs.size }; compose.mainClock.advanceTimeBy(1_000); settle()

        back(); compose.onNode(hasContentDescription("Library") or hasText("Library")).performClick(); wait("Late trains"); settle()
        if (compose.onAllNodesWithContentDescription("Playlist options").fetchSemanticsNodes().isEmpty()) { text("Late trains").performClick(); settle() }
        compose.mainClock.advanceTimeBy(1_500); settle(); shot("playlist-own")
        compose.onNodeWithContentDescription("Playlist options").performClick(); settle(); text("Edit songs").performClick(); wait("Done"); settle(); shot("playlist-edit")
        val before = titles()
        compose.onNodeWithContentDescription("Drag ${before[0]}").performTouchInput { down(center); repeat(20) { moveBy(androidx.compose.ui.geometry.Offset(0f, 64.dp.toPx() * 2.1f / 20)) } }; compose.mainClock.advanceTimeBy(300); settle(); shot("playlist-drag")
        assertEquals("Only once it's let go", before, titles())
        compose.onNodeWithContentDescription("Drag ${before[0]}").performTouchInput { up() }; compose.mainClock.advanceTimeBy(800); settle()
        assertEquals(listOf(before[1], before[2], before[0]) + before.drop(3), titles())
        compose.onNodeWithContentDescription("Remove ${before[1]}").performClick(); settle(); assertEquals(listOf(before[2], before[0]) + before.drop(3), titles())
        text("Done").performClick(); settle(); compose.onNodeWithContentDescription("Playlist options").assertIsDisplayed()
        compose.onNodeWithContentDescription("Playlist options").performClick(); settle(); shot("playlist-menu"); text("Export to CSV").performClick()
        until { compose.waitForIdle(); table.length() > 0 }; assertEquals("Late trains.csv", asked); assertEquals(titles(), table.readLines().drop(1).map { if (it[0] == '"') it.drop(1).substringBefore('"') else it.substringBefore(',') })
    }

    @Test fun whatWasListenedTo() {
        show { AppRoot(signedIn = true) }
        signIn()
        compose.onNodeWithContentDescription("Listening history").performClick(); shows("Nothing here yet"); shot("history-none")
        val albums = container.library.state.value.albums
        compose.runOnUiThread {
            for ((a, times) in listOf(1 to 5, 2 to 3, 3 to 2, 0 to 1)) repeat(times) { t -> albums[a].songs.take(7 - t).forEach { container.history.played(it, 204_000) } }
            container.history.played(Song("torrent:77:1", "Paper Crown", "Kestrel", "gone", "Small Hours", null, null, "FLAC", 1), 190_000)
        }
        until { compose.waitForIdle(); compose.onAllNodesWithText(" plays  ·  ", substring = true).fetchSemanticsNodes().isNotEmpty() }; settle(); shot("history")
        compose.onNodeWithText("30 days").assertIsDisplayed(); compose.onNodeWithText("Artists").assertExists()
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Recently played")); settle(); shot("history-more")
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToIndex(0); settle(); compose.onNodeWithContentDescription("Back").performClick(); settle(); compose.mainClock.advanceTimeBy(1_000); settle()
        compose.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick(); settle(); open("Playback")
        compose.onNodeWithText("Clear history").performScrollTo().performClick(); shows("Clear your listening history?"); compose.onNodeWithText("Clear").performClick()
        until { compose.waitForIdle(); container.history.pages.value.isEmpty() }
    }

    /** Two years of listening, the newest play a few hours ago. */
    private fun listenedForAges() {
        val songs = container.library.state.value.albums.flatMap { it.songs }
        val day = 24 * 60 * 60_000L; val now = System.currentTimeMillis()
        val plays = (0 until 700).flatMap { d -> List(1 + d * 7 % 5) { n -> Play(now - d * day - n * 200_000L - 3 * 3_600_000L, songs[(d * n + d % 11) % songs.size].copy(durationMs = 204_000)) } }
        compose.runOnUiThread { container.history.merge(plays.chunked(50).mapIndexed { i, p -> HistoryPage("p$i", p) }, emptySet()) }
    }

    @Test fun playlistsThatFillThemselves() {
        show { AppRoot(signedIn = true) }
        signIn(); listenedForAges()
        until { compose.waitForIdle(); container.made.value?.lists?.get(Smart.REPEAT).orEmpty().size > 20 }; settle(); shot("home-for-you")
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("For you")); settle(); shot("home-for-you-2")
        compose.onAllNodesWithText("On repeat").onFirst().performClick(); settle(); compose.mainClock.advanceTimeBy(1_500); settle()
        shows("What you've played most in the last 30 days"); shot("smart-repeat")
        assertTrue(container.made.value!!.lists.getValue(Smart.REPEAT).size > 20)
        compose.onNodeWithContentDescription("Back").performClick(); settle(); compose.mainClock.advanceTimeBy(1_000); settle()
        compose.onNode(hasContentDescription("Library") or hasText("Library")).performClick(); settle(); compose.onNodeWithText("Playlists").performClick(); settle()
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Not played yet")); settle(); shot("library-smart")
    }

    @Test fun aYearInMusic() {
        show { AppRoot(signedIn = true) }
        signIn(); listenedForAges()
        val year = java.time.LocalDate.now().year - 1
        compose.onNodeWithContentDescription("Listening history").performClick(); settle()
        until { compose.waitForIdle(); compose.onAllNodesWithText("$year").fetchSemanticsNodes().isNotEmpty() || compose.onAllNodesWithText("Your $year").fetchSemanticsNodes().isNotEmpty() }; settle(); shot("history-years")
        (if (compose.onAllNodesWithText("$year").fetchSemanticsNodes().isNotEmpty()) compose.onNodeWithText("$year") else compose.onNodeWithText("Your $year")).performClick(); settle()
        fun page(n: Int, text: String) { until { compose.waitForIdle(); compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }; compose.mainClock.advanceTimeBy(2_500); settle(); compose.onNodeWithContentDescription("Page $n of 7").assertExists(); shot("recap-$n") }
        page(1, "Your\n$year")
        for ((n, text) in listOf(2 to "You listened for", 3 to "Nobody was played more than", 4 to "Your top songs", 5 to "The album you kept coming back to", 6 to "Your time for music is", 7 to "in music")) {
            compose.onAllNodes(androidx.compose.ui.test.hasClickAction() and androidx.compose.ui.test.SemanticsMatcher("goes on") { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.label == "Next page" }).onFirst().performTouchInput { down(androidx.compose.ui.geometry.Offset(width - 8f, height / 2f)); up() }
            compose.mainClock.advanceTimeBy(1_000); page(n, text)
            if (n == 4) { compose.onNodeWithText("Save as playlist").performClick(); until { container.playlists.all.value.any { it.name == "Top songs $year" && it.entries.size > 20 } } }
        }
        // The picture another app gets.
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        compose.onNodeWithText("Share").performClick(); var sent: android.content.Intent? = null
        compose.mainClock.advanceTimeByFrame(); compose.onAllNodes(isRoot()).onFirst().captureToImage() // Draws it.
        until { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle(); sent = org.robolectric.Shadows.shadowOf(app).nextStartedActivity ?: sent; sent != null }
        val inner = sent!!.getParcelableExtra(android.content.Intent.EXTRA_INTENT, android.content.Intent::class.java)!!
        val uri = inner.getParcelableExtra(android.content.Intent.EXTRA_STREAM, android.net.Uri::class.java)!!; assertEquals("content", uri.scheme); assertEquals("image/png", app.contentResolver.getType(uri))
        val bytes = app.contentResolver.openInputStream(uri)!!.use { it.readBytes() }; val picture = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size); assertEquals(1080, picture.width)
        File(System.getenv("MB_SHOTS") ?: app.cacheDir.path, "recap-shared.png").writeBytes(bytes)
        compose.onNodeWithContentDescription("Close").performClick(); settle()
    }

    @Test fun soundSettings() {
        container.scope.launch { container.signIn("tok") }
        show { AppRoot(signedIn = true) }; settle()
        compose.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick(); settle(); open("Playback"); shot("settings-sound")
        compose.onNodeWithText("Automix").performScrollTo().performClick(); until { compose.waitForIdle(); container.settings.prefs.value?.beatMix == true }; settle(); compose.onNodeWithText("Automatic").assertExists(); shot("settings-automix")
        compose.onNodeWithText("Automix").performClick(); until { compose.waitForIdle(); container.settings.prefs.value?.beatMix == false }
        compose.onNodeWithText("Even volume").performClick(); until { compose.waitForIdle(); container.settings.prefs.value?.evenVolume == false }
        compose.onNodeWithText("Listening history").performScrollTo(); compose.onNodeWithContentDescription("Crossfade").assert(hasStateDescription("Off")).performTouchInput { down(Offset(width * 0.05f, height / 2f)); repeat(10) { moveBy(Offset(width / 20f, 0f)) }; up() }
        settle(); val pulled = container.settings.prefs.value?.crossfade; assertTrue("$pulled", pulled in 4..7)
        // Six seconds exactly, the way a screen reader sets it.
        compose.onNodeWithContentDescription("Crossfade").performSemanticsAction(SemanticsActions.SetProgress) { it(6f) }
        until { compose.waitForIdle(); container.settings.prefs.value?.crossfade == 6 }; settle(); compose.onNodeWithText("6 s").assertIsDisplayed(); compose.onNodeWithContentDescription("Crossfade").assert(hasStateDescription("6 seconds")); shot("settings-crossfade")
        compose.onNodeWithText("Listening history").performScrollTo(); settle(); compose.onNodeWithText("Off on this phone").performClick(); compose.mainClock.advanceTimeBy(1_000); settle()
        compose.onNodeWithText("Warm").performScrollTo().performClick(); until { compose.waitForIdle(); container.settings.prefs.value?.equalizer?.preset == Preset.WARM }
        // Up with a finger, without the sheet coming along.
        compose.onNodeWithContentDescription("400 hertz").performTouchInput { down(center); repeat(10) { moveBy(Offset(0f, 12f)) }; up() }; settle()
        assertTrue("${container.sound.equalizer.value}", container.sound.equalizer.value.gains[2] < 0f); compose.onNodeWithText("Warm").assertIsDisplayed()
        until { compose.waitForIdle(); container.settings.prefs.value?.equalizer?.preset == null }
        compose.onNodeWithText("Your own on this phone").assertExists()
    }

    @Test fun theSleepTimer() {
        container.scope.launch { container.signIn("tok") }
        until { container.library.state.value.albums.size == names.size }
        val songs = container.library.state.value.albums[1].songs.map { it.id }
        container.own.pretend(NowPlaying(songs, 1, durationMs = 224_000), positionMs = 0)
        show { AppRoot(signedIn = true) }; settle(); compose.onNodeWithText("Rain on the Depot").performClick(); compose.mainClock.advanceTimeBy(1_000); settle()
        compose.onAllNodesWithContentDescription("More", substring = true).onLast().performClick(); settle()
        compose.onNodeWithText("Sleep timer").performClick(); compose.mainClock.advanceTimeBy(1_000); settle()
        compose.onNodeWithText("30 minutes").performClick(); until { compose.waitForIdle(); container.connect.sleep.value != null }
        compose.mainClock.advanceTimeBy(1_000); settle(); compose.onNodeWithText("Stops in 30 min").assertIsDisplayed(); shot("sleep-on")
        compose.onNodeWithText("Stops in 30 min").performClick(); compose.mainClock.advanceTimeBy(1_000); settle()
        compose.onNodeWithText("Turn off").performClick(); until { compose.waitForIdle(); container.connect.sleep.value == null }; settle()
        assertTrue(compose.onAllNodesWithText("Stops in", substring = true).fetchSemanticsNodes().isEmpty())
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
        until { compose.onAllNodesWithContentDescription("Listening history").fetchSemanticsNodes().isNotEmpty() }; settle()
        shot("home")
        compose.onNodeWithText("Library").let { compose.onNode(hasContentDescription("Library") or hasText("Library")).performClick() }
        compose.waitForIdle(); settle(); shot("library")
        // The real title came out of the song itself, not the folder's name.
        until { compose.waitForIdle(); compose.onAllNodesWithText("Night Bus (Remastered)").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Artists").performClick(); compose.waitForIdle(); shot("artists")
        compose.onNodeWithText("Ivy Lane").performClick(); compose.waitForIdle(); shows("Small Weather"); shot("artist")
        // On a slow computer the list before it can still be on its way out, with the same names on it.
        runCatching { until { compose.mainClock.advanceTimeBy(100); compose.waitForIdle(); compose.onAllNodesWithText("Night Bus (Remastered)").fetchSemanticsNodes().size == 1 } }.onFailure {
            shot("stuck"); throw AssertionError("STUCK " + compose.onAllNodesWithText("Night Bus (Remastered)").fetchSemanticsNodes().map { n -> n.boundsInRoot } + " albums " + container.library.state.value.albums.map { a -> a.title + "/" + a.artist }, it)
        }
        compose.onNodeWithText("Night Bus (Remastered)").performClick(); compose.waitForIdle(); settle()
        compose.onNodeWithText("Harbour").assertExists(); compose.mainClock.advanceTimeBy(1_500); settle(); shot("album")
    }

    @Test fun sharesAppleMusicLinks() {
        fun wait(t: String) = until { compose.waitForIdle(); compose.mainClock.advanceTimeBy(100); compose.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }
        show { AppRoot(signedIn = true) }
        signIn(); wait("Paper Boats")
        card("Paper Boats"); wait("Rain on the Depot"); compose.mainClock.advanceTimeBy(1_500); settle(); shot("album-share")
        container.own.pretend(NowPlaying(container.library.state.value.albums.first { it.title == "Paper Boats" }.songs.map { it.id }, 1, playing = false, durationMs = 224_000)); settle(); compose.mainClock.advanceTimeBy(1_000); settle(); shot("album-mini")
        val app = shadowOf(RuntimeEnvironment.getApplication())
        fun sent(): android.content.Intent {
            var chooser: android.content.Intent? = null
            until { compose.waitForIdle(); chooser = app.nextStartedActivity; chooser != null }
            return chooser!!.getParcelableExtra(android.content.Intent.EXTRA_INTENT, android.content.Intent::class.java)!!
        }
        compose.onAllNodesWithContentDescription("Options for Rain on the Depot").onFirst().performScrollTo().performClick(); settle()
        compose.onNodeWithText("Share Apple Music link").performClick()
        sent().let { assertEquals("https://music.apple.com/album/7?i=70", it.getStringExtra(android.content.Intent.EXTRA_TEXT)); assertEquals("Rain on the Depot", it.getStringExtra(android.content.Intent.EXTRA_TITLE)); assertEquals("text/plain", it.type) }
        settle(); compose.onNodeWithContentDescription("Share Apple Music link").performScrollTo().performClick()
        // This album isn't found, so it's a search.
        assertEquals("https://music.apple.com/search?term=The%20Meadowlarks%20Paper%20Boats", sent().getStringExtra(android.content.Intent.EXTRA_TEXT))
        assertEquals("No exact match, so this link opens a search", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
    }

    @Test fun playlistPagesAreTheColourOfTheirCovers() {
        var id by mutableStateOf("")
        show { if (id.isNotEmpty()) androidx.compose.runtime.key(id) { app.materialbox.music.ui.PlaylistScreen(id, PaddingValues(), Actions({}, {}, { _, _, _ -> }), {}) } }
        container.scope.launch { container.signIn("tok") }; until { container.library.state.value.albums.size == names.size }
        val albums = container.library.state.value.albums
        listOf("Four corners" to albums.take(4), "The other way round" to albums.drop(2).take(4), "Only one" to albums.takeLast(1)).forEachIndexed { i, (name, from) ->
            val list = container.playlists.make(name, from.flatMap { it.songs.take(2) }); id = list
            until { compose.waitForIdle(); compose.mainClock.advanceTimeBy(200); compose.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty() }
            settle(); compose.mainClock.advanceTimeBy(1_500); settle(); shot("list-$i")
            compose.onNodeWithText("${from.size * 2} songs", substring = true).assertIsDisplayed(); compose.onNodeWithContentDescription("Shuffle").assertIsDisplayed()
        }
    }

    @Test fun albumPagesAreTheColourOfTheirCover() {
        var id by mutableStateOf("")
        show { if (id.isNotEmpty()) androidx.compose.runtime.key(id) { AlbumScreen(id, PaddingValues(), Actions({}, {}, { _, _, _ -> }), {}) } }
        container.scope.launch { container.signIn("tok") }; until { container.library.state.value.albums.size == names.size }
        listOf("Paper Boats", "Glass Hours", "Low Tide", "Third Floor").forEach { t ->
            id = container.library.state.value.albums.first { it.title == t }.id
            until { compose.waitForIdle(); compose.mainClock.advanceTimeBy(200); compose.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }
            settle(); compose.mainClock.advanceTimeBy(1_500); settle(); shot("tone-${t.replace(' ', '-')}")
        }
        // Another one by the same artist is at the end.
        id = container.library.state.value.albums.first { it.title == "Night Bus" || it.title == "Small Weather" }.id; settle()
        compose.onNode(androidx.compose.ui.test.hasScrollToNodeAction() and androidx.compose.ui.test.hasAnyDescendant(hasText("Harbour"))).performScrollToNode(hasText("More by Ivy Lane")); compose.mainClock.advanceTimeBy(1_500); settle()
        compose.onNodeWithText("9 songs", substring = true).assertExists(); compose.mainClock.advanceTimeBy(1_500); settle(); shot("tone-end")
    }

    @Test fun theMiniPlayerSitsAboveTheTabsAndOpens() {
        show { AppRoot(signedIn = true) }
        signIn()
        val songs = container.library.state.value.albums[1].songs.map { it.id }
        container.own.pretend(NowPlaying(songs, 1, playing = false, durationMs = 224_000))
        settle(); shot("mini")
        compose.onNodeWithText("Rain on the Depot").performClick()
        compose.mainClock.advanceTimeBy(1_000); settle()
        compose.onNodeWithContentDescription("Close player").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(1_500); settle()
        assertTrue(compose.onAllNodes(hasContentDescription("Close player")).fetchSemanticsNodes().isEmpty())
        compose.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick(); settle(); open("TorBox")
        compose.onNodeWithText("Keep my music in Airlock").performClick()
        until { compose.waitForIdle(); torbox.asked.any { it.startsWith("PUT") } && !container.airlock.state.value.moving }
        settle(); compose.onNodeWithText("New ones follow by themselves.", substring = true).assertExists(); shot("settings-airlock")
        torbox.asked.clear(); compose.onNodeWithText("Empty the Airlock").performScrollTo().performClick(); settle(); shows("Empty the Airlock?")
        compose.onNodeWithText("Empty it").performClick()
        until { compose.waitForIdle(); torbox.asked.any { it.startsWith("PUT") } && container.airlock.state.value.left == null && container.settings.prefs.value?.airlock == false }
        settle()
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

    @Test fun importingAPlaylist() {
        show { AppRoot(signedIn = true) }
        signIn()
        container.scope.launch { container.addons.install("${torbox.url}/shelf/manifest.json") }
        until { container.addons.installed.value.isNotEmpty() }
        container.incoming.value = app.materialbox.music.data.Addition.parse("https://open.spotify.com/playlist/1234567890123456789012?si=x")
        shows("Import playlist"); settle(); shot("spotify-add")
        compose.onNodeWithText("Import playlist").performClick()
        until { compose.waitForIdle(); container.playlists.all.value.singleOrNull()?.looking == 0 }
        val p = container.playlists.all.value.single()
        assertEquals(listOf(true, true, false, true, false), p.entries.map { it.song != null })
        shows("2 songs aren't certain"); compose.mainClock.advanceTimeBy(1_500); settle(); shot("playlist")
        compose.onAllNodesWithText("Choose").onFirst().performClick()
        shows("Which one is it?  1 of 2"); compose.mainClock.advanceTimeBy(1_000); settle()
        compose.onNodeWithText("Search for it").performTextInput("window"); until { compose.waitForIdle(); compose.mainClock.advanceTimeBy(600); compose.onAllNodesWithText("Window Seat").fetchSemanticsNodes().isNotEmpty() }
        settle()
        compose.onAllNodesWithText("Window Seat").onFirst().performClick()
        until { compose.waitForIdle(); container.playlists.all.value.single().entries[2].song?.title == "Window Seat" }
        compose.onNodeWithText("Leave it out").performClick()
        until { compose.waitForIdle(); container.playlists.all.value.single().entries.size == 4 }
        assertTrue(container.playlists.all.value.single().unsure.isEmpty())
    }

    @Test fun thePinnedGrid() {
        val lists = listOf("Late trains", "Sunday morning coffee and rain", "Gym", "Road trip", "Old favourites").withIndex()
            .joinToString(",", "[", "]") { (i, n) -> """{"id":"p$i","name":"$n","cover":"${torbox.url}/cdn/${i + 1}/50"}""" }
        java.io.File(RuntimeEnvironment.getApplication().filesDir, "playlists.json").writeText(lists)
        show { AppRoot(signedIn = true) }
        signIn()
        until { container.playlists.all.value.size == 5 && container.library.state.value.songs.isNotEmpty() }
        container.liked.toggle(container.library.state.value.songs.values.first())
        compose.onNode(hasContentDescription("Library") or hasText("Library")).performClick(); settle()
        shows("Late trains"); assertTrue(compose.onAllNodesWithText("Old favourites").fetchSemanticsNodes().isEmpty())
        shot("library-pinned")
        compose.onNodeWithText("Gym").performTouchInput { longClick() }; settle(); shot("library-unpin")
        compose.onNodeWithText("Unpin from Library").performClick(); settle()
        assertTrue(compose.onAllNodesWithText("Gym").fetchSemanticsNodes().isEmpty()); shot("library-three")
        compose.onNodeWithText("Playlists").performClick(); settle()
        compose.onNodeWithText("Gym").performScrollTo().assertExists()
        compose.onAllNodesWithText("Road trip").onFirst().performClick(); compose.mainClock.advanceTimeBy(1_500); settle()
        compose.onNodeWithContentDescription("Playlist options").assertExists()
    }

    @Test fun shortcutsOnHome() {
        val lists = listOf("Late trains", "Sunday morning coffee and rain").withIndex()
            .joinToString(",", "[", "]") { (i, n) -> """{"id":"p$i","name":"$n","cover":"${torbox.url}/cdn/${i + 3}/50"}""" }
        java.io.File(RuntimeEnvironment.getApplication().filesDir, "playlists.json").writeText(lists)
        show { AppRoot(signedIn = true) }
        signIn()
        until { container.playlists.all.value.size == 2 && container.library.state.value.songs.isNotEmpty() }
        container.liked.toggle(container.library.state.value.songs.values.first())
        val quiet = container.library.state.value.albums.first { it.artist == "Saltwind" }
        kotlinx.coroutines.runBlocking { container.settings.playedAlbum(quiet.id) }
        val title = container.library.state.value.album(quiet.id)!!.title
        fun big(name: String) = until { compose.waitForIdle(); compose.onAllNodes(hasContentDescription("Play $name")).fetchSemanticsNodes().isNotEmpty() }
        fun rest() { compose.mainClock.advanceTimeBy(1_500); settle() }
        fun swipe(by: Float) { compose.onNodeWithContentDescription("Play ", substring = true).assertExists(); compose.onRoot().performTouchInput { down(center.copy(x = width * (0.5f - by / 2), y = height * 0.3f)); repeat(8) { advanceEventTime(60); moveBy(androidx.compose.ui.geometry.Offset(width * by / 8, 0f)) }; advanceEventTime(400); moveBy(androidx.compose.ui.geometry.Offset(1f, 0f)); advanceEventTime(400) } }
        // What was played last is open, and the others are pills.
        big(title); rest(); shot("home-front")
        assertEquals("Large, and on its card", 2, compose.onAllNodesWithText(title).fetchSemanticsNodes().size)
        swipe(-0.5f); compose.waitForIdle(); shot("home-front-swiping"); compose.onRoot().performTouchInput { up() }; rest()
        big("Liked Songs"); shot("home-front-liked")
        // A short drag goes back, and the other way leads around to the last one.
        swipe(-0.2f); compose.onRoot().performTouchInput { up() }; rest(); big("Liked Songs")
        swipe(0.6f); compose.onRoot().performTouchInput { up() }; rest(); big(title)
        swipe(0.6f); compose.onRoot().performTouchInput { up() }; rest(); shot("home-front-last")
        assertTrue(compose.onAllNodes(hasContentDescription("Play $title")).fetchSemanticsNodes().isEmpty())
        // A pill shows its pick, and the cover opens it.
        tapCard("Late trains"); shot("home-front-playlist")
        compose.onNode(hasContentDescription("Library") or hasText("Library")).performClick(); rest(); shot("library-tinted")
        compose.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick(); rest(); shot("settings-tinted")
        compose.onNode(hasContentDescription("Home") or hasText("Home")).performClick(); rest(); shows("Pinned")
        tapCard("Late trains")
        compose.onNodeWithContentDescription("Playlist options").assertExists()
    }

    @Test fun playingFromTheCover() {
        show { AppRoot(signedIn = true) }
        signIn()
        val album = container.library.state.value.albums.first { it.artist == "Quiet Machines" }
        kotlinx.coroutines.runBlocking { container.settings.playedAlbum(album.id) }
        until { compose.waitForIdle(); compose.onAllNodes(hasContentDescription("Play ${album.title}") or hasContentDescription("Play ${container.library.state.value.album(album.id)!!.title}")).fetchSemanticsNodes().isNotEmpty() }; settle()
        container.own.pretend(NowPlaying(album.songs.map { it.id }, 0, playing = true, wanted = true, durationMs = 224_000)); settle()
        compose.onNode(hasContentDescription("Pause ${container.library.state.value.album(album.id)!!.title}")).assertIsDisplayed(); shot("home-front-playing")
        // Another one that's played becomes the first.
        val other = container.library.state.value.albums.first { it.id != album.id && it.artist == "Saltwind" }
        kotlinx.coroutines.runBlocking { container.settings.playedAlbum(other.id) }
        until { compose.waitForIdle(); compose.onAllNodes(hasContentDescription("Play ${other.title}")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun homeKeepsItsColourUntilTheCoverIsThere() {
        val red = 0xFFB3261E.toInt(); val front = app.materialbox.music.ui.Front(); var page = androidx.compose.ui.graphics.Color.Unspecified
        kotlinx.coroutines.runBlocking { container.settings.setHomeColour(red) }; until { container.settings.prefs.value?.homeColour == red }
        show { app.materialbox.music.ui.FrontTheme(front) { page = androidx.compose.material3.MaterialTheme.colorScheme.background } }
        compose.waitForIdle()
        assertEquals("Before there's any music", app.materialbox.music.ui.Look.of(red, dark = true, black = false).bottom, page)
        // The cover's own colour takes over, and is kept for the next time.
        signIn(); until { compose.waitForIdle(); container.settings.prefs.value?.homeColour != red }
        assertEquals(front.looks[front.picks.first().id]!!.seed ?: 0, container.settings.prefs.value?.homeColour); assertEquals(front.look!!.bottom, page)
        assertTrue("It stays on this device", "home_colour" !in kotlinx.coroutines.runBlocking { container.settings.sharedValues() })
        kotlinx.coroutines.runBlocking { container.settings.setToken(null) }; until { container.settings.prefs.value?.token == null }
        assertEquals("Signing out forgets it", null, container.settings.prefs.value?.homeColour)
    }

    /** Liked Songs is known before the library is, which used to bring up another layout for a moment. */
    @Test fun homeOpensWithOnlyItsTitle() {
        held = true
        // By hand: the loading spinner never rests, so there's no waiting for that.
        compose.mainClock.autoAdvance = false
        fun there(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        fun frame() { compose.mainClock.advanceTimeByFrame(); shadowOf(Looper.getMainLooper()).idle() }
        container.liked.toggle(app.materialbox.music.data.Song("addon:x:t1", "Song", "Someone", "a1", "Album", null, null, "FLAC", 1))
        show { AppRoot(signedIn = true) }
        until { frame(); there("Home") }; repeat(5) { frame() }
        assertTrue(!container.library.state.value.loaded); assertTrue(container.liked.songs.value.isNotEmpty())
        assertTrue(!there("Liked Songs")); assertTrue(!there("Describe a playlist"))
        shot("home-opening")
        gate.countDown(); container.scope.launch { container.signIn("tok") }
        // Everything comes at once.
        until { frame(); there("Liked Songs") }; assertTrue(there("Liked Songs"))
    }

    private fun front(mode: ThemeMode, name: String, scroll: Boolean = false) {
        show(mode) { AppRoot(signedIn = true) }
        signIn(); compose.mainClock.advanceTimeBy(1_500); settle(); shot(name)
        if (!scroll) return
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performTouchInput { swipeUp(centerY, centerY - 600f, 400) }; settle(); shot("$name-scrolled")
    }
    @Test fun homeInLightMode() = front(ThemeMode.LIGHT, "home-light")
    @Test fun homeInBlack() { kotlinx.coroutines.runBlocking { container.settings.setPureBlack(true) }; blackTheme = true; front(ThemeMode.DARK, "home-black", scroll = true) }
    @Test @Config(qualifiers = "w891dp-h411dp-land-xxhdpi") fun homeSideways() { front(ThemeMode.DARK, "home-sideways"); assertTrue(compose.onAllNodes(hasContentDescription("Play ", substring = true)).fetchSemanticsNodes().none { n -> n.config.toString().contains("Next") }) }

    @Test fun describingAPlaylist() {
        var made: String? = null
        show { androidx.compose.foundation.layout.Column(Modifier.padding(top = 48.dp)) { app.materialbox.music.ui.Ask { made = it } } }
        container.scope.launch { container.signIn("tok") }; until { container.library.state.value.songs.isNotEmpty() }
        shows("OpenRouter key"); settle(); shot("ai-setup")
        compose.onNodeWithText("OpenRouter key").performTextInput("sk-test"); compose.onNodeWithText("Save").performClick()
        container.scope.launch { container.playlists.load() }
        shows("Choose a model"); settle(); shot("ai-key")
        kotlinx.coroutines.runBlocking { container.settings.setAiModel(container.ai.models().first()) }
        shows("Make playlist"); settle(); shot("ai-ask")
        compose.onNodeWithText("Something calm for a late evening").performClick(); settle(); shot("ai-filled")
        compose.onNodeWithText("Make playlist").performClick()
        until { settle(); made != null && container.playlists.all.value.single().looking == 0 }
        val p = container.playlists.all.value.single()
        assertEquals("Rain on glass", p.name); assertEquals("The one nobody has is left out", 5, p.entries.size)
        assertTrue("Only your own music without an addon", torbox.asked.none { "/shelf" in it })
    }

    @Test fun anAiPlaylist() {
        show { AppRoot(signedIn = true) }
        signIn(); container.scope.launch { container.playlists.load() }
        val idea = app.materialbox.music.data.PlaylistIdea("Rain on glass", listOf("Harbour" to "Ivy Lane", "Rain on the Depot" to "Saltwind", "Yellow Coat" to "Orchard Radio", "Window Seat" to "The Meadowlarks"))
        val id = container.playlists.create(idea, "Something calm for a late evening", true)
        until { compose.waitForIdle(); container.playlists.all.value.single().looking == 0 }
        until { compose.waitForIdle(); compose.onAllNodesWithText("Rain on glass").fetchSemanticsNodes().isNotEmpty() }; settle(); card("Rain on glass"); shot("ai-playlist")
        assertEquals(4, container.playlists.all.value.single { it.id == id }.entries.size)
        compose.onNodeWithContentDescription("Playlist options").performClick(); settle()
        assertTrue("It never came from Spotify", compose.onAllNodesWithText("Update from Spotify").fetchSemanticsNodes().isEmpty())
    }

    @Test fun fromAnySongToItsArtist() {
        container.scope.launch { container.signIn("tok") }
        until { container.library.state.value.albums.size == names.size }
        val song = container.library.state.value.albums[1].songs[1]
        val opened = ArrayList<String>(); var own by mutableStateOf(false)
        show { androidx.compose.runtime.CompositionLocalProvider(LocalOpenArtist provides if (own) null else { a -> opened += a }) { Column(Modifier.padding(top = 48.dp)) { SongRow(song, {}) {} } } }
        compose.onNodeWithContentDescription("Options for ${song.title}").performClick()
        compose.onNodeWithText("Go to artist").performClick()
        assertEquals(listOf("The Meadowlarks"), opened)
        own = true
        compose.onNodeWithContentDescription("Options for ${song.title}").performClick()
        compose.onNodeWithText("Play next").assertIsDisplayed(); assertTrue("Not on the artist's own page", compose.onAllNodesWithText("Go to artist").fetchSemanticsNodes().isEmpty())
    }

    @Test fun artistPages() {
        kotlinx.coroutines.runBlocking { container.addons.install(torbox.url + "/shelf/manifest.json") }
        container.scope.launch { container.signIn("tok") }
        until { container.library.state.value.albums.size == names.size }
        val opened = ArrayList<String>(); var played: Pair<List<Song>, Int>? = null
        var mode by mutableStateOf(ThemeMode.DARK); var who by mutableStateOf("The Meadowlarks")
        compose.setContent { CompositionLocalProvider(LocalAppContainer provides container, LocalSheetBackdrop provides SheetBackdrop()) { MusicTheme(mode) { Surface(Modifier.fillMaxSize()) {
            androidx.compose.runtime.key(who) { ArtistScreen(who, androidx.compose.foundation.layout.PaddingValues(bottom = 40.dp), Actions({}, { opened += it }, { s, i, _ -> played = s to i }), { opened += it.title }) {} }
        } } } }
        shows("Top songs"); shows("Harbour")
        until { compose.mainClock.advanceTimeBy(100); compose.waitForIdle(); compose.onAllNodes(hasContentDescription("Signature of The Meadowlarks")).fetchSemanticsNodes().isNotEmpty() }
        repeat(8) { compose.mainClock.advanceTimeBy(300); settle() }
        shot("artist-dark")
        // Your own song, from the list of the most played ones.
        compose.onNodeWithText("Rain on the Depot").performClick()
        played!!.let { (songs, i) -> assertEquals("Rain on the Depot", songs[i].title); assertFalse(songs[i].fromAddon) }
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Similar artists"))
        settle(); shot("artist-more")
        assertTrue("What you have isn't offered again", compose.onAllNodesWithText("Paper Boats").fetchSemanticsNodes().size <= 1)
        compose.onNodeWithText("Saltwind").performClick(); assertEquals("Saltwind", opened.last())
        mode = ThemeMode.LIGHT
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToIndex(0)
        repeat(4) { compose.mainClock.advanceTimeBy(300); settle() }; shot("artist-light")
        who = "Nobody Special"
        repeat(20) { compose.mainClock.advanceTimeBy(200); settle() }; shot("artist-nobody")
        until { compose.mainClock.advanceTimeBy(200); compose.waitForIdle(); compose.onAllNodesWithText("Nothing here yet").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun findingLyricsByHand() {
        container.scope.launch { container.signIn("tok") }
        until { container.library.state.value.albums.size == names.size }
        val song = container.library.state.value.albums[1].songs[1]
        var done = false
        show(ThemeMode.DARK) { Column(Modifier.padding(top = 48.dp)) { FindLyrics(song, 224_000) { done = true } } }
        until { compose.mainClock.advanceTimeBy(100); compose.waitForIdle(); compose.onAllNodesWithText("Good evening, thank you all / And the rain came down").fetchSemanticsNodes().isNotEmpty() }
        settle(); shot("lyrics-search")
        compose.onNodeWithText("Nobody waits for the last one home / And the rain came down").performClick()
        until { done && container.lyrics.changes.value == 1 }
        val found = kotlinx.coroutines.runBlocking { container.lyrics.find(song.artist ?: "The Meadowlarks", song.title, song.album, 224_000) }
        assertEquals("Nobody waits for the last one home", found.lyrics!!.lines.first().text)
    }

    @Test fun choosingAModel() {
        show { androidx.compose.foundation.layout.Column(Modifier.padding(top = 48.dp)) { val m = kotlinx.coroutines.runBlocking { container.ai.models() }; app.materialbox.music.ui.ModelList(m, m.first().id) {} } }
        shows("Example: Quick Latest"); compose.onNodeWithText("About 1¢ per playlist").assertExists(); settle(); shot("ai-models")
    }

    @Test fun swipingASong() {
        val done = ArrayList<String>()
        show { androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize()) { listOf("A", "B").forEach { n ->
            app.materialbox.music.ui.SwipeToQueue(n == "A", { done += "queue" }, { done += "next" }) { androidx.compose.material3.Text("Song $n", Modifier.fillMaxSize(0.3f).padding(24.dp)) }
        } } }
        fun swipe(on: String, by: Float) { compose.onNodeWithText(on).performTouchInput { down(center); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(by / 10, 0f)) }; up() }; compose.mainClock.advanceTimeBy(2_000); settle() }
        swipe("Song A", 420f); assertEquals(listOf("queue"), done)
        swipe("Song A", -420f); assertEquals(listOf("queue", "next"), done)
        swipe("Song A", 120f); swipe("Song B", 420f); assertEquals("Not far enough, or not playable", 2, done.size)
        compose.onNodeWithText("Song A").performTouchInput { down(center); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(40f, 0f)) } }; settle()
        compose.onNodeWithContentDescription("Add to queue").assertExists()
    }

    @Test fun theChoosingSheet() {
        fun song(id: String, title: String, artist: String, album: String, seconds: Int, art: Int) = app.materialbox.music.data.Song("addon:k:$id", title, artist, "addon:k", album, null, null, "", 0, seconds * 1000L, "${torbox.url}/cdn/$art/50")
        val maybe = listOf(song("1", "Yellow Coat", "Wren Hollow", "Lanterns", 203, 2), song("2", "Yellow Coat (Live at the Depot)", "Wren Hollow", "Live at the Depot", 241, 3), song("3", "Yellow Coat", "Saltwind", "Covers", 198, 4))
        fun entry(title: String) = app.materialbox.music.data.Entry(title, "s", title, listOf("Wren Hollow"), 288_000, null, true, maybe)
        val p = app.materialbox.music.data.Playlist("p", "Late trains", entries = listOf(entry("Yellow Coat - Live"), entry("Paper Crown")))
        show { app.materialbox.music.ui.ChooseSong(p, "Yellow Coat - Live", {}, {}) }
        compose.onNodeWithText("4:01").assertExists(); settle(); shot("playlist-choose")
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
        compose.onNodeWithText("Offline").performClick(); compose.waitForIdle(); shows("3 songs"); shot("downloaded")
        compose.onNodeWithText("Paper Boats").performClick(); compose.waitForIdle(); compose.mainClock.advanceTimeBy(1_500); settle(); shot("album-downloading")
        compose.onNodeWithContentDescription("Downloading album", useUnmergedTree = true).performClick(); shows("Stop downloading?")
    }

    /** The TorBox sign-in and what's about this phone stay here; the rest reads back the same. */
    @Test fun onlySharedSettingsAreSynced() = kotlinx.coroutines.runBlocking {
        val s = container.settings
        s.setToken("torbox-secret"); s.setAiKey("ai-key"); s.playedAlbum("Night Bus"); s.setCrossfade(4); s.setMovingCovers(true); s.setPlayerStyle(PlayerStyle.TIDAL)
        val all = s.sharedValues()
        assertTrue(all.toString(), "torbox-secret" !in all.toString() && "wifi_only" !in all && "player_style" !in all && "moving_covers" !in all && "ai-key" in all.toString())
        assertTrue("Everything that's sent can be taken over", all.keys.all { it in app.materialbox.music.data.Settings.shared })
        s.setAiKey("another"); s.setCrossfade(9); s.takeOver(all + ("torbox_token" to kotlinx.serialization.json.JsonPrimitive("theirs")) + ("theme" to kotlinx.serialization.json.JsonPrimitive(3)))
        assertEquals(all, s.sharedValues()); until { s.prefs.value?.token == "torbox-secret" && s.prefs.value?.crossfade == 4 }
        s.takeOver(mapOf("crossfade" to kotlinx.serialization.json.JsonPrimitive(500))); until { s.prefs.value?.crossfade == 12 }; s.setCrossfade(0)
        s.takeOver(mapOf("openrouter_key" to null)); assertTrue("openrouter_key" !in s.sharedValues()); s.setMovingCovers(false); s.setPlayerStyle(PlayerStyle.MB)
    }

    /** Signs in with a passkey, picks a profile, adds a device, then meets music it has no key for. */
    @Test fun syncingFromTheSettings() = FakeSync().use { server ->
        server.profiles = """[{"id":"me","name":"Alex"},{"id":"kid","name":"Robin","locked":true}]"""
        show { CompositionLocalProvider(LocalAskPasskey provides { _: String -> """{"ok":1}""" }) { AppRoot(signedIn = true) } }
        signIn()
        compose.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick(); settle(); open("Sync")
        fun there(text: String) = until { compose.waitForIdle(); compose.mainClock.advanceTimeBy(50); compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
        fun tap(text: String) { compose.onNodeWithText(text).performScrollTo().performClick(); compose.waitForIdle() }
        compose.onNodeWithText("Your server's address").performScrollTo().performTextInput(server.url); settle()
        compose.onNodeWithText("Use a code").performScrollTo(); settle(); shot("sync-signin")
        tap("Use a code"); there("ABCD-EFG"); compose.onNodeWithText("Open the page").performScrollTo(); settle(); shot("sync-code"); tap("Cancel")
        tap("Use a passkey"); there("Whose music is this?"); there("Robin"); compose.onNodeWithText("Robin").performScrollTo(); settle(); shot("sync-profiles")
        tap("Robin"); compose.onNodeWithText("PIN").performScrollTo().performTextInput("0000"); tap("Unlock"); there("Wrong PIN"); tap("Back")
        tap("Alex"); there("Synced just now"); compose.onNodeWithText("Sync now").performScrollTo(); settle(); shot("sync-on")
        val key = container.sync.state.value.key!!

        // Another device asks to be let in, and gets the key with it.
        val waiting = kotlinx.coroutines.runBlocking { container.sync.startCode(server.url) }
        tap("Add a device"); there("WXYZ-234"); compose.onNodeWithText("The other one shows a code").performScrollTo(); settle(); shot("sync-offer"); tap("The other one shows a code"); compose.onNodeWithText("Code").performScrollTo().performTextInput(waiting.code); tap("Next")
        there("Only add devices you own."); settle(); shot("sync-add"); tap("Add")
        until { compose.waitForIdle(); compose.onAllNodesWithText("Only add devices you own.", substring = true).fetchSemanticsNodes().isEmpty() }
        tap("Sync key"); there(key); settle(); shot("sync-key"); compose.onNodeWithText("Done").performClick(); compose.waitForIdle()

        // Signed in again without the key, it asks for it.
        compose.onAllNodesWithText("Sign out").onLast().performScrollTo().performClick(); there("Stop syncing on this phone?"); compose.onAllNodesWithText("Sign out").onLast().performClick()
        there("Use a passkey"); tap("Use a passkey"); there("Alex"); tap("Alex"); there("Your synced music is locked")
        compose.onNodeWithText("Sync key").performScrollTo().performTextInput("ABCD"); tap("Unlock"); there("A sync key has 24"); settle(); shot("sync-locked")
        compose.onNodeWithText("Sync key").performTextReplacement(key.lowercase()); tap("Unlock"); there("Synced just now")
        assertEquals(key, container.sync.state.value.key)
    }

    /** Puts MaterialBox on the phone, signed in to [server]. */
    private fun withMaterialBox(server: String? = null, locked: Boolean = false) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        for (id in listOf(app.packageName, "app.materialbox")) shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            packageName = id; applicationInfo = ApplicationInfo().apply { packageName = id }
            signingInfo = SigningInfo(1, listOf(Signature(byteArrayOf(7))), null, null); @Suppress("DEPRECATION") signatures = arrayOf(Signature(byteArrayOf(7)))
        })
        OtherApp.answers = if (server == null) emptyMap() else mapOf(
            Family.ACCOUNT to bundleOf("server" to server, "profile" to "me", "name" to "Alex", "color" to 0xFF2563EB, "avatar" to "fox", "locked" to locked, "aiKey" to true),
            Family.CODE to bundleOf("server" to server, "code" to "WXYZ-234A"), Family.AI_KEY to bundleOf("key" to "good-key"),
        )
        Robolectric.buildContentProvider(OtherApp::class.java).create("app.materialbox.family")
    }
    class OtherApp : ContentProvider() {
        override fun call(method: String, arg: String?, extras: Bundle?) = answers[method]
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
        override fun getType(uri: Uri) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<String>?) = 0
        companion object { var answers = emptyMap<String, Bundle>() }
    }
    private fun there(text: String) = until { compose.waitForIdle(); compose.mainClock.advanceTimeBy(50); compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    /** A sheet is a window of its own. */
    private fun sheetShot(name: String) = System.getenv("MB_SHOTS")?.let { dir ->
        val bmp = compose.onNode(androidx.compose.ui.test.isDialog()).captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun continuingAsInMaterialBox() = FakeSync().use { server ->
        server.profiles = """[{"id":"me","name":"Alex","color":4280640491,"avatar":"fox","locked":true},{"id":"kid","name":"Robin"}]"""
        // The other app's code, made ahead.
        fun post(path: String, body: String, token: String = "") = (java.net.URI(server.url + path).toURL().openConnection() as java.net.HttpURLConnection).run { doOutput = true; setRequestProperty("Authorization", "Bearer $token"); outputStream.use { it.write(body.toByteArray()) }; inputStream.readBytes().decodeToString() }
        val token = Regex("\"token\":\"([^\"]+)").find(post("/api/recovery", "{}"))!!.groupValues[1]
        val code = Regex("\"code\":\"([^\"]+)").find(post("/api/pair/offer", """{"direct":true}""", token))!!.groupValues[1]
        withMaterialBox(server.url, locked = true); OtherApp.answers += Family.CODE to bundleOf("server" to server.url, "code" to code)
        // Settings stay from one test to the next, and with a key of its own nothing is offered.
        runBlocking { container.settings.setAiKey(null) }
        show { AppRoot(signedIn = true) }; signIn()
        there("Continue as Alex?"); settle(); sheetShot("family-offer")
        compose.onNodeWithText("Continue").assertIsNotEnabled()
        compose.onNodeWithText("PIN").performTextInput("1234"); compose.onNodeWithText("Continue").performClick()
        until { compose.waitForIdle(); compose.mainClock.advanceTimeBy(50); container.sync.state.value.profile?.id == "me" && compose.onAllNodesWithText("Continue as Alex?").fetchSemanticsNodes().isEmpty() }
        until { container.settings.prefs.value?.aiKey == "good-key" }
        compose.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick(); settle(); shot("family-settings")
        compose.onNodeWithContentDescription("Alex").performClick(); there("You're here"); settle(); sheetShot("family-apps")
        compose.onNodeWithText("MaterialBox").performClick(); compose.waitForIdle()
        assertEquals("app.materialbox", shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity.component?.packageName)
    }

    @Test fun theMusicOfAFilm() {
        withMaterialBox()
        show { AppRoot(signedIn = true) }; signIn()
        container.film.value = Film("Paper Kites", show = false, item = "{}"); there("Paper Kites (Original Score)"); there("Ivy Lane"); settle(); shot("soundtracks")
        compose.onNodeWithText("Paper Kites (Piano Covers)").assertDoesNotExist()
        container.film.value = Film("Nothing Like It", show = true); there("No soundtrack found"); settle(); shot("soundtracks-none")
        compose.onNodeWithText("Search for it").performClick(); settle(); compose.onNode(hasSetTextAction()).assertTextContains("Nothing Like It soundtrack")
    }

    @Test fun fromASoundtrackToItsFilm() {
        withMaterialBox()
        val album = Album("a", "Paper Kites (Original Motion Picture Soundtrack)", "Ivy Lane", 2023, tracks.mapIndexed { i, t -> Song("$i", t, "Ivy Lane", "a", "Paper Kites (Original Motion Picture Soundtrack)", 1, i + 1, "FLAC", 1, durationMs = 200_000) })
        container.remember(Film("Paper Kites", false, item = """{"id":"tt1"}"""))
        show { AlbumPage(album, PaddingValues(), Actions({}, {}, { _, _, _ -> })) {} }; settle(); shot("album-film")
        compose.onNodeWithText("Paper Kites in MaterialBox").performClick()
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity.let { assertEquals(Family.OPEN, it.action); assertEquals("Paper Kites", it.getStringExtra(Family.TITLE)); assertEquals("""{"id":"tt1"}""", it.getStringExtra(Family.ITEM)) }
    }

    @Test fun puttingAddonsInOrder() {
        runBlocking { listOf("shelf", "attic").forEach { container.addons.install("${torbox.url}/$it/manifest.json") } }
        show { AppRoot(signedIn = true) }
        signIn()
        compose.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick(); settle(); open("Addons")
        fun names() = container.addons.installed.value.map { it.name }
        fun top(name: String) = compose.onNodeWithText(name).fetchSemanticsNode().boundsInRoot.top
        val handle = compose.onNodeWithContentDescription("Drag Open Shelf", useUnmergedTree = true).performScrollTo(); settle(); shot("addon-order")
        assertTrue(top("Open Shelf") < top("The Attic"))
        val far = top("The Attic") - top("Open Shelf")
        // Not far enough: it goes back.
        handle.performTouchInput { down(center); repeat(8) { moveBy(androidx.compose.ui.geometry.Offset(0f, far / 25)) }; up() }; settle(); assertEquals(listOf("Open Shelf", "The Attic"), names())
        handle.performTouchInput { down(center); repeat(20) { moveBy(androidx.compose.ui.geometry.Offset(0f, far / 18)) } }; settle(); shot("addon-dragging")
        handle.performTouchInput { up() }
        until { compose.mainClock.advanceTimeBy(100); compose.waitForIdle(); names() == listOf("The Attic", "Open Shelf") }; settle(); shot("addon-ordered")
        assertTrue(top("The Attic") < top("Open Shelf")); assertTrue(kotlin.math.abs(top("Open Shelf") - top("The Attic") - far) < 2f)
    }

    @Test fun addingAndUsingAnAddon() {
        show { AppRoot(signedIn = true) }
        signIn()
        compose.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick(); settle(); open("Addons")
        compose.onNode(hasSetTextAction() and hasText("manifest.json", substring = true)).performScrollTo().performTextInput("${torbox.url}/shelf/manifest.json")
        compose.onNodeWithText("Add addon").performScrollTo().performClick()
        until { compose.waitForIdle(); compose.onAllNodesWithText("Open Shelf").fetchSemanticsNodes().isNotEmpty() }; settle(); shot("addon-settings")
        compose.onNodeWithContentDescription("More for Open Shelf").performScrollTo().performClick(); compose.waitForIdle(); compose.onNodeWithText("Copy link").performClick(); compose.waitForIdle()
        val clip = RuntimeEnvironment.getApplication().getSystemService(android.content.ClipboardManager::class.java).primaryClip!!
        assertEquals("${torbox.url}/shelf/manifest.json", clip.getItemAt(0).text.toString()); assertTrue(clip.description.extras.getBoolean("android.content.extra.IS_SENSITIVE"))
        compose.onNodeWithContentDescription("Search").performClick(); compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextInput("boats"); compose.waitForIdle()
        until { compose.mainClock.advanceTimeBy(100); compose.waitForIdle(); compose.onAllNodesWithText("Lanterns").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Albums from your addons").assertIsDisplayed(); compose.onNodeWithText("Paper Boats").assertIsDisplayed(); settle(); shot("addon-search")
        compose.onNodeWithText("Lanterns").performClick(); until { compose.waitForIdle(); compose.onAllNodesWithText("2020  ·", substring = true).fetchSemanticsNodes().isNotEmpty() }; compose.mainClock.advanceTimeBy(1_500); settle(); shot("addon-album")
        compose.onNodeWithContentDescription("Download album", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Play").performClick()
        until { container.addons.songs.value.size == 9 }
        container.offline.pretend(container.addons.songs.value.keys.associateWith { app.materialbox.music.player.Saved(true) }); settle()
        assertTrue(compose.onAllNodesWithContentDescription("Downloaded", useUnmergedTree = true).fetchSemanticsNodes().size > 3)
        compose.onNodeWithContentDescription("Back").performClick(); compose.mainClock.advanceTimeBy(1_500); settle()
        compose.onNode(hasContentDescription("Library") or hasText("Library")).performClick(); settle()
        compose.onNodeWithText("Offline").performClick(); shows("9 songs"); shows("Wren Hollow"); settle(); shot("downloaded-addon")
        val asked = torbox.asked.size
        compose.onNodeWithText("Lanterns").performClick(); compose.mainClock.advanceTimeBy(1_500); shows("Transfer")
        assertEquals("The addon isn't needed for this", asked, torbox.asked.size)
    }

    @Test fun addonsInSheemsFormat() {
        show { AppRoot(signedIn = true) }
        signIn()
        compose.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick(); settle(); open("Addons")
        fun add(name: String) {
            compose.onNode(hasSetTextAction()).performScrollTo().performTextReplacement("${torbox.url}/$name/manifest.json")
            compose.onNodeWithText("Add addon").performScrollTo().performClick()
        }
        fun there(text: String) { until { compose.waitForIdle(); compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }; settle() }
        add("crate"); there("Crate"); add("words"); there("Lyrics only"); add("new"); there("has to be set up first")
        compose.onNodeWithText("Set it up").performScrollTo().assertIsDisplayed(); settle(); shot("sheem-settings")
        assertEquals(2, container.addons.installed.value.size)
        compose.onNodeWithContentDescription("Search").performClick(); compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextInput("wren"); compose.waitForIdle()
        until { compose.mainClock.advanceTimeBy(100); compose.waitForIdle(); compose.onAllNodesWithText("Artists").fetchSemanticsNodes().isNotEmpty() }
        settle(); compose.onAllNodesWithText("Wren Hollow").onFirst().performClick(); shows("Yellow Coat"); compose.mainClock.advanceTimeBy(1_500); settle(); shot("sheem-artist")
        compose.onNodeWithText("Lanterns").assertIsDisplayed()
    }

    @Test fun anAlbumWithOneSongIsFilledFromTheAddons() {
        oneSong = true
        show { val state by container.library.state.collectAsState(); state.albums.firstOrNull()?.let { app.materialbox.music.ui.AlbumScreen(it.id, androidx.compose.foundation.layout.PaddingValues(), Actions({}, {}, { _, _, _ -> })) {} } }
        container.scope.launch { container.signIn("tok"); container.addons.install("${torbox.url}/shelf/manifest.json") }
        shows("Harbour"); settle(); shot("filled"); compose.onNodeWithText("About").performClick(); settle(); shot("filled-about")
        compose.onNodeWithText("1 from your TorBox, 8 from your addons").assertExists()
    }

    @Test fun greetsByTheHour() {
        assertEquals(listOf("Good evening", "Good morning", "Good afternoon", "Good evening"), listOf(2, 8, 14, 21).map { app.materialbox.music.ui.greeting(it) })
    }

    /** The cover itself flies back to its place, and is exactly there when it lands. */
    @Test fun anAlbumFoldsIntoItsCover() {
        kotlinx.coroutines.runBlocking { container.settings.setStyle(app.materialbox.music.data.AppStyle.GLASS) }
        show { AppRoot(signedIn = true) }; signIn(); settle()
        compose.onNodeWithContentDescription("Library").performClick(); compose.mainClock.advanceTimeBy(1_000)
        until { compose.waitForIdle(); compose.onAllNodesWithText("Night Bus (Remastered)").fetchSemanticsNodes().isNotEmpty() }; settle()
        fun picture() = compose.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap()
        val before = picture()
        val card = compose.onAllNodesWithText("Night Bus (Remastered)").onFirst()
        val at = card.fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        card.performClick()
        for (n in 0..5) { compose.mainClock.advanceTimeBy(if (n == 0) 48 else 80); shadowOf(Looper.getMainLooper()).idle(); shot("fold-open-$n") }
        compose.mainClock.autoAdvance = true; compose.mainClock.advanceTimeBy(1_500); settle()
        // The arrow is in the middle of its circle.
        val arrow = compose.onAllNodesWithContentDescription("Back").onLast().fetchSemanticsNode().boundsInRoot; val open = picture()
        val white = (arrow.left.toInt() + 16..arrow.right.toInt() - 16).filter { x -> (arrow.top.toInt() + 16..arrow.bottom.toInt() - 16).any { y -> android.graphics.Color.luminance(open.getPixel(x, y)) > 0.8f } }
        assertEquals("$arrow ${white.firstOrNull()}..${white.lastOrNull()}", arrow.center.x, (white.first() + white.last() + 1) / 2f, 1.5f)
        compose.mainClock.autoAdvance = false
        compose.onAllNodesWithContentDescription("Back").onLast().performClick()
        // Where the middle of the cover is, somewhat above its name.
        val x = (at.left + 90).toInt(); val y = (at.top - 150).toInt()
        fun apart(a: Bitmap, b: Bitmap) = (-80..80 step 8).sumOf { dx -> (-80..80 step 8).sumOf { dy -> val p = a.getPixel(x + dx, y + dy); val q = b.getPixel(x + dx, y + dy); kotlin.math.abs(android.graphics.Color.red(p) - android.graphics.Color.red(q)) + kotlin.math.abs(android.graphics.Color.green(p) - android.graphics.Color.green(q)) } } / 882
        val rest = mutableListOf<Int>()
        repeat(28) { n -> compose.mainClock.advanceTimeBy(16); shadowOf(Looper.getMainLooper()).idle(); if (n % 3 == 0) shot("fold-close-${n / 3}"); if (n >= 18) rest += apart(picture(), before) }
        assertTrue("It lands without a jump: $rest", rest.zipWithNext().all { (a, b) -> b <= a + 6 && a - b <= 40 } && rest.last() <= 2)
        compose.mainClock.autoAdvance = true
    }

    @Test fun liquidGlass() {
        kotlinx.coroutines.runBlocking { container.settings.setStyle(app.materialbox.music.data.AppStyle.GLASS) }
        show(ThemeMode.LIGHT) { AppRoot(signedIn = true) }
        signIn()
        var ready = false
        container.scope.launch { container.addons.install("${torbox.url}/shelf/manifest.json"); ready = true }
        until { compose.waitForIdle(); ready && container.discovery.found.value.at > 0 }
        container.playlists.make("Late trains"); container.liked.toggle(container.library.state.value.albums[2].songs[1])
        val album = container.library.state.value.albums[1]
        container.own.pretend(NowPlaying(album.songs.map { it.id }, 1, playing = true, durationMs = 224_000)); settle(); shot("glass-home")
        val page = compose.onAllNodes(hasScrollToNodeAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).onFirst()
        page.performTouchInput { swipeUp(bottom - 900f, bottom - 1500f, 300) }; compose.mainClock.advanceTimeBy(1_000); settle(); shot("glass-folded")
        // Nothing sticks out of the bar while it opens.
        val row = compose.onNodeWithContentDescription("Show tabs").fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Show tabs").performClick()
        repeat(5) { n ->
            compose.mainClock.advanceTimeBy(48); shadowOf(Looper.getMainLooper()).idle(); shot("glass-fold-$n")
            System.getenv("MB_SHOTS")?.let { shots ->
                val picture = android.graphics.BitmapFactory.decodeFile(File(shots, "glass-fold-$n.png").path)
                // The bar's own soft shadow is all that's there.
                for (x in 2 until row.left.toInt() - 14 step 3) for (y in row.top.toInt()..row.bottom.toInt() step 8) assertTrue("Something at $x, $y in step $n", android.graphics.Color.luminance(picture.getPixel(x, y)) < 0.004f)
                assertTrue("Its corner is round in step $n", android.graphics.Color.luminance(picture.getPixel(row.left.toInt() + 5, row.bottom.toInt() - 5)) < 0.004f)
            }
        }
        compose.mainClock.autoAdvance = true; compose.mainClock.advanceTimeBy(1_000); settle()
        fun chip(t: String) = compose.onNode(hasText(t) and SemanticsMatcher.expectValue(SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Tab) and hasAnyAncestor(hasScrollToNodeAction())).performClick()
        // A drop of glass follows the finger along the tabs, and lets go of the one it's over.
        val library = compose.onNodeWithContentDescription("Library"); val home = compose.onNodeWithContentDescription("Home")
        val from = home.fetchSemanticsNode().boundsInRoot.center; val to = library.fetchSemanticsNode().boundsInRoot.center
        val whole = compose.onAllNodes(isRoot()).onFirst()
        compose.mainClock.autoAdvance = false
        whole.performTouchInput { down(from); }; compose.mainClock.advanceTimeBy(250); whole.performTouchInput { moveTo(androidx.compose.ui.geometry.Offset(from.x + (to.x - from.x) * 0.3f, from.y)) }; compose.mainClock.advanceTimeBy(60)
        whole.performTouchInput { moveTo(androidx.compose.ui.geometry.Offset(from.x + (to.x - from.x) * 0.62f, from.y)) }; compose.mainClock.advanceTimeBy(90); shot("glass-drop"); compose.mainClock.advanceTimeBy(48); shot("glass-drop2")
        whole.performTouchInput { moveTo(androidx.compose.ui.geometry.Offset(from.x + (to.x - from.x) * 0.2f, from.y)) }; compose.mainClock.advanceTimeBy(500); shot("glass-held")
        whole.performTouchInput { up() }; compose.mainClock.advanceTimeBy(1_000); compose.mainClock.autoAdvance = true; settle()
        home.assertIsSelected()
        page.performScrollToIndex(0); settle(); chip("Explore"); compose.mainClock.advanceTimeBy(1_000); settle(); shot("glass-explore"); page.performTouchInput { swipeUp(bottom - 900f, bottom - 1700f, 300) }; compose.mainClock.advanceTimeBy(1_000); settle(); shot("glass-scrolled"); compose.onNodeWithContentDescription("Show tabs").performClick(); compose.mainClock.advanceTimeBy(1_000); settle(); page.performScrollToIndex(0); settle()
        chip("Playlists"); compose.mainClock.advanceTimeBy(1_000); settle(); shot("glass-playlists"); shows("Late trains")
        compose.onNodeWithContentDescription("Library").performClick(); compose.mainClock.advanceTimeBy(1_000); settle(); shot("glass-library")
        compose.onNodeWithText("Liked").performClick(); compose.mainClock.advanceTimeBy(1_000); settle(); shot("glass-liked"); compose.onNodeWithText("Liked").assertIsSelected()
        // The same along the parts of the library: the page only changes where it's let go, and comes in from that side.
        fun spot(t: String) = compose.onNodeWithText(t).fetchSemanticsNode().boundsInRoot.center
        val begin = spot("Liked"); val end = spot("Artists"); compose.mainClock.autoAdvance = false
        whole.performTouchInput { down(begin) }; compose.mainClock.advanceTimeBy(300); shot("glass-parts-held")
        for (i in 1..12) { whole.performTouchInput { moveTo(androidx.compose.ui.geometry.Offset(begin.x + (end.x - begin.x) * 0.72f * i / 12, begin.y)) }; compose.mainClock.advanceTimeBy(24) }
        shot("glass-parts-drag"); compose.mainClock.advanceTimeBy(500); compose.onNodeWithText("Liked").assertIsSelected()
        whole.performTouchInput { moveTo(end) }; compose.mainClock.advanceTimeBy(300); whole.performTouchInput { up() }; compose.mainClock.advanceTimeBy(110); shot("glass-parts-slide")
        compose.mainClock.advanceTimeBy(1_000); compose.mainClock.autoAdvance = true; settle(); compose.onNodeWithText("Artists").assertIsSelected(); shot("glass-parts-artists")
        // At the end of the bar the rest comes closer.
        val right = compose.onNodeWithText("Albums").fetchSemanticsNode().root!!.let { whole.fetchSemanticsNode().boundsInRoot.right } - 60f; val y = spot("Artists").y
        compose.mainClock.autoAdvance = false; whole.performTouchInput { down(spot("Artists")) }; compose.mainClock.advanceTimeBy(200); whole.performTouchInput { moveTo(androidx.compose.ui.geometry.Offset(right, y)) }; compose.mainClock.advanceTimeBy(1_500)
        shot("glass-parts-end"); whole.performTouchInput { up() }; compose.mainClock.advanceTimeBy(1_000); compose.mainClock.autoAdvance = true; settle(); compose.onNodeWithText("Offline").assertIsSelected()
        compose.onNodeWithText("Albums").performClick(); compose.mainClock.advanceTimeBy(1_000); settle()
        page.performTouchInput { swipeUp(bottom - 900f, bottom - 1900f, 300) }; compose.mainClock.advanceTimeBy(1_000); settle(); compose.onAllNodesWithText("Paper Boats").onFirst().performClick(); compose.mainClock.advanceTimeBy(2_000); settle(); shot("glass-album")
        compose.onNodeWithContentDescription("Options for Rain on the Depot").performScrollTo().performClick(); compose.mainClock.advanceTimeBy(600); settle(); shot("glass-menu"); compose.onNodeWithText("Add to playlist").performClick(); compose.mainClock.advanceTimeBy(1_000); settle(); shot("glass-sheet", top = true); compose.onAllNodesWithText("Late trains").onLast().performClick(); compose.mainClock.advanceTimeBy(1_000); settle()
        container.own.pretend(container.own.now.value.copy(playing = false)); settle()
        compose.onNode(hasText("Rain on the Depot") and hasAnyAncestor(SemanticsMatcher("opens the player") { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.label == "Open player" }), useUnmergedTree = true).performClick(); compose.mainClock.advanceTimeBy(1_500); settle(); shot("glass-player")
        compose.onNodeWithContentDescription("Close player").performClick(); compose.mainClock.advanceTimeBy(1_500); settle()
        compose.onNodeWithContentDescription("Search").performClick(); compose.mainClock.advanceTimeBy(1_500); settle(); shot("glass-search")
        compose.onNode(hasSetTextAction()).performTextInput("boats"); compose.mainClock.advanceTimeBy(1_000); settle(); shot("glass-found")
        compose.onNodeWithContentDescription("Home").performClick(); compose.mainClock.advanceTimeBy(1_500); settle()
        compose.onNodeWithContentDescription("Settings").performClick(); compose.mainClock.advanceTimeBy(1_000); settle(); shot("glass-settings")
        open("Appearance"); shot("glass-appearance")
        compose.onNodeWithText("Material").performScrollTo().performClick(); until { container.settings.prefs.value?.style == app.materialbox.music.data.AppStyle.MATERIAL }
        compose.mainClock.advanceTimeBy(1_000); settle(); shot("glass-back"); compose.onNodeWithText("Pure black").assertExists()
        assertTrue("It's only for this device", "app_style" !in kotlinx.coroutines.runBlocking { container.settings.sharedValues() })
    }

    @Test fun discoveringOnHome() {
        show { AppRoot(signedIn = true) }
        signIn()
        var ready = false
        container.scope.launch { container.addons.install("${torbox.url}/shelf/manifest.json"); container.addons.install("${torbox.url}/other/manifest.json"); ready = true }
        until { compose.waitForIdle(); ready && container.discovery.found.value.at > 0 }; settle()
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Discover")); settle(); shot("discover")
        compose.onNodeWithText("Lanterns").assertIsDisplayed(); compose.onNodeWithText("Far Field").assertIsDisplayed()
        compose.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick(); settle(); open("Addons"); shot("addon-manage")
        container.addons.installed.value.forEach { a -> container.scope.launch { container.addons.turn(a.key, false) } }
        until { container.addons.installed.value.none { it.on } }
        compose.onNode(hasContentDescription("Home") or hasText("Home")).performClick(); settle()
        assertTrue("Off: gone from Home", compose.onAllNodesWithText("Discover").fetchSemanticsNodes().isEmpty()); compose.onNodeWithContentDescription("Listening history").assertExists()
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

    @Test fun searchStartsWithWhatYouKnow() {
        container.scope.launch { container.settings.forgetSearch(null) }; until { container.settings.prefs.value != null && container.settings.searched.value.isEmpty() }
        show { AppRoot(signedIn = true) }
        signIn(); compose.runOnUiThread { container.library.state.value.albums.first { it.title == "Paper Boats" }.songs.take(3).forEach { container.history.played(it, 204_000) } }
        compose.onNodeWithContentDescription("Search").performClick(); settle()
        shows("Your artists"); shows("Browse by decade"); assertTrue(compose.onAllNodesWithText("Recent searches").fetchSemanticsNodes().isEmpty())
        until { compose.waitForIdle(); compose.onNodeWithText("The Meadowlarks").fetchSemanticsNode().positionInRoot.x < 100 }
        // Only looking doesn't count, opening something does.
        compose.onNode(hasSetTextAction()).performTextInput("harb"); shows("Songs"); assertTrue(compose.onAllNodesWithText("Your artists").fetchSemanticsNodes().isEmpty())
        compose.onNode(hasSetTextAction()).performTextClearance(); compose.onNode(hasSetTextAction()).performTextInput("boats mead"); shows("Paper Boats"); compose.onNodeWithText("Paper Boats").performClick(); settle()
        until { container.settings.searched.value == listOf("boats mead") }
        container.scope.launch { container.settings.search("window seat"); container.settings.search("BOATS mead ") }; until { container.settings.searched.value == listOf("BOATS mead", "window seat") }
        compose.onAllNodesWithContentDescription("Back").onLast().performClick(); settle(); compose.mainClock.advanceTimeBy(1_000); settle()
        compose.onNodeWithContentDescription("Clear").performClick(); settle(); shows("Recent searches"); shot("search-start")
        compose.onNodeWithText("window seat").performClick(); shows("Songs"); compose.onNodeWithContentDescription("Clear").performClick(); settle()
        compose.onNodeWithContentDescription("Forget “window seat”").performClick(); until { container.settings.searched.value == listOf("BOATS mead") }
        compose.onNodeWithText("Clear").performClick(); until { container.settings.searched.value.isEmpty() }; settle()
        val decade = container.library.state.value.decades().first()
        compose.onNodeWithText(decade.name).performScrollTo().performClick(); settle(); compose.mainClock.advanceTimeBy(1_000); settle(); shot("decade")
        compose.onNodeWithContentDescription("Shuffle").assertIsDisplayed(); compose.onNodeWithText(decade.albums.first().title).assertExists()
    }

    @Test fun theBackgroundInLight() = everywhere("light", ThemeMode.LIGHT, black = false)
    @Test fun theBackgroundInBlack() = everywhere("black", ThemeMode.DARK, black = true)
    private fun everywhere(name: String, mode: ThemeMode, black: Boolean) {
        compose.setContent { CompositionLocalProvider(LocalAppContainer provides container, LocalSheetBackdrop provides SheetBackdrop()) { MusicTheme(mode, black) { AppRoot(signedIn = true) } } }
        signIn(); compose.mainClock.advanceTimeBy(2_000)
        for (tab in listOf("Library", "Settings", "Search")) { compose.onAllNodes(hasContentDescription(tab) or hasText(tab)).onLast().performClick(); settle(); compose.mainClock.advanceTimeBy(2_000); settle(); shot("$tab-$name".lowercase()) }
    }

    /** Swiping with the real player is in PlaybackTest. */
    @Test fun theNextSongFollowsTheFinger() {
        show { AppRoot(signedIn = true) }
        signIn()
        val songs = container.library.state.value.let { s -> s.albums.filter { it.year in setOf(2003, 2019, 2024) }.map { it.songs[1].id } }
        container.own.pretend(NowPlaying(songs, 1, durationMs = 224_000)); settle()
        val bar = compose.onNodeWithContentDescription("Play")
        fun pull(by: Float) { compose.onRoot().performTouchInput { down(Offset(width * 0.5f, bar.fetchSemanticsNode().positionInRoot.y + 60)); repeat(10) { moveBy(Offset(by / 10, 0f)) } }; settle() }
        fun letGo() { compose.onRoot().performTouchInput { advanceEventTime(400); up() }; compose.mainClock.advanceTimeBy(1_500); settle() }
        pull(-260f); shot("mini-swipe"); letGo()
        compose.onAllNodesWithText("Rain on the Depot").onFirst().assertExists()
        bar.fetchSemanticsNode(); compose.onNode(hasText("Rain on the Depot") and hasClickAction()).performClick(); compose.mainClock.advanceTimeBy(1_500); settle()
        fun drag(by: Float) { compose.onRoot().performTouchInput { down(Offset(width * 0.5f, height * 0.35f)); repeat(10) { moveBy(Offset(by / 10, 0f)) } }; settle() }
        drag(-420f); shot("player-swipe-next"); letGo(); drag(420f); shot("player-swipe-back"); letGo(); shot("player-swipe-none")
    }

    @Test fun albumsOpenFromTheirCoverAndCloseIntoIt() {
        lateinit var back: androidx.activity.OnBackPressedDispatcher
        show { back = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher; AppRoot(signedIn = true) }
        signIn()
        compose.onNode(hasContentDescription("Library") or hasText("Library")).performClick(); settle()
        compose.mainClock.autoAdvance = false
        fun wait(ms: Long) { compose.mainClock.advanceTimeBy(ms); shadowOf(Looper.getMainLooper()).idle() }
        fun event(p: Float) = androidx.activity.BackEventCompat(0f, 1_000f, p, androidx.activity.BackEventCompat.EDGE_LEFT)
        compose.onNodeWithText("Paper Boats").performClick(); wait(32); wait(150); shot("fold-open"); wait(1_000)
        repeat(10) { Thread.sleep(40); wait(50) }
        compose.onNodeWithContentDescription("Back").assertIsDisplayed()
        // A swipe that's let go of comes back.
        back.dispatchOnBackStarted(event(0f)); wait(32)
        for (p in listOf(0.2f, 0.4f, 0.6f)) { back.dispatchOnBackProgressed(event(p)); wait(64); shot("fold-swipe-${(p * 10).toInt()}") }
        back.dispatchOnBackCancelled(); wait(1_000)
        compose.onNodeWithContentDescription("Back").assertIsDisplayed()
        back.dispatchOnBackStarted(event(0f)); wait(32); back.dispatchOnBackProgressed(event(0.5f)); wait(32)
        back.onBackPressed(); wait(32); wait(96); shot("fold-late"); wait(1_000)
        assertTrue(compose.onAllNodesWithContentDescription("Back").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("7 albums").assertIsDisplayed()
    }

    @Test fun starringSongs() {
        show { AppRoot(signedIn = true) }
        signIn()
        val songs = container.library.state.value.albums[1].songs
        container.own.pretend(NowPlaying(songs.map { it.id }, 1, durationMs = 224_000)); settle()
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

    /** Playing on the PC, with this phone as its remote control. */
    @Test fun playingOnAnotherDevice() {
        container.scope.launch { container.signIn("tok") }
        until { container.library.state.value.albums.size == names.size }
        val songs = container.library.state.value.albums[1].songs.map { it.id }
        container.own.pretend(NowPlaying(songs, 0, durationMs = 224_000), positionMs = 0)
        show { AppRoot(signedIn = true) }; settle()
        val pc = ConnectDevice("pc", "Desk-pc", phone = false); val phone = ConnectDevice("me", "Pixel", phone = true, self = true); val tablet = ConnectDevice("tab", "Tablet", phone = true)
        container.connect.pretend(ConnectState(ConnectState.Status.ONLINE, listOf(pc, phone, tablet), elsewhere = pc), NowPlaying(songs, 1, durationMs = 224_000, loading = false), level = 0.62f)
        settle(); compose.onNodeWithText("Desk-pc").assertIsDisplayed(); compose.onNodeWithText("Rain on the Depot").assertIsDisplayed(); shot("connect-mini")
        compose.onNodeWithText("Rain on the Depot").performClick(); settle(); shot("connect-cover")
        compose.onNodeWithContentDescription("Connect").performClick(); settle(); shot("connect")
        compose.onNodeWithText("Paused").assertIsDisplayed(); compose.onNodeWithText("This phone").assertIsDisplayed(); compose.onNodeWithText("Play here").assertIsDisplayed()
        compose.onNodeWithText("All your devices share one queue.").assertIsDisplayed()
        assertEquals("62%", compose.onNodeWithContentDescription("Volume").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        container.connect.pretend(ConnectState(ConnectState.Status.ONLINE, listOf(pc, phone, tablet), moving = "tab"), NowPlaying(songs, 1, durationMs = 224_000)); settle()
        compose.onNodeWithText("Moving the music…").assertIsDisplayed(); compose.onNodeWithText("Paused · This phone").assertIsDisplayed(); compose.onNodeWithContentDescription("Connect").assertIsDisplayed()
        container.connect.pretend(ConnectState(), NowPlaying(songs, 1, durationMs = 224_000)); settle()
        compose.onNodeWithText("Sign in under Settings", substring = true).assertIsDisplayed(); shot("connect-signed-out")
    }

    @Test fun nowPlaying() = playing(ThemeMode.DARK, "playing-dark")
    @Test fun nowPlayingLight() { byWord = true; playing(ThemeMode.LIGHT, "playing-light") }

    @Config(qualifiers = "w891dp-h411dp-land-xxhdpi")
    @Test fun nowPlayingSideways() = playing(ThemeMode.DARK, "playing-wide")

    /** All tests share the settings, so each puts this back. */
    private fun movingCovers(on: Boolean) { container.scope.launch { container.settings.setMovingCovers(on) }; until { container.settings.prefs.value?.movingCovers == on } }

    /** Pretends that an album's clip was downloaded before. */
    private fun clipFor(album: Album, tall: Boolean) {
        val folder = File(RuntimeEnvironment.getApplication().cacheDir, "moving-covers").apply { mkdirs() }
        val address = "https://mvod.itunes.apple.com/${album.title.length}.m3u8"
        val name = java.security.MessageDigest.getInstance("SHA-256").digest(address.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
        File(folder, "$name.mp4").writeText("clip")
        val key = CoverSearch.plain(album.artist!!) + "/" + CoverSearch.plain(album.title)
        File(folder, "answers.json").writeText("""{"$key":{"${if (tall) "tall" else "square"}":"$address","at":${System.currentTimeMillis()}}}""")
        movingCovers(true)
    }

    /** Stands in for the video: stripes from edge to edge, and whether it's playing. */
    private var clipPlays: Boolean? = null
    private var pictures = 0
    private val stripes: ClipPlayer = { _, playing, modifier, onPicture, onShown ->
        LaunchedEffect(Unit) { onShown(true) }
        // The same colours, with a bright spot that wanders.
        LaunchedEffect(playing) { var n = 0; while (playing && onPicture != null) {
            n++; onPicture(app.materialbox.music.ui.Pixels(IntArray(48 * 64) { i -> val y = i / 48; if (kotlin.math.hypot((i % 48 - 8 - n % 32).toFloat(), y - 54f) < 8) 0xFFF4E3C1.toInt() else if (y < 32) 0xFFCE7A5B.toInt() else 0xFF6A4F8C.toInt() }, 48, 64))
            pictures++; kotlinx.coroutines.delay(60)
        } }
        DisposableEffect(playing) { clipPlays = playing; onDispose { clipPlays = null } }
        Box(modifier.testTag("clip").background(Brush.verticalGradient(listOf(Color(0xFFE8B04A), Color(0xFFB4456A), Color(0xFF3C5AA6)))))
    }

    /** The player's glass shows the cover below it, not only the colours behind that. */
    @Test fun thePlayersGlassShowsTheCover() {
        kotlinx.coroutines.runBlocking { container.settings.setStyle(app.materialbox.music.data.AppStyle.GLASS) }
        container.scope.launch { container.signIn("tok") }; until { container.library.state.value.albums.size == names.size }
        val album = container.library.state.value.albums.first { it.id != "loose" && it.artist != null && it.title != "Night Bus" }; clipFor(album, tall = true); movingCovers(true)
        val now = NowPlaying(album.songs.map { it.id }, 0, durationMs = 224_000, playing = true)
        val bars: ClipPlayer = { _, _, modifier, _, onShown ->
            LaunchedEffect(Unit) { onShown(true) }; DisposableEffect(Unit) { clipPlays = true; onDispose { clipPlays = null } }
            androidx.compose.foundation.Canvas(modifier) {
                drawRect(Color(0xFFE8B04A)); val w = size.width / 40
                for (i in -40..80 step 2) drawLine(if (i % 6 == 0) Color(0xFF3C5AA6) else Color(0xFF7A1020), androidx.compose.ui.geometry.Offset(i * w, 0f), androidx.compose.ui.geometry.Offset(i * w + size.height / 2, size.height), w * 0.8f)
            }
        }
        show { val sheet = rememberPlayerSheet(); LaunchedEffect(Unit) { sheet.open.snapTo(1f) }
            CompositionLocalProvider(LocalClipPlayer provides bars) { Box { NowPlayingPage(now, album.songs.first(), sheet, 2673f, Actions({}, {}, { _, _, _ -> })) } } }
        fun look(ms: Long) = repeat((ms / 100).toInt()) { compose.mainClock.advanceTimeBy(100); Thread.sleep(15); shadowOf(Looper.getMainLooper()).idle() }
        for (style in listOf(PlayerStyle.MB, PlayerStyle.APPLE, PlayerStyle.TIDAL, PlayerStyle.MB)) {
            container.scope.launch { container.settings.setPlayerStyle(style) }; until { look(100); container.settings.prefs.value?.playerStyle == style && clipPlays == true }
            look(3_000); if (style == PlayerStyle.MB) { shot("bars-mb-soon"); shot("bars-mb-soon"); look(4_000) }; shot("bars-${style.name.lowercase()}")
            // The glass keeps up with what moves below it.
            if (style == PlayerStyle.MB) System.getenv("MB_SHOTS")?.let { shots ->
                val at = compose.onNodeWithContentDescription("Star").fetchSemanticsNode().boundsInRoot.center
                val (soon, later) = listOf("bars-mb-soon", "bars-mb").map { android.graphics.BitmapFactory.decodeFile(File(shots, "$it.png").path).getPixel(at.x.toInt(), at.y.toInt() + 42) }
                listOf<(Int) -> Int>(android.graphics.Color::red, android.graphics.Color::green, android.graphics.Color::blue).forEach { c -> assertEquals("An old picture in the glass", c(later).toFloat(), c(soon).toFloat(), 12f) }
            }
            if (style == PlayerStyle.TIDAL) System.getenv("MB_SHOTS")?.let { shots ->
                val at = compose.onNodeWithContentDescription("Close player").fetchSemanticsNode().boundsInRoot
                val picture = android.graphics.BitmapFactory.decodeFile(File(shots, "bars-tidal.png").path)
                val row = (at.left.toInt() + 14..at.right.toInt() - 14).map { x -> android.graphics.Color.red(picture.getPixel(x, at.top.toInt() + 22)) }
                assertTrue("The stripes can be seen through it: ${row.min()}..${row.max()}", row.max() - row.min() > 40)
            }
        }
        container.scope.launch { container.settings.setPlayerStyle(PlayerStyle.MB) }; until { look(100); container.settings.prefs.value?.playerStyle == PlayerStyle.MB }; movingCovers(false)
    }

    /** With a moving cover the picture fills the top of the page, and without one it's a rounded square. */
    @Test fun movingCoverInThePlayer() {
        container.scope.launch { container.signIn("tok") }
        until { container.library.state.value.albums.size == names.size }
        // Night Bus gets another title once its songs are read.
        val (a, b) = container.library.state.value.albums.filter { it.id != "loose" && it.artist != null && it.title != "Night Bus" }.take(2)
        clipFor(a, tall = true)
        val songs = listOf(a, b).map { it.songs.first() }
        var now by mutableStateOf(NowPlaying(songs.map { it.id }, 0, durationMs = 224_000, playing = true))
        show { val sheet = rememberPlayerSheet(); LaunchedEffect(Unit) { sheet.open.snapTo(1f) }
            CompositionLocalProvider(LocalClipPlayer provides stripes) { Box { NowPlayingPage(now, songs[now.index], sheet, 2673f, Actions({}, {}, { _, _, _ -> })) } } }
        fun look(ms: Long) = repeat((ms / 100).toInt()) { compose.mainClock.advanceTimeBy(100); Thread.sleep(15); shadowOf(Looper.getMainLooper()).idle() }
        until { look(100); clipPlays == true }
        look(3_000); shot("moving-player")
        val clip = compose.onNodeWithTag("clip").fetchSemanticsNode(); val page = compose.onAllNodes(isRoot()).onFirst().fetchSemanticsNode()
        assertEquals("From edge to edge", page.size.width, clip.size.width); assertEquals("From the very top", 0f, clip.positionInRoot.y, 1f)
        now = now.copy(playing = false); until { look(100); clipPlays == false }; val seen = pictures; look(500); assertEquals("Rests while paused", seen, pictures); now = now.copy(playing = true)
        for (style in listOf(PlayerStyle.SPOTIFY, PlayerStyle.TIDAL)) {
            container.scope.launch { container.settings.setPlayerStyle(style) }; until { look(100); container.settings.prefs.value?.playerStyle == style && clipPlays == true }
            look(2_000); shot("moving-player-${style.name.lowercase()}")
        }
        container.scope.launch { container.settings.setPlayerStyle(PlayerStyle.APPLE) }; until { look(100); clipPlays == true }; look(1_500); shot("moving-player-apple")
        container.scope.launch { container.settings.setPlayerStyle(PlayerStyle.MB) }; until { look(100); container.settings.prefs.value?.playerStyle == PlayerStyle.MB && clipPlays == true }
        compose.onNode(hasContentDescription("Lyrics") or hasText("Lyrics")).performClick(); until { look(100); clipPlays == null }; look(1_500); shot("moving-player-lyrics")
        compose.onNode(hasContentDescription("Lyrics") or hasText("Lyrics")).performClick(); until { look(100); clipPlays == true }
        compose.mainClock.autoAdvance = false
        now = now.copy(index = 1); look(400); shot("moving-player-between"); until { look(100); clipPlays == null }; look(1_500); shot("moving-player-still"); movingCovers(false)
    }

    @Test fun movingCoversSayWhatTheyNeed() {
        movingCovers(false)
        show { AppRoot(signedIn = true) }; signIn()
        compose.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick(); settle(); open("Covers and lyrics")
        compose.onNodeWithText("Moving covers").performScrollTo().performClick(); shows("Sign in under Sync first: your sync server finds these covers."); shot("settings-moving"); movingCovers(false)
    }

    @Test fun movingCoverOnTheAlbumPage() {
        container.scope.launch { container.signIn("tok") }
        until { container.library.state.value.albums.size == names.size }
        val album = container.library.state.value.albums.first { it.id != "loose" && it.artist != null && it.title != "Night Bus" }; clipFor(album, tall = false)
        var hidden by mutableStateOf(false)
        var black by mutableStateOf(false)
        show { CompositionLocalProvider(LocalClipPlayer provides stripes, LocalHidden provides hidden) { MusicTheme(ThemeMode.DARK, black) { AlbumPage(album, PaddingValues(), Actions({}, {}, { _, _, _ -> })) {} } } }
        until { compose.waitForIdle(); clipPlays == true }; settle(); compose.mainClock.advanceTimeBy(1_000); shot("moving-album"); black = true; settle(); compose.mainClock.advanceTimeBy(1_000); settle(); shot("moving-album-black"); black = false
        assertTrue("Edge to edge", compose.onNodeWithText(album.title).fetchSemanticsNode().positionInRoot.y < compose.onRoot().fetchSemanticsNode().size.width)
        hidden = true; compose.waitForIdle(); assertEquals("Rests under the player", false, clipPlays)
        movingCovers(false); until { compose.waitForIdle(); clipPlays == null }
    }

    /** The blur behind the controls changes from one cover to the next without going dark in between. */
    @Test fun changingSongsNeverGoesBlack() {
        container.scope.launch { container.signIn("tok") }
        until { container.library.state.value.albums.size == names.size }
        val albums = container.library.state.value.albums.filter { it.id != "loose" }.take(4)
        val songs = albums.map { it.songs.first() }
        var now by mutableStateOf(NowPlaying(songs.map { it.id }, 0, durationMs = 224_000, playing = true))
        show { val sheet = rememberPlayerSheet(); LaunchedEffect(Unit) { sheet.open.snapTo(1f) }
            Box { NowPlayingPage(now, songs[now.index], sheet, 2673f, Actions({}, {}, { _, _, _ -> })) } }
        fun step(ms: Long) { compose.mainClock.advanceTimeBy(ms); Thread.sleep(25); shadowOf(Looper.getMainLooper()).idle() }
        fun light(): Float { val m = compose.onAllNodes(isRoot()).onFirst().captureToImage().toPixelMap(); return listOf(20, m.width / 2, m.width - 20).map { m[it, m.height * 3 / 4] }.maxOf { maxOf(it.red, it.green, it.blue) } }
        repeat(50) { step(100) }
        // Or taking a picture would let the fade finish first.
        compose.mainClock.autoAdvance = false
        val seen = ArrayList<String>(); var before = light()
        for (next in 1..3) {
            now = now.copy(index = next)
            val during = (1..30).map { step(80); if (next == 2 && it in listOf(4, 6, 8, 10)) shot("switching$it"); light() }
            val after = during.last()
            assertTrue("Settled at $after", after > 0.05f)
            if (during.min() < minOf(before, after) * 0.6f) seen += "from $before to $after it fell to ${during.min()}"
            before = after
        }
        assertEquals(emptyList<String>(), seen)
    }

    /** The other player styles have the same controls, lyrics and queue in other places. */
    @Test fun playerStyles() = styles("style")

    @Test fun playerStylesInGlass() { kotlinx.coroutines.runBlocking { container.settings.setStyle(app.materialbox.music.data.AppStyle.GLASS) }; styles("clear") }

    /** In Battery Saver nothing bends, and everything still works. */
    @Test fun plainGlass() {
        kotlinx.coroutines.runBlocking { container.settings.setStyle(app.materialbox.music.data.AppStyle.GLASS) }
        show { CompositionLocalProvider(app.materialbox.common.LocalPowerSave provides true) { AppRoot(signedIn = true) } }
        signIn()
        compose.onNodeWithContentDescription("Library").performClick(); compose.mainClock.advanceTimeBy(1_000); settle(); shot("plain-library")
        compose.onNodeWithContentDescription("Library").assertIsSelected()
        compose.onAllNodesWithText("Low Tide").onFirst().performClick(); compose.mainClock.advanceTimeBy(2_000); settle(); shot("plain-album")
        compose.onNodeWithContentDescription("Back").performClick(); compose.mainClock.advanceTimeBy(1_000); settle(); shows("Glass Hours")
    }
    @Config(qualifiers = "w891dp-h411dp-land-xxhdpi")
    @Test fun playerStylesSideways() = styles("wide")

    @Config(qualifiers = "w340dp-h620dp-xhdpi")
    @Test fun playerStylesOnASmallPhone() = styles("small")

    @Test fun choosingAPlayerStyle() {
        show { AppRoot(signedIn = true) }; signIn()
        compose.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick(); settle()
        // Not with a finger: the bar at the bottom can be over it.
        compose.onNode(hasText("Appearance") and hasClickAction()).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }; compose.mainClock.advanceTimeBy(1_500); settle()
        compose.onNodeWithText("Tidal").performScrollTo().performClick(); until { compose.waitForIdle(); container.settings.prefs.value?.playerStyle == PlayerStyle.TIDAL }
        compose.waitForIdle(); compose.onNodeWithText("Tidal").assertIsSelected(); shot("settings-styles")
        compose.onNodeWithText("MB Music").performClick(); until { container.settings.prefs.value?.playerStyle == PlayerStyle.MB }
    }

    private fun styles(prefix: String) {
        container.scope.launch { container.signIn("tok") }
        until { container.library.state.value.albums.size == names.size }
        val album = container.library.state.value.albums[1]
        container.own.pretend(NowPlaying(album.songs.map { it.id }, 1, durationMs = 224_000, playing = true, shuffle = true), positionMs = 29_000)
        fun style(s: PlayerStyle) { container.scope.launch { container.settings.setPlayerStyle(s) }; until { container.settings.prefs.value?.playerStyle == s } }
        style(PlayerStyle.MB)
        show {
            val sheet = rememberPlayerSheet(); LaunchedEffect(Unit) { sheet.open.snapTo(1f) }
            val now by container.player.now.collectAsState()
            Box { NowPlayingPage(now, container.library.state.collectAsState().value.songs.getValue(now.queue[now.index]), sheet, 2673f, Actions({}, {}, { _, _, _ -> })) }
        }
        fun look() = repeat(8) { compose.mainClock.advanceTimeBy(300); Thread.sleep(40); shadowOf(Looper.getMainLooper()).idle() }
        fun has(label: String) = compose.onAllNodes(hasContentDescription(label) or hasText(label)).fetchSemanticsNodes().isNotEmpty()
        until { compose.mainClock.advanceTimeBy(100); container.library.coverFile(album.id).exists() }
        for (s in PlayerStyle.entries) {
            style(s); look(); shot("$prefix-${s.name.lowercase()}")
            if (s == PlayerStyle.APPLE) { val before = container.player.now.value; container.own.pretend(before.copy(playing = false), positionMs = 29_000); look(); shot("$prefix-apple-paused"); container.own.pretend(before, positionMs = 29_000); look() }
            val kinds = listOf(FileSound("FLAC", true, hiRes = true), FileSound("MP3", false, kbps = 320), FileSound("MP3", false, kbps = 128))
            if (s == PlayerStyle.MB && prefix == "style") {
                val before = container.player.now.value
                kinds.forEach { k -> container.own.pretend(before.copy(sound = k), positionMs = 29_000); look(); assertTrue(has("Sound quality: ${k.label}")); shot("sound-${k.label.replace(' ', '-')}") }
                container.own.pretend(before, positionMs = 29_000); look()
            }
            if (s == PlayerStyle.APPLE && prefix == "style") {
                val audio = RuntimeEnvironment.getApplication().getSystemService(android.media.AudioManager::class.java)
                compose.onNodeWithContentDescription("Volume").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(1f) }
                assertEquals(audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC), audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC))
                compose.onNodeWithContentDescription("Volume").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(0.4f) }
                assertEquals(6, audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC))
                look(); shot("$prefix-apple-volume")
            }
            // There the lyrics are on a card below the rest.
            val card = s == PlayerStyle.SPOTIFY && prefix != "wide"
            if (card) { assertFalse(has("Lyrics")); compose.onNodeWithText("Show lyrics").performScrollTo(); look(); shot("$prefix-spotify-card") }
            // That style also has the line being sung.
            val line = s == PlayerStyle.MB && prefix != "wide"
            if (line) { until { look(); has("And the rain came down on the depot") }; look(); assertTrue(has("Lyrics")); shot("$prefix-mb-line") }
            for (label in listOf("Previous", "Pause", "Next", "Position", "Sound quality: Lossless", "Star", "More", if (card) "Show lyrics" else if (line) "And the rain came down on the depot" else "Lyrics", "Queue", "Connect", "Close player")) assertTrue("$s has $label", has(label))
            compose.onNodeWithContentDescription("Position").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(0.13f) }
            if (card) compose.onNodeWithText("Show lyrics").performScrollTo().performClick() else if (line) { compose.onNodeWithText("And the rain came down on the depot").performClick(); look() } else compose.onNode(hasContentDescription("Lyrics") or hasText("Lyrics")).performClick()
            until { compose.mainClock.advanceTimeBy(100); compose.onAllNodesWithText("And the rain came down on the depot").fetchSemanticsNodes().isNotEmpty() }
            look(); shot("$prefix-${s.name.lowercase()}-lyrics")
            if (line) assertTrue("The whole page of them", has("The rain came down on me"))
            if (card || line) { assertFalse("The card is gone while they're open", has("Show lyrics")); compose.onNode(SemanticsMatcher("the small cover") { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.label == "Show the cover" }).performClick(); look() }
            else compose.onNode(hasContentDescription("Lyrics") or hasText("Lyrics")).performClick(); look()
        }
        style(PlayerStyle.MB)
    }

    @Test fun blobsMoveOnlyWhileMusicPlays() {
        container.scope.launch { container.signIn("tok") }
        until { container.library.state.value.albums.size == names.size }
        val album = container.library.state.value.albums[1]
        // A cover of its own: another test may have left a plain one, which has only one colour.
        val file = container.library.coverFile(container.library.keyOf(album)); kotlinx.coroutines.runBlocking { container.library.cover(album) }
        val bitmap = android.graphics.Bitmap.createBitmap(300, 300, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(bitmap).apply { drawColor(0xFF1B1030.toInt()); val p = android.graphics.Paint(); p.color = 0xFFFF3EA5.toInt(); drawRect(60f, 60f, 150f, 240f, p); p.color = 0xFF3E7BFF.toInt(); drawRect(150f, 60f, 240f, 150f, p) }
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) }
        fun play(on: Boolean) = container.own.pretend(NowPlaying(album.songs.map { it.id }, 1, durationMs = 224_000, playing = on), positionMs = 29_000)
        play(true)
        compose.mainClock.autoAdvance = false
        show {
            val sheet = rememberPlayerSheet(); LaunchedEffect(Unit) { sheet.open.snapTo(1f) }
            val now by container.player.now.collectAsState()
            androidx.compose.runtime.CompositionLocalProvider(app.materialbox.music.ui.LocalFrames provides { f -> androidx.compose.runtime.withFrameNanos(f) }) { Box { NowPlayingPage(now, container.library.state.collectAsState().value.songs.getValue(now.queue[now.index]), sheet, 2673f, Actions({}, {}, { _, _, _ -> })) } }
        }
        fun look(ms: Int) = repeat(ms / 100) { compose.mainClock.advanceTimeBy(100); Thread.sleep(8); shadowOf(Looper.getMainLooper()).idle() }
        until { compose.mainClock.advanceTimeBy(100); container.library.coverFile(album.id).exists() }
        // The edge of the page beside the cover, where only the blobs are.
        fun picture(): IntArray { val b = compose.onRoot().captureToImage().asAndroidBitmap().copy(android.graphics.Bitmap.Config.ARGB_8888, false); return IntArray(60 * 60) { i -> b.getPixel(b.width * (i % 60 * 5) / 6000, b.height * (22 + i / 60 * 20 / 60) / 100) } }
        fun changed(ms: Int): Int { val a = picture(); look(ms); val b = picture(); return a.indices.count { a[it] != b[it] } }
        container.scope.launch { container.settings.setPlayerStyle(PlayerStyle.TIDAL) }; until { look(100); container.settings.prefs.value?.playerStyle == PlayerStyle.TIDAL }
        play(true); look(3_000); shot("motion-tidal-1"); val moving = changed(4_000); shot("motion-tidal-2")
        assertTrue("They move: $moving", moving > 300); look(20_000); shot("motion-tidal-3")
        play(false); look(3_000); assertEquals("They rest while paused", 0, changed(2_000))
        container.scope.launch { container.settings.setPlayerStyle(PlayerStyle.MB) }; until { look(100); container.settings.prefs.value?.playerStyle == PlayerStyle.MB }
    }

    /** White text has to stay readable wherever a blob drifts. */
    @Test fun blobsAreTheCoversColoursButDark() {
        fun of(vararg c: Long) = app.materialbox.music.ui.BlobColors.of(app.materialbox.music.ui.Pixels(IntArray(40 * 40) { i -> c[i / 40 * c.size / 40].toInt() }, 40, 40))!!
        fun Color.contrast() = 1.05f / (luminance() + 0.05f)
        for (cover in listOf(of(0xFFFFFFFF), of(0xFF000000), of(0xFFFFE600, 0xFF00E5FF, 0xFFFF2BD6), of(0xFF101010, 0xFF101010, 0xFF101010, 0xFFFF3EA5), of(0xFF8E8E8E, 0xFFD8D8D8))) {
            assertEquals(6, cover.size); cover.forEach { assertTrue("$it ${it.contrast()}", it.contrast() >= 5f) }
        }
        val pink = of(0xFF101010, 0xFF101010, 0xFF101010, 0xFFFF3EA5)
        assertTrue("A little pink on black still counts: ${pink.map { Integer.toHexString(it.toArgb()) }}", pink[0].let { it.red > it.green * 2 })
    }

    /** The line above the title follows the song, and says what it can when there's nothing to follow. */
    @Test fun oneLineOfTheLyrics() {
        container.scope.launch { container.signIn("tok") }
        until { container.library.state.value.albums.size == names.size }
        val album = container.library.state.value.albums[1]; val last = album.songs.indexOfFirst { it.title == "Last Stop" }; assertTrue(last >= 0)
        fun play(i: Int, ms: Long) = container.own.pretend(NowPlaying(album.songs.map { it.id }, i, durationMs = 224_000, playing = false), positionMs = ms)
        play(1, 29_000); var opened = 0
        show {
            val now by container.player.now.collectAsState(); val song = container.library.state.collectAsState().value.songs.getValue(now.queue[now.index])
            app.materialbox.music.ui.LyricsOnOneLine(now, song, true, Modifier.testTag("line")) { opened++ }
        }
        fun look() = repeat(8) { compose.mainClock.advanceTimeBy(300); Thread.sleep(40); shadowOf(Looper.getMainLooper()).idle() }
        fun has(label: String) = compose.onAllNodes(hasContentDescription(label) or hasText(label)).fetchSemanticsNodes().isNotEmpty()
        until { look(); has("And the rain came down on the depot") }; compose.onNodeWithTag("line").performClick(); assertEquals(1, opened)
        play(1, 34_000); until { look(); has("The rain came down on me") }; look(); assertFalse("Only one", has("And the rain came down on the depot"))
        // Before the first word there are only dots, which still open them.
        play(1, 1_000); until { look(); has("Show lyrics") }; look(); assertFalse(has("The rain came down on me")); compose.onNodeWithTag("line").performClick(); assertEquals(2, opened)
        play(last, 29_000); until { look(); !has("Show lyrics") }; repeat(3) { look() }; assertFalse(has("Show lyrics")); compose.onNodeWithTag("line").performClick(); assertEquals("Nothing to open", 2, opened)
    }

    @Test fun theLyricsCardAndTheSheet() {
        container.scope.launch { container.signIn("tok"); container.settings.setPlayerStyle(PlayerStyle.SPOTIFY) }
        until { container.library.state.value.albums.size == names.size && container.settings.prefs.value?.playerStyle == PlayerStyle.SPOTIFY }
        val album = container.library.state.value.albums[1]
        container.own.pretend(NowPlaying(album.songs.map { it.id }, 1, durationMs = 224_000, playing = true), positionMs = 29_000)
        lateinit var sheet: app.materialbox.music.ui.PlayerSheet
        show(ThemeMode.DARK) {
            sheet = rememberPlayerSheet(); LaunchedEffect(Unit) { sheet.open.snapTo(1f) }
            val now by container.player.now.collectAsState()
            Box(Modifier.testTag("page")) { NowPlayingPage(now, container.library.state.collectAsState().value.songs.getValue(now.queue[now.index]), sheet, 2673f, Actions({}, {}, { _, _, _ -> })) }
        }
        fun look() = repeat(8) { compose.mainClock.advanceTimeBy(300); Thread.sleep(30); shadowOf(Looper.getMainLooper()).idle() }
        until { look(); compose.onAllNodesWithText("Show lyrics").fetchSemanticsNodes().isNotEmpty() }
        fun card() = compose.onNodeWithText("Lyrics preview").fetchSemanticsNode().positionInRoot.y
        look(); val before = card()
        assertTrue("Its top can be seen", before < compose.onNodeWithTag("page").fetchSemanticsNode().size.height)
        compose.onNodeWithTag("page").performTouchInput { swipe(center, center.copy(y = 200f), 300) }; look()
        assertTrue("$before ${card()}", card() < before - 300); assertEquals(1f, sheet.open.value)
        // Back to the top first, and only then does it close.
        compose.onNodeWithTag("page").performTouchInput { swipe(center.copy(y = 300f), center.copy(y = height - 300f), 1_500) }; look()
        compose.onNodeWithTag("page").performTouchInput { swipe(center.copy(y = 300f), center.copy(y = height - 100f), 200) }; look()
        assertEquals(0f, sheet.open.value)
        container.scope.launch { container.settings.setPlayerStyle(PlayerStyle.MB) }; until { container.settings.prefs.value?.playerStyle == PlayerStyle.MB }
    }

    @Test fun twoSingersAreBothInTheLight() {
        duet = true
        container.scope.launch { container.signIn("tok") }
        until { container.library.state.value.albums.size == names.size }
        val album = container.library.state.value.albums[1]
        container.own.pretend(NowPlaying(album.songs.map { it.id }, 1, durationMs = 224_000, playing = true), positionMs = 34_000)
        show(ThemeMode.DARK) {
            val sheet = rememberPlayerSheet(); LaunchedEffect(Unit) { sheet.open.snapTo(1f) }
            val now by container.player.now.collectAsState()
            Box { NowPlayingPage(now, container.library.state.collectAsState().value.songs.getValue(now.queue[now.index]), sheet, 2673f, Actions({}, {}, { _, _, _ -> })) }
        }
        fun look(ms: Long) { repeat((ms / 100).toInt()) { compose.mainClock.advanceTimeBy(100); Thread.sleep(15); shadowOf(android.os.Looper.getMainLooper()).idle() } }
        fun lit(line: String) = compose.onNodeWithText(line).fetchSemanticsNode().config[SemanticsProperties.Selected]
        look(500); compose.onNode(hasContentDescription("Lyrics") or hasText("Lyrics")).performClick()
        until { look(100); compose.onAllNodesWithText(words[5]).fetchSemanticsNodes().isNotEmpty() }
        look(2_000); shot("duet")
        assertTrue(lit(words[4])); assertTrue(lit(words[5])); assertFalse(lit(words[6]))
        fun box(line: String) = compose.onNodeWithText(line).fetchSemanticsNode().boundsInRoot
        assertTrue("The guest is further to the right", box(words[5]).left > box(words[4]).left && box(words[5]).right > box(words[4]).right)
        container.own.pretend(container.own.now.value, positionMs = 39_000)
        // Those that are over may have moved out of sight.
        until { look(100); lit(words[6]) && listOf(words[4], words[5]).none { compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() && lit(it) } }
    }

    @Test fun solidColoursSuitWhiteText() {
        for (c in listOf(0xFFFFFFFF, 0xFFFFEE00, 0xFF00FF66, 0xFF1144AA, 0xFF000000)) {
            val l = app.materialbox.music.ui.solid(c.toInt()).let { 0.2126 * Math.pow(it.red.toDouble(), 2.2) + 0.7152 * Math.pow(it.green.toDouble(), 2.2) + 0.0722 * Math.pow(it.blue.toDouble(), 2.2) }
            assertTrue("$c", 1.05 / (l + 0.05) >= 4.5)
        }
    }

    private fun playing(mode: ThemeMode, name: String) {
        container.scope.launch { container.signIn("tok") }
        until { container.library.state.value.albums.size == names.size }
        val state = container.library.state.value
        val album = state.albums[1]
        container.own.pretend(NowPlaying(album.songs.map { it.id }, 1, durationMs = 224_000, playing = true, shuffle = true), positionMs = 29_000)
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

        compose.onNode(hasContentDescription("Lyrics") or hasText("Lyrics")).performClick()
        until { compose.mainClock.advanceTimeBy(100); compose.onAllNodesWithText("And the rain came down on the depot").fetchSemanticsNodes().isNotEmpty() }
        look("$name-lyrics")
        assertTrue("The line being sung stands out", compose.onNodeWithText("And the rain came down on the depot").fetchSemanticsNode().config[SemanticsProperties.Selected])
        compose.onNodeWithText("Rain on the Depot").assertIsDisplayed()
        if (byWord) assertTrue(kotlinx.coroutines.runBlocking { container.lyrics.find("The Meadowlarks", "Rain on the Depot", album.title, 224_000) }.lyrics!!.byWord)

        compose.onNode(hasContentDescription("Queue") or hasText("Queue")).performClick()
        container.own.pretend(container.own.now.value.copy(queue = album.songs.take(3).map { it.id } + state.albums[2].songs.take(2).map { it.id }, added = state.albums[2].songs.take(2).map { it.id }.toSet()), positionMs = 29_000); look("$name-queue")
        if (!name.endsWith("wide")) { compose.onNodeWithText("Related songs").assertIsDisplayed(); compose.onNodeWithText("Endless queue").assertExists() }

        if (name == "playing-dark") {
            compose.onNodeWithText("3 songs to come").assertIsDisplayed(); compose.onNodeWithText("Mix").assertIsDisplayed()
            container.scope.launch { container.settings.setAiKey("sk"); container.settings.setAiModel(app.materialbox.music.data.AiModel("a/b", "Example")); container.settings.setEndlessAi(true) }
            until { compose.mainClock.advanceTimeBy(100); container.settings.prefs.value?.endlessAi == true }; look("$name-queue-ai")
            kotlinx.coroutines.runBlocking { container.settings.setAiKey(null); container.settings.setAiModel(null); container.settings.setEndlessAi(false) }
        }

        // Far enough along to see the whole wave.
        compose.onNode(hasContentDescription("Queue") or hasText("Queue")).performClick()
        container.own.pretend(container.own.now.value.copy(playing = false)); repeat(3) { compose.mainClock.advanceTimeBy(300) }
        container.own.pretend(container.own.now.value.copy(playing = true), positionMs = 141_000); look("$name-far")

        // A song without lyrics says so.
        compose.onNode(hasContentDescription("Lyrics") or hasText("Lyrics")).performClick()
        container.own.pretend(container.own.now.value.copy(queue = album.songs.map { it.id }, added = emptySet(), index = 2, playing = false))
        until { compose.mainClock.advanceTimeBy(100); compose.onAllNodesWithText("No lyrics for this song").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasContentDescription("Lyrics") or hasText("Lyrics")).performClick(); look("$name-paused")
        compose.onNodeWithContentDescription("Play").assertIsDisplayed()

        compose.onNodeWithContentDescription("More").performClick(); repeat(4) { compose.mainClock.advanceTimeBy(200) }
        for (item in listOf("Shuffle", "Repeat", "Endless queue", "Go to album", "Go to artist", "Search lyrics", "Download")) assertTrue(item, compose.onAllNodesWithText(item).fetchSemanticsNodes().isNotEmpty())
        look("$name-menu")
    }
}
