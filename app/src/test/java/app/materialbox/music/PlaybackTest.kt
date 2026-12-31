package app.materialbox.music

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.media.AudioFormat
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.media3.session.MediaSessionService
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import app.materialbox.music.data.AiException
import app.materialbox.music.data.AiModel
import app.materialbox.music.data.Quality
import app.materialbox.music.data.ThemeMode
import app.materialbox.music.player.NowPlaying
import app.materialbox.music.player.Piece
import app.materialbox.music.player.PlaybackService
import app.materialbox.music.player.Repeat
import app.materialbox.music.player.Rhythm
import app.materialbox.music.player.SavedQueue
import app.materialbox.music.player.SleepTimer
import app.materialbox.music.ui.DockPlayer
import app.materialbox.music.ui.LocalAppContainer
import app.materialbox.music.ui.MusicTheme
import app.materialbox.music.ui.rememberPlayerSheet
import app.materialbox.music.widget.PlayerWidget
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.shadows.ShadowNetworkCapabilities

/** The whole path of a song: a tap, the background service, TorBox's link, the file, and what's learned from it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = PlaybackTest.App::class)
class PlaybackTest {
    class App : MusicApp() {
        lateinit var url: String
        override val container by lazy { AppContainer(this, Services(url, url, url, "$url/unison", "$url/sign", ai = "$url/ai"), connectPlayer = false) }
    }

    @get:Rule val compose = createComposeRule()
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val flac = javaClass.getResource("/tagged.flac")!!.readBytes()
    private var linksGiven = 0
    @Volatile private var shelfAsked = 0
    /** The crate has its song in three sizes. */
    @Volatile private var sizes = false
    private val opened = java.util.concurrent.CopyOnWriteArrayList<String>()
    @Volatile private var brokenAsked = 0
    @Volatile private var wrongCopies = 0
    @Volatile private var shelfHeader: String? = null
    /** Links that TorBox "closed": the file host answers 403 to them. */
    @Volatile private var closedUpTo = 0
    @Volatile private var limit = false
    @Volatile private var holdMix = false
    /** Files in the first album that aren't there any more. */
    @Volatile private var missing = emptySet<String>()
    /** How many answers in a hundred are slow or fail, to see what the player makes of it. */
    @Volatile private var badly = 0
    private val trouble = java.util.Random()
    /** Uncompressed songs, which the player can really play here, one to an album. */
    @Volatile private var tones: List<ByteArray>? = null
    /** The number of the first of them. What's known about a song outlives a test. */
    @Volatile private var toneFrom = 5
    private lateinit var box: FakeTorBox
    private var stopped = false
    private val aiAsked = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val serviceController = Robolectric.buildService(PlaybackService::class.java)
    private val app get() = RuntimeEnvironment.getApplication() as App
    private val container get() = app.container

    @Before fun start() {
        box = FakeTorBox { path, q, ex ->
            when {
                path.endsWith("/mylist") && tones != null -> ok(tones!!.indices.joinToString(",", "[", "]") { """{"id":${it + toneFrom},"name":"Ivy Lane - Tone $it","download_type":"torrent","created_at":"2026","cached":true,"files":[{"id":0,"name":"Ivy Lane - Tone $it/01 - Tone.wav","size":${tones!![it].size}}]}""" })
                path.endsWith("/requestdl") && tones != null -> ok("\"${box.url}/tone/${q["torrent_id"]!!.toInt() - toneFrom}\"")
                path.startsWith("/tone/") && trouble.nextInt(100) < badly -> { if (trouble.nextBoolean()) { Thread.sleep(trouble.nextLong(0, 400)); 200 to tones!![path.last().digitToInt()] } else 500 to "no" }
                path.startsWith("/tone/") -> 200 to tones!![path.last().digitToInt()]
                path.endsWith("/mylist") -> ok("""[{"id":1,"name":"Ivy Lane - Night Bus","download_type":"torrent","created_at":"2026","cached":true,"files":[
                    {"id":0,"name":"Ivy Lane - Night Bus/01 - a.flac","size":${flac.size}},{"id":1,"name":"Ivy Lane - Night Bus/02 - b.flac","size":${flac.size}}]}]""")
                path == "/shelf/manifest.json" -> 200 to """{"name":"Open Shelf","resources":["search","stream"]}"""
                path == "/shelf/search" && q["q"] == "Guest Lanterns" -> 200 to """{"tracks":[{"id":"bad","title":"Lanterns","artist":"Guest","duration":4,"album":"Lanterns"},{"id":"live","title":"Lanterns (Live)","artist":"Guest","duration":4},{"id":"long","title":"Lanterns","artist":"Guest","duration":90},{"id":"1","title":"Lanterns","artist":"Guest","duration":4,"album":"Whole Year"}]}"""
                path == "/crate/manifest.json" -> 200 to """{"sheem":1,"id":"com.example.crate","name":"Crate","resources":["stream","search"]}"""
                path == "/crate/search" -> 200 to """{"tracks":[{"id":"a/1","title":"Borrowed","artists":[{"name":"Guest"}],"duration":4}]}"""
                path == "/crate/stream" && sizes -> 200 to """{"streams":[{"url":"${box.url}/sized/flac","format":"flac"},{"url":"${box.url}/sized/320","format":"mp3","bitrate":320},{"url":"${box.url}/sized/128","format":"mp3","bitrate":128}]}"""
                path.startsWith("/sized/") -> { opened += path.removePrefix("/sized/") + " " + (ex.requestHeaders.getFirst("Range") ?: ""); 200 to flac }
                path == "/crate/stream" && q["id"] == "a/1" -> 200 to """{"streams":[{"url":"${box.url}/broken","format":"flac"},{"url":"${box.url}/cdn/1/0","format":"flac","label":"Copy"}]}"""
                path == "/shelf/stream/bad" -> 200 to """{"url":"${box.url}/broken"}"""
                path.startsWith("/shelf/stream/l") -> { wrongCopies++; 200 to """{"url":"${box.url}/broken"}""" }
                path == "/broken" -> { brokenAsked++; 500 to """{"success":false,"error":"DATABASE_ERROR"}""" }
                path == "/shelf/search" -> 200 to """{"tracks":[{"id":"1","title":"Borrowed","artist":"Guest"}]}"""
                path == "/ai/chat/completions" -> { aiAsked += ex.requestBody.readBytes().decodeToString(); 200 to """{"choices":[{"finish_reason":"stop","message":{"content":"{\"order\":[3,1,2]}"}}]}""" }
                path == "/search/artist" -> 200 to """{"data":[{"id":7,"name":"Ivy Lane","nb_fan":3}]}"""
                path == "/artist/7/radio" -> { while (holdMix) Thread.sleep(10); 200 to """{"data":[{"title":"Lanterns","duration":4,"artist":{"name":"Guest"},"album":{"title":"Whole Year"}}]}""" }
                path == "/lamp/manifest.json" -> 200 to """{"name":"Lamp","resources":["search","stream"]}"""
                path == "/lamp/search" -> 200 to """{"tracks":[{"id":"9","title":"Borrowed","artist":"Guest"}]}"""
                path == "/lamp/stream/9" -> 200 to """{"url":"${box.url}/cdn/${++linksGiven}/0"}"""
                path == "/shelf/stream/1" && shelfDoes == "nothing" -> 503 to "busy"
                path == "/shelf/stream/1" && shelfDoes == "nonsense" -> 200 to "<html>Log in</html>"
                path == "/shelf/stream/1" && shelfDoes == "junk" -> 200 to """{"url":"${box.url}/junk"}"""
                path == "/junk" -> 200 to "<html>This isn't music</html>".repeat(200)
                path == "/shelf/stream/1" -> 200 to """{"url":"${box.url}/cdn/${++linksGiven}/0","headers":{"X-Shelf":"yes"}}""".also { shelfAsked++ }
                path.endsWith("/requestdl") -> if (limit) no(429, "DAILY_BANDWIDTH_LIMIT_EXCEEDED") else ok("\"${box.url}/cdn/${++linksGiven}/${q["file_id"]}\"")
                path.startsWith("/cdn/") -> {
                    ex.requestHeaders.getFirst("X-Shelf")?.let { shelfHeader = it }
                    if (path.substringAfterLast('/') in missing) 404 to "gone"
                    else if (path.split('/')[2].toInt() <= closedUpTo) 403 to "closed"
                    else {
                        val from = ex.requestHeaders.getFirst("Range")?.substringAfter("bytes=")?.substringBefore('-')?.toInt() ?: 0
                        if (from > 0) ex.responseHeaders.add("Content-Range", "bytes $from-${flac.size - 1}/${flac.size}")
                        (if (from > 0) 206 else 200) to flac.copyOfRange(from, flac.size)
                    }
                }
                else -> no(404, "NOT_FOUND")
            }
        }
        app.url = box.url
        val service = serviceController.create().get()
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, PlaybackService::class.java), service.onBind(Intent(MediaSessionService.SERVICE_INTERFACE)))
        // Everything is read from storage by then, which can take a while on a busy computer.
        until("ready") { container.starting.isCompleted }
        container.scope.launch { container.signIn("tok") }
        until("library") { container.library.state.value.albums.isNotEmpty() }
        endless(false)
    }

    private fun endless(on: Boolean) { container.scope.launch { container.settings.setEndless(on) }; until("setting") { container.settings.prefs.value?.endless == on } }

    @Test fun relatedSongsCarryOnAfterTheLastOne() {
        container.scope.launch { container.addons.install("${box.url}/shelf/manifest.json") }
        until("addon") { container.addons.installed.value.isNotEmpty() }
        holdMix = true; endless(true)
        container.player.play(songs.take(1))
        // The answer only comes once the music has already run out.
        until("the end") { container.player.now.value.let { it.durationMs > 0 && it.wanted && !it.playing && !it.loading } }
        holdMix = false
        until("goes on") { container.player.now.value.let { it.index >= 1 && it.playing } }
        until("joined") { container.player.now.value.added.isNotEmpty() }
        val now = container.player.now.value
        assertEquals(songs[0], now.queue.first()); assertEquals("Lanterns", container.addons.songs.value.getValue(now.queue[1]).title)
        assertEquals(now.queue.drop(1).toSet(), now.added)
        // What you queue yourself comes before what joined.
        until("over again") { !container.player.now.value.playing }
        val at = container.player.now.value.index
        container.player.addToQueue(songs.take(1))
        until("queued") { container.player.now.value.queue.count { it == songs[0] } == 2 }
        assertEquals(songs[0], container.player.now.value.queue[at + 1])
        container.player.play(songs.take(1)); until("another queue") { container.player.now.value.let { it.queue.size == 1 && it.added.isEmpty() } }
    }

    @Test fun aRadioStartsFromTheSongThatPlays() {
        container.scope.launch { container.addons.install("${box.url}/shelf/manifest.json") }
        until("addon") { container.addons.installed.value.isNotEmpty() }
        endless(false)
        container.player.play(songs, 0, shuffle = true)
        until("plays") { container.player.now.value.let { it.playing && it.durationMs > 0 && it.queue.size == 2 } }
        val song = container.song(container.player.now.value.songId!!)!!; val loads = box.asked.size
        container.startRadio(song)
        until("only that one") { container.player.now.value.queue.first() == song.id && songs.first { it != song.id } !in container.player.now.value.queue.drop(1).filter { it !in container.player.now.value.added } }
        until("others join") { container.player.now.value.added.isNotEmpty() }
        assertTrue("Not in shuffled order", !container.player.now.value.shuffle); assertTrue("$loads", loads > 0)
        container.player.play(songs.take(1)); until("another queue") { container.player.now.value.let { it.queue.size == 1 && it.added.isEmpty() } }
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(10) }
        assertTrue("The station is over", container.player.now.value.added.isEmpty())
    }

    // The settings are shared by all tests, so an app that goes on listening to them would get in the way of the next one.
    @After fun stop() { if (!stopped) serviceController.destroy(); container.scope.cancel(); box.close() }

    private fun until(what: String, wait: Long = 5, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!done()) {
            assertTrue("$what: ${container.player.now.value} ${container.playbackError.value} ${box.asked}", System.currentTimeMillis() < end)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(wait)
        }
    }

    private val songs = listOf("torrent:1:0", "torrent:1:1")

    /** What the widget on the home screen says, and its play button's name. The simulated launcher shows the smallest size. */
    private fun widget(id: Int): Pair<String, String> = shadowOf(AppWidgetManager.getInstance(app)).getViewFor(id).let { v ->
        v.findViewById<View>(android.R.id.background).contentDescription?.toString().orEmpty() to v.findViewById<View>(R.id.toggle).let { if (it.visibility == View.VISIBLE) it.contentDescription?.toString().orEmpty() else "" }
    }

    private fun tap(what: String) = PlayerWidget().onReceive(app, Intent(app, PlayerWidget::class.java).setAction(what))

    @Test fun theWidgetGoesOnWhereYouStopped() {
        File(app.filesDir, "queue.json").writeText(Json.encodeToString(SavedQueue.serializer(), SavedQueue(songs, 0, 1_000, repeat = Repeat.ONE)))
        val manager = AppWidgetManager.getInstance(app)
        shadowOf(manager).setAlwaysRecreateViewsDuringUpdate(true)
        container.widget.start()
        val id = shadowOf(manager).createWidget(PlayerWidget::class.java, R.layout.widget_large)
        // Nothing has connected to the player yet, as when Android starts the app only for this tap.
        assertFalse(container.own.ready.value)
        tap(PlayerWidget.PLAY); until("plays") { container.own.now.value.playing }
        assertTrue(container.own.positionMs >= 1_000)
        until("shown") { widget(id) == "Harbour, Ivy Lane" to "Pause" }
        tap(PlayerWidget.PLAY); until("nothing") { true }; assertTrue(container.own.now.value.wanted)
        tap(PlayerWidget.NEXT); until("next") { container.own.now.value.index == 1 }
        tap(PlayerWidget.PAUSE); until("paused") { !container.own.now.value.wanted }
        until("shown") { widget(id).second == "Play" }
        container.own.stop(); until("empty") { widget(id) == "MB Music" to "" }
    }

    @Test fun playsAnAlbumAndLearnsFromIt() {
        container.player.play(songs)
        until("playing") { container.player.now.value.playing }
        assertEquals(songs, container.player.now.value.queue)
        assertTrue(container.player.now.value.durationMs in 3_900..4_100)
        until("tags") { container.library.state.value.songs[songs[0]]?.title == "Harbour" }
        assertEquals("Night Bus (Remastered)", container.library.state.value.albums.single().title)
        until("cover") { container.library.coverFile(container.library.state.value.albums.single().id).exists() }
        until("next song") { container.player.now.value.index == 1 && container.player.now.value.playing }
        container.player.toggle()
        until("paused") { !container.player.now.value.playing }
    }

    private fun tone(db: Double): ByteArray {
        val n = 44_100 * 2; val b = ByteBuffer.allocate(44 + n * 4).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 4).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(44_100).putInt(44_100 * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(n * 4)
        repeat(n) { val v = (10.0.pow(db / 20) * 32767 * sin(2 * PI * 1000 * it / 44_100)).toInt().toShort(); b.putShort(v); b.putShort(v) }
        return b.array()
    }

    /** Puts these in the library instead. While it's still looking after signing in, asking again does nothing. */
    private fun loadTones(vararg all: ByteArray) {
        until("the first look") { !container.library.state.value.refreshing }
        tones = all.toList(); container.scope.launch { container.library.refresh() }
        until("tones") { container.library.state.value.songs.keys == all.indices.map { "torrent:${it + toneFrom}:0" }.toSet() }
    }

    /** Through the real player, where one song follows another without a gap. */
    @Test fun everySongGetsItsOwnLoudness() {
        loadTones(tone(-20.0), tone(-8.0))
        val ids = listOf("torrent:5:0", "torrent:6:0")
        assertFalse(container.sound.level(ids[0]).sure)
        container.player.play(ids)
        until("the first") { container.sound.level(ids[0]).sure }
        until("the end") { container.sound.level(ids[1]).sure }
        assertEquals(6f, container.sound.level(ids[0]).gain, 0.1f); assertEquals(-6f, container.sound.level(ids[1]).gain, 0.1f)
        assertFalse(container.sound.level(ids[1]).measure)
    }

    /** From listening ahead to the mix itself, through the real player. */
    @Config(shadows = [RealTimeSpeaker::class])
    @Test fun songsAreMixedOnTheBeat() {
        fun song(bpm: Double, key: Int, noise: Boolean = false, deep: Boolean = false): ByteArray {
            val x = if (noise) java.util.Random(7).let { r -> FloatArray(64 * 44_100) { (r.nextGaussian() * 0.1).toFloat() } } else Beats.track(bpm, 64.0, 0.4, key, rate = 44_100); val w = if (deep) 3 else 2; val b = ByteBuffer.allocate(44 + x.size * 2 * w).order(ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt(36 + x.size * 2 * w).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(44_100).putInt(44_100 * 2 * w).putShort((2 * w).toShort()).putShort((8 * w).toShort()).put("data".toByteArray()).putInt(x.size * 2 * w)
            if (deep) for (v in x) { val s = (v * 8_388_607).toInt(); repeat(2) { b.put(s.toByte()).put((s shr 8).toByte()).put((s shr 16).toByte()) } }
            else for (v in x) { val s = (v * 32767).toInt().coerceIn(-32768, 32767).toShort(); b.putShort(s); b.putShort(s) }
            return b.array()
        }
        container.scope.launch { container.settings.setEvenVolume(false); container.settings.setCrossfade(0); container.settings.setBeatMix(true) }; until("set") { container.settings.prefs.value?.let { it.beatMix && !it.evenVolume && it.crossfade == 0 } == true }
        try {
            toneFrom = 15; loadTones(song(124.0, 0), song(120.0, 0), song(0.0, 0, noise = true), song(124.0, 0, deep = true)); val (a, b, c) = listOf("torrent:15:0", "torrent:16:0", "torrent:17:0")
            // What it hears is the very piece it asked for.
            var piece: FloatArray? = null; container.scope.launch { piece = container.hear(Piece(a, 24_000, 45)) }; until("heard") { piece != null }
            assertEquals(40.0, piece!!.size / Rhythm.RATE.toDouble(), 0.01); val r = Rhythm.listen(piece!!); assertEquals(60_000 / 124.0, r.beatMs!!, 0.05)
            var fine: FloatArray? = null; container.scope.launch { fine = container.hear(Piece("torrent:18:0", 24_000, 45)) }; until("heard in 24 bits") { fine != null }
            assertEquals(piece!!.size.toDouble(), fine!!.size.toDouble(), 2.0); val same = Rhythm.listen(fine!!); assertEquals(r.beatMs!!, same.beatMs!!, 0.01); assertEquals(r.barAtMs, same.barAtMs, 1.0); assertEquals(piece!!.max(), fine!!.max(), 0.005f)
            val bar = 240_000 / 124.0; val off = ((24_000 + r.barAtMs - 400) % bar + bar) % bar; assertTrue("$off of $bar", minOf(off, bar - off) < 15)

            var bytes = 0L; var width = 0; ShadowAudioTrack.addAudioDataListener { _, data, format -> bytes += data.size; width = format.channelCount * if (format.encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2 }
            for (next in listOf(b, c)) {
                container.player.play(listOf(a, next)); until("plays") { container.player.now.value.let { it.playing && it.durationMs > 0 && it.index == 0 } }
                until("it knows how") { container.crossfade.mix(a, 64_000, next) != null || container.automix.news.value > 1 && next == c }
                val mix = container.crossfade.mix(a, 64_000, next)!!; assertEquals("$mix", next == b, mix.onTheBeat); assertEquals("$mix", if (next == b) 120 / 124.0 else 1.0, mix.speed, 0.001)
                val from = 40_000L; container.player.seekTo(from); until("there") { container.player.positionMs in from..from + 8_000 }; var last = 0L; val before = bytes
                // As a mix begins the clock leaps to the end of the song, a moment before the next one is the current one. Without a mix it would get there step by step.
                until("the next one", 10) { container.player.now.value.let { n -> if (n.index == 0) container.player.positionMs.let { at -> if (at < 63_900) last = at }; n.index == 1 } }
                assertTrue("$last, not ${mix.atMs} of $mix", last in mix.atMs - 1_200..mix.atMs + 1_000); assertNull(container.playbackError.value); assertTrue(bytes > before)
                until("goes on") { container.player.positionMs > 3_000 }; assertTrue(container.player.now.value.playing)
            }
        } finally { container.own.stop(); container.scope.launch { container.settings.setBeatMix(false); container.settings.setEvenVolume(true) }; until("off") { container.settings.prefs.value?.let { !it.beatMix && it.evenVolume } == true } }
    }

    /** Through the real player: how much reaches the speaker, and what the app shows meanwhile. */
    @Config(shadows = [RealTimeSpeaker::class])
    @Test fun songsBlendIntoEachOther() {
        container.scope.launch { container.settings.setEvenVolume(false); container.settings.setCrossfade(1) }; until("set") { container.settings.prefs.value?.let { it.crossfade == 1 && !it.evenVolume } == true }
        loadTones(tone(-14.0), tone(-14.0), tone(-14.0))
        val ids = container.library.state.value.albums.sortedBy { it.title }.map { it.songs.single().id }
        var bytes = 0L; var width = 0; ShadowAudioTrack.addAudioDataListener { _, data, format -> bytes += data.size; width = format.channelCount * if (format.encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2 }
        val seen = ArrayList<Triple<Int, Long, Boolean>>()
        fun hear(songs: List<String>): Double {
            container.own.stop(); until("quiet") { container.player.now.value.queue.isEmpty() }; bytes = 0; seen.clear()
            container.player.play(songs); container.player.toggle(); until("loaded") { box.asked.count { "/tone/" in it } >= songs.toSet().size || container.cachedBytes >= songs.toSet().size * tones!![0].size }
            repeat(40) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(3) }
            container.player.toggle()
            // As fast as it's really heard, or the player's own thread couldn't keep up.
            until("over", 20) { container.player.now.value.let { n -> seen += Triple(n.index, container.player.positionMs, n.loading); n.index == songs.lastIndex && !n.playing && container.player.positionMs > 1_900 } }
            return bytes / 44_100.0 / width
        }
        assertEquals("Each pair shares a third of its two seconds", 6 - 2 * 2 / 3.0, hear(ids), 0.06)
        assertEquals(listOf(0, 1, 2), seen.map { it.first }.distinct())
        // Not the first one: the clock here stands still while play is pressed, so its position isn't trusted until there's news.
        // The player also looks at the real clock, which runs a little ahead of this one. On a busy computer, news of the next song can be up to half a second late.
        val at = seen.filter { it.first == 1 }.map { it.second }; assertTrue("It counts up from the beginning: $at", at.first() < 500 && at == at.sorted()); assertTrue("until the next one begins, not to its own end: $at", at.last() in 1_184..1_834)
        assertFalse("It never says loading: $seen", seen.any { it.third })
        assertEquals("Again and again stays whole", 2.0, hear(ids.take(1)), 0.01)
        container.scope.launch { container.settings.setCrossfade(0) }; until("off") { container.settings.prefs.value?.crossfade == 0 }
        assertEquals("As before without it", 6.0, hear(ids), 0.01)
    }

    @Test fun takesOverWhatPlayedElsewhere() {
        container.player.play(songs.take(1)); until("playing") { container.player.now.value.playing }
        val many = songs + songs + songs
        val theirs = NowPlaying(many, 3, shuffle = true, repeat = Repeat.ALL, order = listOf(5, 3, 1, 0, 2, 4), added = setOf(songs[1]))
        fun now() = container.own.now.value
        container.own.load(theirs, 1_500, play = true)
        until("on from there") { now().playing && now().index == 3 && container.own.positionMs >= 1_500 }
        assertEquals(theirs.order, now().order); assertEquals(many, now().queue); assertEquals(theirs.added, now().added); assertEquals(Repeat.ALL, now().repeat)
        container.own.next(); until("in their order") { now().index == 1 && now().playing }
        // Put in the right place when it's shuffled, and still the same order otherwise.
        container.own.playNext(songs.take(1)); until("next") { now().order == listOf(6, 4, 1, 2, 0, 3, 5) }
        container.own.load(theirs.copy(index = 0, shuffle = false, order = null), 2_000, play = false)
        until("quiet") { !now().playing && now().index == 0 && !now().shuffle && now().queue == many }
        val links = linksGiven; repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(5) }
        assertEquals("Nothing is loaded before it's played", links, linksGiven); assertEquals(2_000L, container.own.positionMs); assertNull(now().order)
        container.player.toggle(); until("when asked") { now().playing && container.own.positionMs >= 2_000 }
        val jumps = now().jumps; container.player.seekTo(500); until("a jump") { now().jumps > jumps }
    }

    @Test fun theModelMixesWhatIsToCome() {
        container.scope.launch { container.settings.setAiKey("sk"); container.settings.setAiModel(AiModel("a/b", "B")); container.settings.setAutoMix(false) }
        until("set up") { container.aiReady && container.settings.prefs.value?.autoMix == false }
        val (a, b) = songs; fun now() = container.own.now.value
        container.player.play(listOf(a, b, a, b), 0); until("playing") { now().playing && now().durationMs > 0 }
        var done: Result<Unit>? = null
        container.scope.launch { done = runCatching { container.mixQueue() } }; until("mixed") { done != null }
        assertNull(done!!.exceptionOrNull()); until("in its order") { now().queue == listOf(a, b, b, a) }
        // Close to the end of a song the next one is being read already. Taking that back makes the player load for a moment.
        until("plays on") { now().playing }; assertEquals(0, now().index); assertTrue("Only what's to come: ${aiAsked.last()}", "3. " in aiAsked.last() && "4. " !in aiAsked.last())
        // Shuffled, with a song that played already.
        container.own.load(NowPlaying(listOf(a, b, a, b, a), 2, shuffle = true, order = listOf(1, 2, 0, 4, 3)), 0, play = true); until("shuffled") { now().order == listOf(1, 2, 0, 4, 3) && now().playing }
        done = null; container.scope.launch { done = runCatching { container.mixQueue() } }; until("mixed again") { done != null && !now().shuffle }
        until("what played comes first") { now().index == 1 && now().queue == listOf(b, a, b, a, a) }
        // Too little left, and every new queue by itself.
        container.player.play(listOf(a, b)); until("short") { now().queue.size == 2 }
        done = null; container.scope.launch { done = runCatching { container.mixQueue() } }; until("said why") { done?.exceptionOrNull() is AiException }
        container.scope.launch { container.settings.setAutoMix(true) }; until("on") { container.settings.prefs.value?.autoMix == true }
        val asked = aiAsked.size; container.player.play(listOf(a, b, a, b), 0, shuffle = true); until("by itself") { aiAsked.size > asked && !now().shuffle }
        container.player.play(listOf(a, b, a, b), 0); repeat(60) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)); Thread.sleep(5) }
        assertEquals("An album stays as it is", asked + 1, aiAsked.size)
        container.scope.launch { container.settings.setAutoMix(false); container.settings.setAiKey(null); container.settings.setAiModel(null) }; until("off") { container.settings.prefs.value?.let { !it.autoMix && it.aiKey == null && it.aiModel == null } == true }
    }

    /** Android may stop the player to save memory. What was on then waits, and "play" goes on with it. */
    @Test fun playsOnAfterAndroidStoppedThePlayer() {
        container.player.play(songs)
        until("playing") { container.own.now.value.let { it.playing && it.durationMs > 0 } }
        container.own.saveNow()
        until("kept") { File(app.filesDir, "queue.json").let { it.exists() && songs[1] in it.readText() } }
        serviceController.destroy(); stopped = true
        until("nothing plays") { container.own.now.value.let { !it.playing && !it.wanted } }
        val again = Robolectric.buildService(PlaybackService::class.java).create()
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, PlaybackService::class.java), again.get().onBind(Intent(MediaSessionService.SERVICE_INTERFACE)))
        container.player.toggle()
        until("goes on") { container.own.now.value.let { it.playing && it.queue == songs } }
        again.destroy()
    }

    /** The page that signs in closes as soon as there's a token. */
    @Test fun signingInFinishesWithoutItsPage() {
        container.scope.launch { container.signOut() }
        until("signed out") { container.settings.prefs.value?.token == null && container.library.state.value.albums.isEmpty() }
        val page = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main)
        page.launch { container.signIn("tok") }
        until("a token") { container.settings.prefs.value?.token != null }
        page.cancel()
        until("library") { container.library.state.value.albums.isNotEmpty() }
    }

    @Test fun getsANewLinkWhenTheOldOneClosed() {
        closedUpTo = 1 // Only the first link is dead.
        container.player.play(songs.take(1))
        until("playing") { container.player.now.value.playing }
        assertEquals(2, linksGiven)
    }

    @Test fun playingAgainNeedsNoNewData() {
        container.player.play(songs.take(1))
        until("ended") { container.player.now.value.songId != null && !container.player.now.value.playing && container.cachedBytes >= flac.size }
        val before = box.asked.size
        container.player.play(songs.take(1))
        until("playing again") { container.player.now.value.playing }
        assertEquals(before, box.asked.size)
    }

    /** Robolectric's phone starts on mobile data. */
    private fun network(vararg capabilities: Int) {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        val now = ShadowNetworkCapabilities.newInstance()
        capabilities.forEach { shadowOf(now).addCapability(it) }
        shadowOf(manager).setNetworkCapabilities(manager.activeNetwork, now)
        shadowOf(manager).networkCallbacks.toList().forEach { it.onCapabilitiesChanged(manager.activeNetwork!!, now) }
    }

    @Test fun downloadedSongsPlayWithoutTorBox() {
        val online = intArrayOf(NetworkCapabilities.NET_CAPABILITY_INTERNET, NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        network(*online)
        until("settings") { container.settings.prefs.value != null }
        container.offline.download(songs.take(1))
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(5) }
        assertFalse("Waits for Wi-Fi", container.offline.songs.value.getValue(songs[0]).done); assertEquals(0, linksGiven)
        container.scope.launch { container.settings.setWifiOnly(false) }
        until("downloaded") { container.offline.songs.value[songs[0]]?.done == true }
        assertTrue(container.offline.bytes >= flac.size)
        box.close(); network()
        val album = container.library.state.value.albums.single().songs
        assertEquals("Only what can play is queued", songs.take(1), container.playable(album).map { it.id })
        container.player.play(songs.take(1))
        until("playing offline") { container.player.now.value.playing }
        container.offline.remove(songs.take(1))
        until("removed") { container.offline.bytes == 0L }
        assertTrue(container.offline.songs.value.isEmpty())
    }

    @Test fun aBrokenSongPlaysFromAnotherCopy() {
        var found: List<app.materialbox.music.data.Song>? = null
        container.scope.launch { found = container.addons.search(container.addons.install("${box.url}/shelf/manifest.json"), "Guest Lanterns").songs }
        until("search") { found != null }
        container.addons.remember(found!!)
        val bad = found!!.first()
        container.player.play(listOf(bad.id))
        until("playing") { container.player.now.value.playing }
        assertEquals(2, brokenAsked); assertEquals("Only the same recording", 0, wrongCopies)
        assertEquals(found!!.last().id, container.addons.standIn(bad.id))
        assertEquals("Still the song that was picked", bad.id, container.player.now.value.songId)
        container.addons.remember(found!!)
        assertEquals("Finding it again doesn't undo that", found!!.last().id, container.addons.standIn(bad.id))

        // The addon was added again by another link, so the song seems to come from one that's gone.
        val orphan = found!!.last().copy(id = "addon:gone:QQ"); container.addons.remember(listOf(orphan))
        container.player.play(listOf(orphan.id))
        until("playing again") { container.player.now.value.let { it.playing && it.songId == orphan.id } }
        assertEquals(found!!.last().title, container.song(container.addons.standIn(orphan.id)!!)!!.title)

        // Some addons don't say how long a song is. One that nobody has is passed over.
        val short = orphan.copy(id = "addon:gone:QR", durationMs = 0); val nowhere = orphan.copy(id = "addon:gone:QS", title = "Nobody Knows This One")
        container.addons.remember(listOf(short, nowhere))
        container.player.play(listOf(nowhere.id, short.id))
        until("the one after it") { container.player.now.value.let { it.playing && it.songId == short.id } }

        // With no other copy, it says who's to blame.
        val alone = found!!.first { it.durationMs > 80_000 }
        container.player.play(listOf(alone.id))
        until("error") { container.playbackError.value != null }
        assertEquals("The server with this song can't open it right now (error 500). Try again later.", container.playbackError.value)
    }

    @Volatile private var shelfDoes = ""

    /** However an addon fails, another one that has the song plays it. */
    @Test fun anotherAddonStepsIn() {
        for (trouble in listOf("nothing", "nonsense", "junk")) {
            shelfDoes = trouble
            var found: List<app.materialbox.music.data.Song>? = null
            container.scope.launch {
                container.addons.installed.value.forEach { container.addons.remove(it.key) }
                val shelf = container.addons.install("${box.url}/shelf/manifest.json"); container.addons.install("${box.url}/lamp/manifest.json")
                found = container.addons.search(shelf, "x").songs.map { it.copy(id = "${it.id}") }
            }
            until("search") { found != null }
            val song = found!!.single(); container.addons.remember(found!!); container.addons.setStandIn(song.id, null)
            container.player.play(listOf(song.id))
            until("$trouble: the other one") { container.own.now.value.let { it.playing && it.durationMs > 0 } }
            assertEquals(song.id, container.own.now.value.songId); assertNull(container.playbackError.value)
            assertEquals("Lamp", container.addons.installed.value.first { container.addons.standIn(song.id)!!.startsWith("addon:${it.key}:") }.name)
            container.own.stop(); until("quiet") { !container.own.now.value.playing }
        }
        // Nobody has one that plays: it says so, and doesn't try for ever.
        shelfDoes = "junk"; var alone: List<app.materialbox.music.data.Song>? = null
        container.scope.launch { container.addons.installed.value.forEach { container.addons.remove(it.key) }; alone = container.addons.search(container.addons.install("${box.url}/shelf/manifest.json"), "y").songs }
        until("only one") { alone != null }; container.addons.remember(alone!!); container.addons.setStandIn(alone!!.single().id, null)
        container.player.play(listOf(alone!!.single().id)); until("the reason") { container.playbackError.value != null }
        assertEquals("This phone can't play this file.", container.playbackError.value)
    }

    @Test fun songsFromAddonsStreamWithoutTorBox() {
        var found: List<app.materialbox.music.data.Song>? = null
        container.scope.launch { found = container.addons.search(container.addons.install("${box.url}/shelf/manifest.json"), "x").songs }
        until("search") { found != null }
        closedUpTo = 1 // The first address is refused, so it asks once more.
        container.addons.remember(found!!)
        container.player.play(found!!.map { it.id })
        until("playing") { container.player.now.value.playing }
        assertEquals(2, shelfAsked); assertEquals("yes", shelfHeader)
        assertTrue("TorBox isn't involved", box.asked.none { "requestdl" in it || "create" in it })
        container.player.play(songs.take(1))
        until("back to TorBox") { container.player.now.value.songId == songs[0] && container.player.now.value.playing }
    }

    @Test fun theNextVersionPlaysWhenTheFirstDoesNotOpen() {
        var found: List<app.materialbox.music.data.Song>? = null
        container.scope.launch { found = container.addons.search(container.addons.install("${box.url}/crate/manifest.json"), "x").songs }
        until("search") { found != null }
        container.addons.remember(found!!); val id = found!!.single().id
        container.player.play(listOf(id))
        until("playing") { container.player.now.value.playing }
        assertEquals(1, brokenAsked); assertTrue(container.addons.stream(id).url.endsWith("/cdn/1/0"))
    }

    @Test fun eachConnectionHasItsOwnQuality() {
        sizes = true; network(NetworkCapabilities.NET_CAPABILITY_INTERNET, NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        fun set(wifi: Quality, mobile: Quality, saved: Quality) { container.scope.launch { container.settings.run { setWifiOnly(false); setQuality(wifi); setMobileQuality(mobile); setDownloadQuality(saved) } }
            until("settings") { container.settings.prefs.value?.let { it.quality == wifi && it.mobileQuality == mobile && it.downloadQuality == saved && !it.wifiOnly } == true } }
        set(Quality.LOW, Quality.LOW, Quality.MEDIUM)
        var found: List<app.materialbox.music.data.Song>? = null
        container.scope.launch { found = container.addons.search(container.addons.install("${box.url}/crate/manifest.json"), "x").songs }
        until("search") { found != null }
        container.addons.remember(found!!); val id = found!!.single().id
        container.player.play(listOf(id)); until("playing") { container.player.now.value.playing }
        assertEquals(setOf("128"), opened.map { it.substringBefore(' ') }.toSet())
        until("what it is") { container.player.now.value.sound != null }; assertEquals("Lossless", container.player.now.value.sound!!.label)
        // The one that plays stays as it is, and the download is another file.
        opened.clear(); container.download(found!!); until("downloaded") { container.offline.songs.value[id]?.done == true }
        assertEquals(setOf("320"), opened.map { it.substringBefore(' ') }.toSet()); assertTrue(container.addons.savedAs(id)!!.what.startsWith("mp3/320/"))
        opened.clear(); container.player.play(listOf(id)); until("the download playing") { container.player.now.value.playing }
        assertEquals("From the phone", emptyList<String>(), opened.toList())
        set(Quality.LOSSLESS, Quality.LOSSLESS, Quality.LOSSLESS)
    }

    @Test fun downloadedAddonSongsPlayWithoutTheAddon() {
        network(NetworkCapabilities.NET_CAPABILITY_INTERNET, NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        container.scope.launch { container.settings.setWifiOnly(false) }
        var found: List<app.materialbox.music.data.Song>? = null
        container.scope.launch { found = container.addons.search(container.addons.install("${box.url}/shelf/manifest.json"), "x").songs }
        until("search") { found != null && container.settings.prefs.value?.wifiOnly == false }
        closedUpTo = 1 // The first address is refused here too.
        container.download(found!!)
        val id = found!!.single().id
        until("downloaded") { container.offline.songs.value[id]?.done == true }
        assertTrue(container.offline.bytes >= flac.size); assertEquals("yes", shelfHeader)
        assertTrue("Nothing goes into TorBox", box.asked.none { "requestdl" in it || "create" in it })
        container.scope.launch { container.addons.remove(container.addons.installed.value.single().key) }
        until("removed") { container.addons.installed.value.isEmpty() }
        box.close(); network()
        assertEquals("Borrowed", container.addons.songs.value.getValue(id).title)
        container.player.play(listOf(id))
        until("playing offline") { container.player.now.value.playing }
    }

    @Test fun aSongThatIsGoneIsSkipped() {
        val skipped = java.util.concurrent.CopyOnWriteArrayList<String>()
        container.scope.launch { container.skipped.collect { skipped += it } }
        missing = setOf("0")
        container.player.play(songs)
        until("the next song") { container.player.now.value.songId == songs[1] && container.player.now.value.playing }
        assertEquals(listOf(songs[0]), skipped.toList()); assertEquals(null, container.playbackError.value)

        // Nothing left to go on with, even when the queue starts over.
        container.player.toggle(); until("paused") { !container.player.now.value.playing }; container.clearCache()
        missing = setOf("0", "1"); skipped.clear()
        container.player.play(songs)
        until("the reason") { container.playbackError.value != null }
        assertTrue(container.playbackError.value, container.playbackError.value!!.endsWith("over (error 404)."))
        assertEquals(listOf(songs[0]), skipped.toList()); assertFalse(container.player.now.value.playing)
    }

    @Test fun saysWhyItCannotPlay() {
        limit = true
        container.player.play(songs.take(1))
        until("message") { container.playbackError.value != null }
        assertEquals("You've reached TorBox's daily limit.", container.playbackError.value)
        assertFalse(container.player.now.value.playing)
        limit = false
        container.player.toggle()
        until("playing after a retry") { container.player.now.value.playing }
        assertEquals(null, container.playbackError.value)
    }

    private val exo get() = (PlaybackService::class.java.getDeclaredField("session").apply { isAccessible = true }.get(serviceController.get()) as androidx.media3.session.MediaSession).player
    /** Commands the player hasn't answered. While there are any, it shows what it expects instead of what it does. */
    private fun unanswered() = exo.javaClass.getDeclaredField("pendingOperationAcks").apply { isAccessible = true }.getInt(exo)

    /** The queue from last time can have songs that nothing is known about any more. */
    @Test fun aForgottenSongDoesNotConfuseThePlayer() {
        val forgotten = "addon:gone:1"
        container.player.play(listOf(songs[0], forgotten, songs[1]), start = 2)
        until("playing") { container.own.now.value.playing }
        assertEquals(songs[1], container.own.now.value.songId); assertEquals(0, unanswered())
        // From last time, shuffled, and at a song that's gone: the one after it is next.
        container.own.load(NowPlaying(listOf(songs[0], songs[1], forgotten), 2, shuffle = true, order = listOf(2, 1, 0), added = setOf(forgotten)), 1_000, play = true)
        until("the next one") { container.own.now.value.let { it.playing && it.queue == songs && it.order == listOf(1, 0) } }
        assertEquals(songs[1], container.own.now.value.songId); assertTrue(container.own.now.value.added.isEmpty()); assertEquals(0, unanswered())
        // Nothing left at all.
        container.own.load(NowPlaying(listOf(forgotten), 0), 1_000, play = true); until("empty") { container.own.now.value.queue.isEmpty() }
        container.player.play(songs); until("still works") { container.own.now.value.playing }
    }

    @Test fun swipingChangesTheSong() {
        loadTones(*Array(3) { tone(-14.0) })
        val ids = container.library.state.value.albums.sortedBy { it.title }.map { it.songs.single().id }
        container.player.play(ids, 1); until("playing") { container.player.now.value.playing }; container.player.toggle(); until("paused") { !container.player.now.value.wanted }
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides container) { MusicTheme(ThemeMode.DARK) {
                val now by container.player.now.collectAsState(); val sheet = rememberPlayerSheet(); val song = now.songId?.let(container::song) ?: return@MusicTheme
                Box(Modifier.testTag("bar").fillMaxWidth()) { DockPlayer(now, song, sheet, 2000f) }
            } }
        }
        val bar = compose.onNodeWithTag("bar"); fun at() = container.player.now.value.index
        fun swipe(what: () -> Unit, to: Int) { what(); until("song $to") { compose.waitForIdle(); at() == to }; compose.mainClock.advanceTimeBy(2_000); compose.waitForIdle(); compose.onNodeWithText(container.song(ids[to])!!.title).assertExists() }
        // Far enough into the song that the button would only start it again.
        container.player.seekTo(3_500); until("there") { container.player.positionMs >= 3_500 }
        swipe({ bar.performTouchInput { swipeRight() } }, 0); assertFalse("It stays paused", container.player.now.value.wanted)
        // There's nothing before the first song.
        bar.performTouchInput { swipeRight() }; compose.mainClock.advanceTimeBy(2_000); compose.waitForIdle(); assertEquals(0, at())
        swipe({ bar.performTouchInput { swipeLeft() } }, 1); swipe({ bar.performTouchInput { swipeLeft() } }, 2)
        // Not far enough, and slowly.
        bar.performTouchInput { down(center); repeat(5) { moveBy(Offset(width * 0.04f, 0f)) }; advanceEventTime(500); up() }; compose.mainClock.advanceTimeBy(2_000); compose.waitForIdle(); assertEquals(2, at())
        container.player.repeat(Repeat.ALL); until("repeat") { container.player.now.value.repeat == Repeat.ALL }; compose.waitForIdle()
        swipe({ bar.performTouchInput { swipeLeft() } }, 0)
    }

    @Test fun songsInTheQueueAreNotForgotten() {
        val some = container.library.state.value.songs.getValue(songs[0]); fun other(n: Int) = some.copy(id = "addon:x:$n", albumId = "addon:x")
        container.addons.remember(listOf(other(0))); container.own.load(NowPlaying(listOf("addon:x:0")), 0, play = false)
        until("queued") { container.own.now.value.songId == "addon:x:0" }
        container.addons.remember((1..1_100).map(::other)); container.addons.remember(listOf(other(2_000)))
        assertTrue(container.addons.songs.value.size < 1_100); assertEquals(other(0), container.song("addon:x:0"))
    }

    /** Pressing anything in any order, with slow and broken links in between. */
    @Test fun staysInStepWhateverIsPressed() {
        loadTones(*Array(6) { tone(-14.0) })
        val ids = List(6) { "torrent:${it + toneFrom}:0" }
        val r = kotlin.random.Random(17); val did = ArrayList<String>()
        fun n() = container.own.now.value
        repeat(25) { round ->
            badly = if (round % 2 == 0) 0 else 40
            repeat(10) {
                val some = (ids + "addon:gone:1").shuffled(r).take(r.nextInt(1, 6))
                when (val what = r.nextInt(17)) {
                    0, 1 -> { did += "play $some"; container.player.play(some, r.nextInt(some.size), r.nextBoolean()) }
                    2 -> { did += "next"; container.player.next() }
                    3 -> { did += "previous"; container.player.previous() }
                    4 -> { did += "playNext $some"; container.player.playNext(some) }
                    5 -> { did += "add $some"; container.player.addToQueue(some) }
                    6 -> if (n().queue.isNotEmpty()) r.nextInt(n().queue.size).let { did += "remove $it"; container.player.remove(it) }
                    7, 8 -> { did += "toggle"; container.player.toggle() }
                    9 -> { did += "seek"; container.player.seekTo(r.nextLong(0, 2_100)) }
                    10 -> r.nextBoolean().let { did += "shuffle $it"; container.player.shuffle(it) }
                    11 -> r.nextInt(3).let { did += "repeat $it"; container.player.repeat(it) }
                    12 -> if (n().queue.isNotEmpty()) r.nextInt(n().queue.size).let { did += "skipTo $it"; container.player.skipTo(it) }
                    13 -> r.nextBoolean().let { go -> val o = some.indices.shuffled(r).takeIf { r.nextBoolean() }; did += "load $some $o $go"; container.own.load(NowPlaying(some, r.nextInt(some.size), shuffle = o != null, order = o), r.nextLong(0, 2_100), go) }
                    14 -> { did += "extend"; container.own.extend(some[0], n().number) }
                    15 -> { did += "sleep"; container.connect.setSleep(if (r.nextBoolean()) SleepTimer.END_OF_SONG else null) }
                    else -> { did += "fade"; container.own.fade(r.nextFloat()) }
                }
                repeat(r.nextInt(0, 12)) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(2) }
            }
            container.connect.setSleep(null)
            badly = 0; did += "--"; container.player.play(ids, 0)
            val end = System.currentTimeMillis() + 15_000
            while (!(n().playing && container.own.positionMs > 200 && unanswered() == 0)) {
                if (System.currentTimeMillis() > end) throw AssertionError("round $round: ${n()} at ${container.own.positionMs}, unanswered ${unanswered()}, exo state ${exo.playbackState}, error ${exo.playerError} after ${did.takeLast(24)}")
                // On a busy computer the songs would otherwise be over before the answers are here.
                shadowOf(Looper.getMainLooper()).run { if (unanswered() > 0) idle() else idleFor(Duration.ofMillis(20)) }; Thread.sleep(2)
            }
            did.clear()
        }
    }
}
