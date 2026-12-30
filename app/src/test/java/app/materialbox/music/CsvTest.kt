package app.materialbox.music

import app.materialbox.music.data.Csv
import app.materialbox.music.data.Entry
import app.materialbox.music.data.Playlist
import app.materialbox.music.data.Song
import org.junit.Assert.assertEquals
import org.junit.Test

class CsvTest {
    private fun song(title: String, artist: String?, ms: Long = 0) = Song(title, title, artist, "a", "Night Bus", null, 1, "flac", 1, ms)

    @Test fun aRowForEachSong() {
        val p = Playlist("1", "Late, trains", entries = listOf(
            Entry("a", "own", "Harbour", listOf("Ivy Lane"), 0, song("Harbour", "Ivy Lane", 201_000)),
            Entry("b", "own", "Say \"Hello\"", listOf("Moss", "Ferry"), 185_000, song("Say \"Hello\"", null)),
            Entry("c", "x", "Not found, anywhere", listOf("Sältwind", "Kestrel"), 99_000, looked = true),
        ))
        assertEquals(
            "Track name,Artist name,Album,Playlist name,Duration (ms)\r\n" +
                "Harbour,Ivy Lane,Night Bus,\"Late, trains\",201000\r\n" +
                "\"Say \"\"Hello\"\"\",\"Moss, Ferry\",Night Bus,\"Late, trains\",185000\r\n" +
                "\"Not found, anywhere\",\"Sältwind, Kestrel\",,\"Late, trains\",99000\r\n",
            Csv.write(Csv.of(p)),
        )
        assertEquals("Harbour,,Night Bus,Liked Songs,", Csv.write(Csv.of("Liked Songs", listOf(song("Harbour", null)))).lines()[1])
    }

    @Test fun namesThatFitAFile() {
        assertEquals("Late trains.csv", Csv.fileName("Late trains")); assertEquals("AC DC what.csv", Csv.fileName("AC/DC: what?")); assertEquals("Playlist.csv", Csv.fileName(" ../ ")); assertEquals(84, Csv.fileName("x".repeat(200)).length)
    }
}
