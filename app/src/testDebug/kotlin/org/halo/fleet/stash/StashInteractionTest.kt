package org.halo.fleet.stash

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import kotlinx.coroutines.Dispatchers
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class StashInteractionTest {
    @get:Rule val compose = createComposeRule()

    private fun show() {
        val samples = examples(idle = false, typing = true)
        val media = fixtureImages(RuntimeEnvironment.getApplication(), Dispatchers.Unconfined)
        compose.setContent {
            val scope = rememberCoroutineScope()
            val flow = remember { StashFlow(samples.getValue("1"), scope, Scene.Mixed) }
            FleetTheme { StashDemo(Layout.Chip, samples, flows = mapOf("1" to flow), media = media) }
        }
    }

    @Test fun `saving released audio stays inside the demo`() {
        show()
        compose.onNodeWithContentDescription("Browse stash", substring = true).performClick()
        compose.onNodeWithText("Surf.mp3").performClick()
        compose.onNodeWithText("Steer").performClick()
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithContentDescription("Save file").performClick()
        compose.onNodeWithText("Saving files isn’t available in this demo.").assertIsDisplayed()
    }

    @Test fun `Escape from the draft closes the held delivery menu without sending`() {
        show()
        val draft = compose.onNode(hasSetTextAction())
        draft.performClick()
        compose.onNodeWithContentDescription("Send now.", substring = true).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithText("Stash").assertIsDisplayed()
        draft.performKeyInput { pressKey(Key.Escape) }
        compose.onNodeWithText("Stash").assertDoesNotExist()
        compose.onNodeWithText(DRAFT).assertIsDisplayed()
    }
}
