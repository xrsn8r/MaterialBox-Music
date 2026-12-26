package app.materialbox.music

import app.materialbox.music.player.Repeat
import app.materialbox.music.data.Album
import app.materialbox.music.data.Endless
import app.materialbox.music.data.LibraryState
import app.materialbox.music.data.Song
import app.materialbox.music.data.TopSong
import app.materialbox.music.player.NowPlaying
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EndlessTest {
    private fun song(title: String, artist: String, id: String = "torrent:$artist:$title") = Song(id, title, artist, artist, "$artist album", null, 1, "FLAC", 1, 200_000)
    private val library = LibraryState(listOf("Ivy Lane" to listOf("Harbour", "Rain", "Kites", "Lamps"), "Moss" to listOf("Fern", "Peat"), "Loud Band" to listOf("Noise")).map { (by, all) -> Album(by, "$by album", by, null, all.map { song(it, by) }) })
    private val extra = HashMap<String, Song>()
    private val now = MutableStateFlow(NowPlaying())
    private val on = MutableStateFlow(true)
    private var asked = ArrayList<String>()
    private var searched = ArrayList<String>()
    private var mixes: (String) -> List<TopSong> = { emptyList() }
    private var addon: ((TopSong) -> Song?)? = { t -> song(t.title, t.artist, "addon:x:${t.title}") }

    private fun count(n: NowPlaying) = n.copy(left = (n.queue.size - 1 - n.index).coerceAtMost(NowPlaying.ENOUGH))
    private fun queue(vararg ids: String, index: Int = 0) = count(NowPlaying(ids.toList(), index, playing = true, wanted = true, number = now.value.number + 1))
    private val endless = Endless(now, on, { library }, { library.songs[it] ?: extra[it] }, { asked += it; mixes(it) },
        { addon?.let { a -> { t: TopSong -> searched += t.title; a(t) } } }, { it },
        { s, number -> if (number == now.value.number) { extra[s.id] = s; now.value = count(now.value.copy(queue = now.value.queue + s.id, added = now.value.added + s.id)) } }, pauseMs = 20)

    private fun whileRunning(test: suspend () -> Unit) = runBlocking {
        val scope = CoroutineScope(Dispatchers.Unconfined); scope.launch { endless.run() }
        try { withTimeout(5_000) { test() } } finally { scope.cancel() }
    }
    private fun mix(vararg songs: Pair<String, String>) = songs.map { (t, a) -> TopSong(t, a, "", 200_000, null) }

    @Test fun addsWhatGoesWithTheQueue() = whileRunning {
        mixes = { mix("Fern" to "Moss", "Dune" to "Saltwind", "Tide" to "Saltwind", "Gull" to "Saltwind", "Harbour" to "Ivy Lane", "Wick" to "Kestrel") }
        now.value = queue("torrent:Ivy Lane:Harbour")
        now.first { it.added.size >= 5 }
        val added = now.value.added.map { extra.getValue(it) }
        assertEquals("Asked about the artist in the queue", listOf("Ivy Lane"), asked)
        assertTrue("Your own and an addon's: $added", added.any { it.fromAddon } && added.any { !it.fromAddon })
        assertTrue("Only what goes with it", added.none { it.artist == "Loud Band" })
        assertTrue("Nothing twice", added.none { it.title == "Harbour" } && now.value.queue.distinct().size == now.value.queue.size)
        assertTrue("Not one artist all the time", added.groupBy { it.artist }.values.all { it.size <= 2 })
    }

    @Test fun waitsUntilTheQueueIsAlmostOver() = whileRunning {
        mixes = { mix("Dune" to "Saltwind") }
        now.value = queue("torrent:Ivy Lane:Harbour", "torrent:Ivy Lane:Rain", "torrent:Ivy Lane:Kites", "torrent:Ivy Lane:Lamps", "torrent:Moss:Fern")
        delay(50); assertTrue(asked.isEmpty())
        now.value = count(now.value.copy(index = 2))
        now.first { it.added.isNotEmpty() }
    }

    @Test fun keepsToTheSongsYouChose() = whileRunning {
        mixes = { by -> if (by == "Ivy Lane") mix("Dune" to "Saltwind", "Tide" to "Wren") else mix("Noise" to "Loud Band") }
        now.value = queue("torrent:Ivy Lane:Harbour").copy(queue = listOf("torrent:Ivy Lane:Harbour", "torrent:Moss:Fern"), index = 1, added = setOf("torrent:Moss:Fern"), left = 0)
        now.first { it.added.size > 1 }
        assertEquals("Not from what joined by itself", setOf("Ivy Lane"), asked.toSet())
    }

    @Test fun aStationFollowsItsSong() = whileRunning {
        mixes = { by -> if (by == "Ivy Lane") mix("Dune" to "Saltwind", "Tide" to "Wren", "Wick" to "Kestrel") else mix("Noise" to "Loud Band") }
        on.value = false
        now.value = queue("torrent:Ivy Lane:Harbour"); delay(50); assertTrue("Off, so nothing joins", asked.isEmpty())
        endless.radio.value = Endless.Radio("torrent:Ivy Lane:Harbour", now.value.number)
        now.first { it.added.size >= 3 }
        // A song you add yourself doesn't change what the station is about.
        now.value = count(now.value.copy(queue = now.value.queue + "torrent:Moss:Fern", index = now.value.queue.size)); withTimeoutOrNull(300) { now.first { it.added.size > 9 } }
        assertEquals(setOf("Ivy Lane"), asked.toSet())
        // Another queue isn't the station any more.
        val n = asked.size; now.value = queue("torrent:Moss:Fern"); delay(80); assertEquals(n, asked.size)
    }

    @Test fun staysAwayWhenItIsNotWanted() = whileRunning {
        mixes = { mix("Dune" to "Saltwind") }
        val one = queue("torrent:Ivy Lane:Harbour")
        now.value = one.copy(repeat = Repeat.ALL); delay(30)
        now.value = one.copy(wanted = false); delay(30)
        on.value = false; now.value = one; delay(30)
        assertTrue(asked.isEmpty() && now.value.added.isEmpty())
        on.value = true; now.first { it.added.isNotEmpty() }
    }

    @Test fun withoutAddonsOnlyYourOwnMusic() = whileRunning {
        addon = null
        mixes = { mix("Dune" to "Saltwind", "Fern" to "Moss") }
        now.value = queue("torrent:Ivy Lane:Harbour")
        now.first { it.added.size >= 3 }
        assertTrue(searched.isEmpty() && now.value.added.all { it.startsWith("torrent") })
    }

    @Test fun withoutAConnectionItKeepsToTheArtistAndTriesAgain() = whileRunning {
        mixes = { throw IOException("offline") }
        now.value = queue("torrent:Loud Band:Noise")
        endless.state.first { it == Endless.State.NOTHING }
        assertTrue(now.value.added.isEmpty())
        mixes = { mix("Dune" to "Saltwind") }
        now.first { it.added.isNotEmpty() }
        assertEquals("Looked for once", 1, searched.count { it == "Dune" })
        now.value = queue("torrent:Ivy Lane:Harbour"); mixes = { throw IOException("offline") }
        now.first { it.added.size >= 3 }
        assertTrue(now.value.added.all { "Ivy Lane" in it })
    }
}
