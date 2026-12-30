package app.materialbox.music.data

import kotlinx.serialization.Serializable

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** How the whole app looks and moves. */
enum class AppStyle(val label: String) { MATERIAL("Material"), GLASS("Liquid glass") }

/** How the full player looks: the app's own style, and those of other apps. */
enum class PlayerStyle(val label: String) { MB("MB Music"), SPOTIFY("Spotify"), TIDAL("Tidal"), APPLE("Apple Music") }

/** One download in the TorBox account, with only what the library needs. */
@Serializable
data class Download(
    /** torrent, usenet or webdl. */
    val type: String,
    val id: Long,
    val name: String,
    val addedAt: String = "",
    val files: List<RemoteFile> = emptyList(),
    /** Kept by TorBox even when nobody uses it. */
    val airlocked: Boolean = false,
    val tags: List<String> = emptyList(),
)

@Serializable
data class RemoteFile(val id: Long, val path: String, val size: Long = 0)

/** Where a file lives in TorBox. Its text form is a song's id, and never changes, unlike a download link. */
data class FileRef(val type: String, val download: Long, val file: Long) {
    override fun toString() = "$type:$download:$file"

    companion object {
        fun parse(text: String): FileRef? {
            val p = text.split(':')
            if (p.size != 3) return null
            return FileRef(p[0], p[1].toLongOrNull() ?: return null, p[2].toLongOrNull() ?: return null)
        }
    }
}

@Serializable
data class Song(
    val id: String,
    val title: String,
    val artist: String?,
    val albumId: String,
    val album: String,
    val disc: Int?,
    val track: Int?,
    val format: String,
    val size: Long,
    val durationMs: Long = 0,
    /** Only for songs from addons, whose covers and sometimes files have a plain web address. */
    val coverUrl: String? = null,
    val streamUrl: String? = null,
    /** Another copy of the same song that plays in its place, because its own file is broken. */
    val standIn: String? = null,
    /** Which copy and which of its files a download was begun with, so it's carried on with the same one. */
    val savedAs: String? = null,
) {
    val fromAddon get() = id.startsWith(Addons.PREFIX)
}

data class Album(
    val id: String,
    val title: String,
    val artist: String?,
    val year: Int?,
    val songs: List<Song>,
    /** The picture that came with the album, as a TorBox file. */
    val coverFile: String? = null,
    val addedAt: String = "",
    val coverUrl: String? = null,
) {
    val fromAddon get() = id.startsWith(Addons.PREFIX)
}

/** What a song's own tags say. They win over anything guessed from file names. */
@Serializable
data class Tags(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    val year: Int? = null,
    val track: Int? = null,
    val disc: Int? = null,
    val durationMs: Long = 0,
    /** The names were looked up, because the song itself has none. */
    val guessed: Boolean = false,
) {
    val nameless get() = album == null && !guessed
}
