package app.materialbox.music

import app.materialbox.music.data.Download
import app.materialbox.music.data.MusicLibrary
import app.materialbox.music.data.MusicParser
import app.materialbox.music.data.MusicParser.Folder
import app.materialbox.music.data.MusicParser.Name
import app.materialbox.music.data.RemoteFile
import app.materialbox.music.data.Tags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicParserTest {
    private fun download(name: String, vararg paths: String, at: String = "2026-01-01", id: Long = 1) =
        Download("torrent", id, name, at, paths.mapIndexed { i, p -> RemoteFile(i.toLong(), p, 1_000) })

    @Test fun readsFolderNames() {
        val expected = mapOf(
            "The Meadowlarks - Paper Boats (1997) [FLAC]" to Folder("The Meadowlarks", "Paper Boats", 1997),
            "The Meadowlarks - 1997 - Paper Boats [24-96]" to Folder("The Meadowlarks", "Paper Boats", 1997),
            "The Meadowlarks - Paper Boats (Deluxe Edition) (2017) {CAT-01} [WEB FLAC]" to Folder("The Meadowlarks", "Paper Boats (Deluxe Edition)", 2017),
            "Ivy Lane - 1989" to Folder("Ivy Lane", "1989", null),
            "Ivy Lane - 1989 (2014) [320]" to Folder("Ivy Lane", "1989", 2014),
            "2003 - Night Bus" to Folder(null, "Night Bus", 2003),
            "2003 Night Bus" to Folder(null, "Night Bus", 2003),
            "Paper Boats" to Folder(null, "Paper Boats", null),
            "Ivy Lane – Night Bus – FLAC" to Folder("Ivy Lane", "Night Bus", null),
            "Ivy_Lane-Night_Bus-WEB-FLAC-2003-GRP" to Folder("Ivy Lane", "Night Bus", 2003),
            "Ivy.Lane.-.Night.Bus.(2003)" to Folder("Ivy Lane", "Night Bus", 2003),
            "Ivy Lane - Night Bus (2003 FLAC 24bit)" to Folder("Ivy Lane", "Night Bus", 2003),
            "Jay-Z Tribute - Live" to Folder("Jay-Z Tribute", "Live", null),
        )
        for ((raw, folder) in expected) assertEquals(raw, folder, MusicParser.folder(raw))
    }

    @Test fun readsSongNames() {
        assertEquals(Name(null, 1, "Harbour"), MusicParser.name("01 - Harbour", true))
        assertEquals(Name(null, 1, "Harbour"), MusicParser.name("01. Harbour", true))
        assertEquals(Name(null, 1, "Harbour"), MusicParser.name("01 Harbour", false))
        assertEquals(Name(2, 3, "Harbour"), MusicParser.name("2-03 Harbour", true))
        assertEquals(Name(2, 3, "Harbour"), MusicParser.name("203 - Harbour", true))
        assertEquals(Name(null, 1, "Slow Harbour"), MusicParser.name("01_Slow_Harbour", true))
        assertEquals(Name(null, 22, "Harbour"), MusicParser.name("B2 - Harbour", false))
        // Numbers that belong to the title.
        assertEquals(Name(null, null, "99 Lanterns"), MusicParser.name("99 Lanterns", false))
        assertEquals(Name(null, 7, "99 Lanterns"), MusicParser.name("07 - 99 Lanterns", true))
    }

    @Test fun oneAlbumWithDiscsAndACover() {
        val d = "Ivy Lane - Night Bus (2003) [FLAC]"
        val album = MusicParser.albums(listOf(download(d, "$d/CD2/01 - Depot.flac", "$d/CD1/02 - Rain.flac", "$d/CD1/01 - Harbour.flac", "$d/Scans/back.jpg", "$d/Scans/front.jpg", "$d/info.txt"))).single()
        assertEquals(listOf("Harbour", "Rain", "Depot"), album.songs.map { it.title })
        assertEquals(listOf(1, 1, 2), album.songs.map { it.disc })
        assertEquals("Ivy Lane", album.artist); assertEquals("Night Bus", album.title); assertEquals(2003, album.year)
        assertEquals("torrent:1:4", album.coverFile)
        assertEquals("torrent:1:2", album.songs.first().id)
        assertEquals("FLAC", album.songs.first().format)
    }

    @Test fun aDiscographyBecomesItsAlbums() {
        val d = "Ivy Lane - Discography (1999-2010) [MP3]"
        val albums = MusicParser.albums(listOf(download(d, "$d/1999 - First/01 Ivy Lane - One.mp3", "$d/1999 - First/02 Ivy Lane - Two.mp3", "$d/2003 - Night Bus/01 Harbour.mp3", "$d/2003 - Night Bus/cover.jpg")))
        assertEquals(setOf("First" to 1999, "Night Bus" to 2003), albums.map { it.title to it.year }.toSet())
        assertEquals(setOf("Ivy Lane"), albums.map { it.artist }.toSet())
        assertEquals(listOf("One", "Two"), albums.first { it.title == "First" }.songs.map { it.title })
        assertNull(albums.first { it.title == "First" }.coverFile)
    }

    @Test fun compilationsKeepEachArtist() {
        val d = "VA - Summer Mix (2020)"
        val album = MusicParser.albums(listOf(download(d, "$d/01 - Ivy Lane - Harbour.mp3", "$d/02 - The Meadowlarks - Boats.mp3"))).single()
        assertEquals("Various artists", album.artist)
        assertEquals(listOf("Ivy Lane" to "Harbour", "The Meadowlarks" to "Boats"), album.songs.map { it.artist to it.title })
    }

    @Test fun singleFilesGoTogetherAtTheEnd() {
        val albums = MusicParser.albums(listOf(
            download("Ivy Lane - Harbour.mp3", "Ivy Lane - Harbour.mp3", id = 1),
            download("Paper Boats", "Paper Boats/01 - a.flac", "Paper Boats/02 - b.flac", id = 2),
            download("Holiday video", "Holiday video/film.mkv", id = 3),
            download("Boats.flac", "Boats.flac", id = 4),
        ))
        assertEquals(listOf("Paper Boats", "Singles"), albums.map { it.title })
        assertEquals(listOf(null to "Boats", "Ivy Lane" to "Harbour"), albums.last().songs.map { it.artist to it.title })
    }

    @Test fun tagsWinOverFileNames() {
        val d = "ivy lane night bus"
        val downloads = listOf(download(d, "$d/track1.mp3", "$d/track2.mp3"))
        val album = MusicLibrary.build(downloads, mapOf("torrent:1:0" to Tags("Harbour", "Ivy Lane feat. Moss", "Night Bus", "Ivy Lane", 2003, 1, durationMs = 180_000))).single()
        assertEquals("Night Bus", album.title); assertEquals("Ivy Lane", album.artist); assertEquals(2003, album.year)
        assertEquals(listOf("Harbour" to "Ivy Lane feat. Moss", "track2" to "Ivy Lane"), album.songs.map { it.title to it.artist })
        assertEquals(180_000L, album.songs.first().durationMs)
        assertEquals(setOf("Night Bus"), album.songs.map { it.album }.toSet())
    }

    @Test fun oneCopyOfEachSong() {
        val files = listOf("01 - Rain.mp3" to 9L, "01 - Rain.flac" to 30L, "02 - Coat.ogg" to 4L, "02 - Coat.mp3" to 9L, "03 - Bus.mp3" to 9L)
        val album = MusicParser.albums(listOf(Download("torrent", 1, "A - B", "", files.mapIndexed { i, (n, size) -> RemoteFile(i.toLong(), "A - B/$n", size) }))).single()
        assertEquals(listOf("torrent:1:1", "torrent:1:3", "torrent:1:4"), album.songs.map { it.id })
    }

    @Test fun picturesOfSongsArentCovers() {
        fun cover(vararg paths: String) = MusicParser.albums(listOf(download("A - B", *paths))).single().coverFile
        assertNull(cover("A - B/01 - Rain.flac", "A - B/02 - Coat.flac", "A - B/01 - Rain.png", "A - B/02 - Coat_spectrogram.png"))
        assertEquals("torrent:1:2", cover("A - B/01 - Rain.flac", "A - B/01 - Rain.png", "A - B/Pictures/sleeve.jpg", "A - B/02 - Coat.flac"))
    }
}
