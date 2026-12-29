package app.materialbox.music

import app.materialbox.music.data.AddonAlbum
import app.materialbox.music.data.Album
import app.materialbox.music.data.Film
import app.materialbox.music.data.Release
import app.materialbox.music.data.Soundtracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundtracksTest {
    private fun film(title: String) = Film(title, show = false)
    private fun show(title: String) = Film(title, show = true)

    @Test fun knowsASoundtrackByItsName() {
        for ((f, album) in listOf(
            film("Interstellar") to "Interstellar (Original Motion Picture Soundtrack) (Expanded Edition)",
            film("Dune: Part Two") to "Dune: Part Two (Original Motion Picture Soundtrack)",
            film("Up") to "Up (Original Motion Picture Soundtrack)",
            film("Her (2013)") to "Her (Original Score)",
            show("Stranger Things") to "Stranger Things: Soundtrack from the Netflix Original Series, Season 3",
            show("Stranger Things") to "Stranger Things, Vol. 1 (A Netflix Original Series Soundtrack)",
            show("Breaking Bad") to "Breaking Bad (Original Score from the Television Series), Vol. 2",
            show("Frieren: Beyond Journey’s End") to "Frieren: Beyond Journey's End: Season 2 (Original Soundtrack)",
            show("The Last of Us") to "The Last of Us: Season 2 (Soundtrack from the HBO Original Series)",
        )) assertTrue(album, Soundtracks.isOf(f, album))
    }

    @Test fun leavesOutEverythingElse() {
        for ((f, album) in listOf(
            film("Dune") to "Dune: Part Two (Original Motion Picture Soundtrack)",
            film("Kites") to "Kites 2 (Original Motion Picture Soundtrack)",
            film("Up") to "Us (Original Motion Picture Soundtrack)",
            film("Her") to "Here (Original Motion Picture Soundtrack)",
            film("Her") to "Her",
            film("Severance") to "Life On Earth: Severance (Original Motion Picture Soundtrack)",
            show("Stranger Things") to "Best of Stranger Things Soundtrack (Seasons 1-4) (Inspired)",
            show("The Last of Us") to "The Last Of Us (Original Motion Picture Soundtrack) (Cover)",
            show("The Last of Us") to "The Last of Us (Video Game Soundtrack)",
            film("Oppenheimer") to "Oppenheimer Nessun Dorma Trailer Soundtrack",
        )) assertFalse(album, Soundtracks.isOf(f, album))
    }

    @Test fun findsTheWayBack() {
        for ((album, title) in listOf(
            "Interstellar (Original Motion Picture Soundtrack) (Expanded Edition)" to "Interstellar",
            "Dune: Part Two (Original Motion Picture Soundtrack)" to "Dune: Part Two",
            "Stranger Things: Soundtrack from the Netflix Original Series, Season 3" to "Stranger Things",
            "Breaking Bad (Original Score from the Television Series), Vol. 2" to "Breaking Bad",
            "The Last of Us: Season 2 (Soundtrack from the HBO Original Series)" to "The Last of Us",
            "John Wick: Chapter 4 (Original Motion Picture Soundtrack)" to "John Wick: Chapter 4",
            "Scary Movie (Original Motion Picture Soundtrack)" to "Scary Movie",
            "Saltwind Original Motion Picture Soundtrack" to "Saltwind",
            "Frieren: Beyond Journey's End: Season 2 (Original Soundtrack)" to "Frieren: Beyond Journey's End",
        )) assertEquals(title, Soundtracks.filmOf(album))
        for (album in listOf("Glass Hours", "Glass Hours (Deluxe Edition)", "Music from Big Pink", "Night Bus, Vol. 2", "Kites (Original Video Game Soundtrack)", "Original Soundtrack", "")) assertNull(album, Soundtracks.filmOf(album))
    }

    @Test fun yourOwnCopyComesFirst() {
        val name = "Kites (Original Motion Picture Soundtrack)"
        val mine = Album("a", name, "Ivy Lane", 2020, emptyList())
        val all = Soundtracks.merged(
            film("Kites"), listOf(mine), listOf(AddonAlbum("x", "album", "1", name, "Ivy Lane", null, null), AddonAlbum("x", "album", "2", "Kites (Original Score)", "Wren Hollow", null, null), AddonAlbum("x", "playlist", "3", "Kites Soundtrack", null, null, null)),
            listOf(Release(name, "Ivy Lane", true, null, null), Release("Kites (Original Score)", "Wren Hollow", true, null, null), Release("Kites (Original Soundtrack)", "Moss", false, null, null)),
        )
        assertEquals(listOf("Ivy Lane", "Wren Hollow"), all.map { it.artist })
        assertEquals(mine, all[0].mine); assertEquals("2", all[1].addon?.id)
    }
}
