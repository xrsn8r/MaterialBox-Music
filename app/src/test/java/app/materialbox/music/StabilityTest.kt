package app.materialbox.music

import android.app.Application
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import app.materialbox.music.data.Download
import app.materialbox.music.data.MusicLibrary
import app.materialbox.music.data.RemoteFile
import app.materialbox.music.data.TorBox
import app.materialbox.music.data.TorBoxException
import app.materialbox.music.ui.apart
import app.materialbox.music.ui.each
import app.materialbox.music.ui.eachIndexed
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch

/** Things that aren't as they should be: they may look odd, but never end the app or stop it from working. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class StabilityTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    @Test fun twoThingsWithTheSameNameAreBothShown() {
        val names = listOf("Night Ferry", "Saltwind", "Night Ferry", "Night Ferry")
        assertEquals(4, apart(names) { it }.distinct().size)
        compose.setContent {
            Column {
                LazyColumn(Modifier.height(300.dp)) { each(names, { it }) { Text("row $it") }; eachIndexed(names, { "second $it" }) { i, n -> Text("$i $n") } }
                LazyVerticalGrid(GridCells.Fixed(2), Modifier.height(300.dp)) { each(names, { it }) { Text("cell $it") } }
            }
        }
        compose.onAllNodesWithText("row Night Ferry").assertCountEquals(3)
        compose.onAllNodesWithText("cell Night Ferry").assertCountEquals(3)
        compose.onAllNodesWithText("3 Night Ferry").assertCountEquals(1)
    }

    /** A list that's read in pages can have the same download twice when one is added in between. */
    @Test fun aDownloadThatIsListedTwiceIsOneAlbum() {
        val d = Download("torrent", 1, "Ivy Lane - Night Bus", files = listOf(RemoteFile(0, "Ivy Lane - Night Bus/01 - Harbour.flac", 9), RemoteFile(0, "Ivy Lane - Night Bus/01 - Harbour.flac", 9)))
        val album = MusicLibrary.build(listOf(d, d), emptyMap()).single()
        assertEquals(1, album.songs.size)
    }

    @Test fun whatWasStillComingAfterSigningOutStaysOut() = runBlocking {
        val asked = CountDownLatch(1); val go = CountDownLatch(1)
        FakeTorBox { path, _, _ ->
            if (path.endsWith("/mylist")) { asked.countDown(); go.await(); ok("""[{"id":1,"name":"Ivy Lane - Night Bus","download_type":"torrent","created_at":"2026","cached":true,"files":[{"id":0,"name":"Ivy Lane - Night Bus/01 - a.flac","size":9}]}]""") }
            else no(404, "NOT_FOUND")
        }.use { box ->
            val library = MusicLibrary(folder.root, TorBox(OkHttpClient(), box.url) { "tok" }, this, { null }, { ByteArray(0) }, { null })
            library.load()
            val reading = launch(kotlinx.coroutines.Dispatchers.IO) { library.refresh() }
            asked.await(); library.clear(); go.countDown(); reading.join()
            assertTrue(library.state.value.albums.isEmpty())
            assertTrue("Not on the phone either", !folder.root.resolve("library.json").exists())
        }
    }

    @Test fun anOddAnswerWhenSigningInIsSaidInWords() = runBlocking {
        FakeTorBox { _, _, _ -> ok("""{"code":"ABC"}""") }.use { box ->
            try { TorBox(OkHttpClient(), box.url) { null }.startSignIn(); fail("It has no code to wait for") } catch (e: TorBoxException) { assertTrue(e.message!!, "TorBox" in e.message!!) }
        }
    }
}
