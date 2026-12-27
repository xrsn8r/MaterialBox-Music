package app.materialbox.music.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import app.materialbox.music.data.Album
import app.materialbox.music.data.AppleMusic
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.Song
import app.materialbox.music.data.attempt

/** Finds the page on Apple Music and hands its link on. */
@Composable
private fun rememberShareMusic(): (name: String, find: suspend (AppleMusic) -> AppleMusic.Link) -> Unit {
    val container = LocalAppContainer.current; val say = rememberToast(); val send = rememberSendLink()
    return { name, find ->
        say("Finding it on Apple Music…")
        container.share {
            val link = attempt { find(container.appleMusic) }.getOrNull()
            if (link == null) say("Apple Music couldn't be reached")
            else { if (!link.exact) say("No exact match, so this link opens a search"); send(link.url, name) }
        }
    }
}

@Composable
internal fun ShareSongItem(song: Song, close: () -> Unit) {
    val share = rememberShareMusic()
    DropdownMenuItem({ Text("Share Apple Music link") }, { close(); share(song.title) { it.song(song.title, song.artist, song.album, song.durationMs) } }, leadingIcon = { Icon(Icons.Rounded.Share, null) })
}

@Composable
internal fun ShareAlbumButton(album: Album) {
    val share = rememberShareMusic()
    if (album.id == MusicParser.LOOSE) return
    FilledTonalIconButton({ share(album.title) { it.album(album.title, album.artist, album.songs.size) } }) { Icon(Icons.Rounded.Share, "Share Apple Music link") }
}
