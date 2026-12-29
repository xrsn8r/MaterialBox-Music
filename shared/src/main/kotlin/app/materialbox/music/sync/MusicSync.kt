package app.materialbox.music.sync

import app.materialbox.common.SyncEngine
import app.materialbox.common.SyncSpace
import app.materialbox.common.Synced
import app.materialbox.common.SyncException
import app.materialbox.music.data.FoundClips
import kotlinx.coroutines.CoroutineScope
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.File

/** Keeps likes, playlists, addons and settings the same on every device. */
class MusicSync(http: OkHttpClient, file: File, scope: CoroutineScope, deviceName: String, parts: List<Synced>, now: () -> Long = System::currentTimeMillis) :
    SyncEngine(SyncSpace("music", version = 5, name = "music", locked = "your music was"), http, file, scope, deviceName, parts, now) {
    /** An album's moving cover, if the server can look for them. Null when there's none. */
    suspend fun movingCover(artist: String, album: String): FoundClips? {
        val (server, token) = signedInTo ?: throw SyncException("Sign in under Sync first: your sync server finds these covers.")
        val url = "$server/api/music/cover".toHttpUrl().newBuilder().addQueryParameter("artist", artist).addQueryParameter("album", album).build()
        val (code, text) = api.raw("GET", url.toString(), token)
        return when (code) {
            200 -> api.read(FoundClips.serializer(), text)
            // An older server answers 404 without saying anything.
            404 -> if ("error" in text) null else throw SyncException("Your sync server needs an update to 1.18.0 or later first.", code)
            503 -> throw SyncException("The cover finder isn't turned on. The sync server's guide says how, under Moving covers.", code)
            else -> throw api.refusal(code, text)
        }
    }
}
