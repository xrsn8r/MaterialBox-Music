package app.materialbox.music

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import app.materialbox.music.ui.SideRow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp", application = android.app.Application::class)
class SideRowTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** Playlists arrive after the albums and push some of them down into the row. */
    @Test fun startsAtItsStartWhenMoreComesBeforeIt() {
        var names by mutableStateOf(listOf("Fifth", "Sixth", "Seventh", "Eighth", "Ninth"))
        rule.setContent { val now = names; SideRow { items(now, key = { it }) { Text(it, Modifier.width(152.dp)) } } }
        rule.onNodeWithText("Fifth").assertIsDisplayed()
        names = listOf("First", "Second", "Third", "Fourth") + names; rule.waitForIdle()
        rule.onNodeWithText("First").assertIsDisplayed()
        // Someone who moved it stays where they are.
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(4); names = listOf("Zero") + names; rule.waitForIdle()
        rule.onNodeWithText("Fifth").assertIsDisplayed(); rule.onNodeWithText("Zero").assertDoesNotExist()
    }
}
