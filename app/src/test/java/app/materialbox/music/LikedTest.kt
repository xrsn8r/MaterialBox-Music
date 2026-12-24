package app.materialbox.music

import app.materialbox.music.data.Addon
import app.materialbox.music.data.Liked
import app.materialbox.music.data.Liked.Companion.now
import app.materialbox.music.data.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LikedTest {
    private val file = File(Files.createTempDirectory("liked").toFile(), "liked.json")
    private fun song(id: String, title: String) = Song(id, title, "Ivy Lane", "a", "Night Bus", null, 1, "FLAC", 1)
    private fun liked() = Liked(file, CoroutineScope(Dispatchers.Default))

    @Test fun staysAfterARestart() = runBlocking {
        val a = liked(); a.load()
        a.toggle(song("1", "Harbour")); a.toggle(song("2", "Rain"))
        val end = System.currentTimeMillis() + 5_000
        while (!file.exists() || "Rain" !in file.readText()) { assertTrue(System.currentTimeMillis() < end); Thread.sleep(10) }
        val b = liked(); b.toggle(song("3", "Early")); b.load()
        assertEquals("Starred before the list was read, too", listOf("Early", "Rain", "Harbour"), b.songs.value.map { it.title })
        b.toggle(song("2", "Rain")); assertEquals(listOf("Early", "Harbour"), b.songs.value.map { it.title })
    }

    @Test fun findsMusicThatWasAddedAgain() {
        val old = song("1", "Harbour"); val again = song("77", "Harbour")
        assertEquals(listOf(again to true), listOf(old).now(mapOf("77" to again), emptyList()))
        assertEquals(listOf(old to false), listOf(old).now(emptyMap(), emptyList()))
        val l = liked(); l.toggle(old); l.toggle(again)
        assertTrue("The same song has one star", l.songs.value.isEmpty())
    }

    @Test fun addonSongsNeedTheirAddon() {
        val s = song("addon:k:1", "Harbour"); val addon = Addon("k", "Shelf", "https://x.example/manifest.json", "", true)
        assertEquals(true, listOf(s).now(emptyMap(), listOf(addon)).single().second)
        assertEquals(false, listOf(s).now(emptyMap(), listOf(addon.copy(on = false))).single().second)
        assertEquals("Downloaded songs don't need it", true, listOf(s).now(emptyMap(), emptyList(), setOf(s.id)).single().second)
    }
}

class DownloadedAddonAlbumsTest {
    private fun song(id: String, title: String, albumId: String, album: String, track: Int?, artist: String = "Wren Hollow") = Song(id, title, artist, albumId, album, null, track, "", 0)

    @Test fun songsGoBackIntoTheirAlbums() {
        val albums = app.materialbox.music.data.Addons.albums(listOf(
            song("addon:k:2", "Second", "addon:k:album:x", "Lanterns", 2), song("addon:k:1", "First", "addon:k:album:x", "Lanterns", 1),
            song("addon:k:9", "Zebra", "addon:k", "Other", null), song("addon:k:8", "Apple", "addon:k", "", null, "Guest"),
        ))
        assertEquals(listOf("Lanterns", "Single songs"), albums.map { it.title })
        assertEquals(listOf("First", "Second"), albums[0].songs.map { it.title }); assertEquals("Wren Hollow", albums[0].artist)
        assertEquals(listOf("Apple", "Zebra"), albums[1].songs.map { it.title }); assertEquals(null, albums[1].artist)
    }

    @Test fun downloadedSongsAreNeverForgotten() {
        val dir = Files.createTempDirectory("addons").toFile()
        val addons = app.materialbox.music.data.Addons(okhttp3.OkHttpClient(), dir, CoroutineScope(Dispatchers.Default), keep = { setOf("addon:k:0") })
        addons.remember((0..500).map { song("addon:k:$it", "$it", "addon:k", "", null) })
        addons.remember((501..1_400).map { song("addon:k:$it", "$it", "addon:k", "", null) })
        val left = addons.songs.value
        assertEquals(1_000, left.size); assertTrue("addon:k:0" in left); assertTrue("addon:k:1" !in left); assertTrue("addon:k:1400" in left)
    }
}
