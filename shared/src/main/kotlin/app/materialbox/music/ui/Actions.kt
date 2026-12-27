package app.materialbox.music.ui

import app.materialbox.music.data.Album
import app.materialbox.music.data.Smart
import app.materialbox.music.data.Song

/** What tapping things does, the same on every screen. */
class Actions(val album: (Album) -> Unit, val artist: (String) -> Unit, val play: (songs: List<Song>, start: Int, shuffle: Boolean) -> Unit, val add: () -> Unit = {}, val liked: () -> Unit = {}, val playlist: (String) -> Unit = {}, val ask: () -> Unit = {}, val history: () -> Unit = {}, val smart: (Smart) -> Unit = {}, val recap: (Int) -> Unit = {}, val decade: (Int) -> Unit = {}, val releases: () -> Unit = {}, /** What music was played from, for the top of Home. */ private val played: (String) -> Unit = {}) {
    /** The same, but playing something remembers that it came from this playlist, or from Liked Songs. */
    fun from(id: String) = Actions(album, artist, { songs, start, shuffle -> play(songs, start, shuffle); played(id) }, add, liked, playlist, ask, history, smart, recap, decade, releases, played)
}
