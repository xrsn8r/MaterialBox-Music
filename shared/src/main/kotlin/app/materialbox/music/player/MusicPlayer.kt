package app.materialbox.music.player

import kotlinx.coroutines.flow.StateFlow

/** What the screens control: this device's own player or, through Connect, another one's. All calls are on the main thread. */
interface MusicPlayer {
    val now: StateFlow<NowPlaying>
    val positionMs: Long

    fun play(songs: List<String>, start: Int = 0, shuffle: Boolean = false)
    fun playNext(songs: List<String>)
    fun addToQueue(songs: List<String>)
    fun remove(index: Int)
    /** What's still to come plays in this order, and no longer shuffled. The song that's on isn't disturbed. */
    fun arrange(songs: List<String>)
    fun toggle()
    fun next()
    fun previous()
    fun skipTo(index: Int)
    fun seekTo(ms: Long)
    fun shuffle(on: Boolean)
    /** One of [Repeat]. */
    fun repeat(to: Int)
}

/** The player on this device, which can also take over from another one. */
interface OwnPlayer : MusicPlayer {
    /** The songs from last time are back, if there were any. */
    val ready: StateFlow<Boolean>
    fun pause()
    /** Empties the queue except for the current song, which goes on undisturbed. */
    fun only()
    /** Turns the music down without touching the volume you've set, from 1 down to 0. */
    fun fade(to: Float)
    /** Replaces the queue with someone else's: its songs, the song it's at, and how it's shuffled and repeated. */
    fun load(from: NowPlaying, positionMs: Long, play: Boolean)
}

/** How loud this device plays, from 0 to 1. */
interface Volume {
    val level: StateFlow<Float>
    fun set(to: Float)
}
