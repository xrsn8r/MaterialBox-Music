package app.materialbox.music

import app.materialbox.music.player.NowPlaying
import app.materialbox.music.player.OwnPlayer
import app.materialbox.music.player.PlayOrder
import kotlinx.coroutines.flow.MutableStateFlow

/** Plays nothing, but as long as a real one would. Every song takes 200 seconds. */
internal class FakePlayer(private val time: () -> Long) : OwnPlayer {
    override val now = MutableStateFlow(NowPlaying()); override val ready = MutableStateFlow(false)
    private var at = 0L; private var since = 0L; private var jumps = 0
    override val positionMs get() = if (now.value.playing) at + time() - since else at
    private fun set(n: NowPlaying, ms: Long = positionMs) { at = ms; since = time(); now.value = n.copy(wanted = n.playing, durationMs = if (n.queue.isEmpty()) 0 else 200_000, jumps = jumps) }
    override fun play(songs: List<String>, start: Int, shuffle: Boolean) = set(NowPlaying(songs, start, playing = true, shuffle = shuffle, order = if (shuffle) PlayOrder.startingWith(start, songs.size).order else null), 0)
    override fun playNext(songs: List<String>) = now.value.let { n -> set(n.copy(queue = n.queue.take(n.index + 1) + songs + n.queue.drop(n.index + 1))) }
    override fun addToQueue(songs: List<String>) = now.value.let { n -> set(n.copy(queue = n.queue + songs)) }
    override fun remove(index: Int) = now.value.let { n -> set(n.copy(queue = n.queue.filterIndexed { i, _ -> i != index }, index = if (index < n.index) n.index - 1 else n.index)) }
    override fun arrange(songs: List<String>) = now.value.let { n -> val p = n.arranged(songs); set(n.copy(queue = p.map(n.queue::get), index = p.indexOf(n.index), shuffle = false, order = null)) }
    override fun toggle() = set(now.value.copy(playing = !now.value.playing))
    override fun next() = skip(now.value.index + 1)
    override fun previous() = skip(now.value.index - 1)
    private fun skip(to: Int) { if (to in now.value.queue.indices) set(now.value.copy(index = to), 0) }
    override fun skipTo(index: Int) = set(now.value.copy(index = index, playing = true), 0)
    override fun seekTo(ms: Long) { jumps++; set(now.value, ms) }
    override fun shuffle(on: Boolean) = set(now.value.copy(shuffle = on, order = if (on) PlayOrder.startingWith(now.value.index, now.value.queue.size).order else null))
    override fun repeat(to: Int) = set(now.value.copy(repeat = to))
    override fun only() = now.value.let { n -> set(n.copy(queue = listOfNotNull(n.songId), index = 0, shuffle = false, order = null)) }
    override fun pause() = set(now.value.copy(playing = false))
    val loudness = ArrayList<Float>()
    override fun fade(to: Float) { loudness += to }
    override fun load(from: NowPlaying, positionMs: Long, play: Boolean) = set(from.copy(playing = play), positionMs)
}
