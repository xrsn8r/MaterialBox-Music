package app.materialbox.music

import java.io.File

/** Opens the real window on a pretend TorBox: `./gradlew -p desktop tryIt`. */
object TryIt {
    @JvmStatic fun main(args: Array<String>) {
        val songs = File(args[0]).listFiles()!!.sorted()
        lateinit var box: FakeTorBox
        box = FakeTorBox { path, q, ex ->
            when {
                path.endsWith("/mylist") -> ok(songs.withIndex().joinToString(",", "[", "]") { (i, f) -> """{"id":${i + 1},"name":"${f.nameWithoutExtension}","download_type":"torrent","created_at":"2026-01-0${i + 1}","cached":true,"files":[{"id":0,"name":"${f.nameWithoutExtension}/${f.name}","size":${f.length()}}]}""" })
                path.endsWith("/requestdl") -> ok("\"${box.url}/cdn/${q["torrent_id"]}\"")
                path.startsWith("/cdn/") -> {
                    val all = songs[path.substringAfterLast('/').toInt() - 1].readBytes()
                    val from = ex.requestHeaders.getFirst("Range")?.substringAfter("bytes=")?.substringBefore('-')?.toInt() ?: 0
                    if (from > 0) ex.responseHeaders.add("Content-Range", "bytes $from-${all.size - 1}/${all.size}")
                    (if (from > 0) 206 else 200) to all.copyOfRange(from, all.size)
                }
                else -> no(404, "NOT_FOUND")
            }
        }
        open(AppContainer.home().apply { mkdirs() }) { home -> AppContainer(home, Services(box.url, box.url, box.url, box.url, box.url), playerOptions = listOf("--ao=null")).also { app -> kotlinx.coroutines.runBlocking { app.settings.setToken("tok"); app.settings.setFindCovers(false); app.library.refresh() } } }
    }
}
