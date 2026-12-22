package org.halo.fleet.homelab

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class GalleryTest {
    @get:Rule val ui = createComposeRule()

    @Test fun moveTasksAcrossDesigns() {
        ui.setContent { Gallery() }
        ui.onNodeWithText("Review offline sync").performClick()
        ui.onNodeWithText("Settle").performClick()
        ui.onNodeWithText("B").performClick()
        ui.onNodeWithText("Review offline sync").assertDoesNotExist()
        ui.onNodeWithText("D").performClick()
        ui.onNodeWithText("Snooze 1h").performScrollTo().performClick()
        ui.onNodeWithText("Clear queue").performClick()
        ui.onNodeWithText("Snoozed").performClick()
        ui.onNodeWithText("Polish the app icon").assertIsDisplayed()
        ui.onNodeWithText("Settled").performClick()
        ui.onNodeWithText("Review offline sync").assertIsDisplayed()
        ui.onNodeWithText("Draft release notes").assertIsDisplayed()
        ui.onNodeWithText("Inky").assertDoesNotExist()
        ui.onNodeWithText("C").performClick()
        ui.onNodeWithText("Inky is still ready").assertIsDisplayed()
        ui.onNodeWithText("Open chat").performClick()
        ui.onNodeWithText("I’ll start with the milestone dates.").assertIsDisplayed()
        ui.onNodeWithContentDescription("Close").performClick()
        ui.onNodeWithText("Refill").performClick()
        ui.onNodeWithText("Review offline sync").assertIsDisplayed()
    }
}
