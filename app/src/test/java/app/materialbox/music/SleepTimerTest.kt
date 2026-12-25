package app.materialbox.music

import app.materialbox.music.player.SleepTimer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerTest {
    private fun sleeping(block: suspend TestScope.(FakePlayer, SleepTimer) -> Unit) = runTest {
        val time = { testScheduler.currentTime }; val player = FakePlayer(time)
        player.play(listOf("a", "b", "c")); block(player, SleepTimer(player, backgroundScope) { 5_000 + time() })
    }
    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }

    @Test fun fadesOutAndPauses() = sleeping { player, timer ->
        timer.set(5_000 + 60_000); pass(39_000)
        assertTrue(player.loudness.isEmpty()); pass(11_000)
        assertTrue(player.now.value.playing); assertEquals(0.5f, player.loudness.last(), 0.02f)
        pass(10_100)
        assertFalse(player.now.value.playing); assertNull(timer.at.value)
        assertEquals("Loud again for next time", 1f, player.loudness.last()); assertTrue(player.loudness.dropLast(1).last() < 0.02f)
        assertEquals("Only ever quieter", player.loudness.dropLast(1).sortedDescending(), player.loudness.dropLast(1))
    }

    @Test fun canBeTurnedOffWhileItFades() = sleeping { player, timer ->
        timer.set(5_000 + 60_000); pass(50_000); timer.set(null); runCurrent()
        assertEquals(1f, player.loudness.last()); pass(60_000); assertTrue(player.now.value.playing)
        // A later time takes the place of the first one.
        timer.set(testScheduler.currentTime + 5_000 + 30_000); pass(15_000); timer.set(testScheduler.currentTime + 5_000 + 100_000); runCurrent(); assertEquals(1f, player.loudness.last())
        pass(60_000); assertTrue(player.now.value.playing); pass(41_000); assertFalse(player.now.value.playing)
    }

    @Test fun waitsForTheSongToEnd() = sleeping { player, timer ->
        pass(20_000); timer.set(SleepTimer.END_OF_SONG); pass(10_000)
        // Paused for a while, or moved somewhere else in the song: it's still the end that counts.
        player.toggle(); pass(500_000); player.toggle(); player.seekTo(100_000); pass(99_000); assertTrue(player.now.value.playing)
        pass(1_000); assertFalse(player.now.value.playing); assertNull(timer.at.value); assertEquals("The next song isn't heard", 0, player.now.value.index)
        assertTrue("Without fading", player.loudness.isEmpty())
    }

    @Test fun aSongYouChooseIsPlayedToItsEnd() = sleeping { player, timer ->
        timer.set(SleepTimer.END_OF_SONG); pass(50_000); player.next(); pass(190_000)
        assertTrue(player.now.value.playing); pass(11_000); assertFalse(player.now.value.playing); assertEquals(1, player.now.value.index)
    }
}
