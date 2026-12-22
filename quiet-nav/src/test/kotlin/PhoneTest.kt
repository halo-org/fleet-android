package org.halo.fleet.quietnav

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhoneTest {
    @get:Rule val compose = createComposeRule()

    @Before fun phone() { RuntimeEnvironment.setQualifiers(RobolectricDeviceQualifiers.Pixel7) }

    private fun capture(name: String) {
        compose.mainClock.advanceTimeBy(1200)
        compose.waitForIdle()
        captureScreenRoboImage("screenshots/$name.png")
    }

    @Test fun inline() {
        compose.setContent { Study(Layout.Inline) }
        capture("1-inline")
        compose.onNodeWithText("Working").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Check contrast").assertIsDisplayed()
        capture("1-inline-working")
    }

    @Test fun ambient() {
        compose.setContent { Study(Layout.Ambient) }
        capture("2-ambient")
        compose.onNodeWithText("2 working").performSemanticsAction(SemanticsActions.OnClick)
        capture("2-ambient-sections")
        compose.onNodeWithText("Snoozed").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Follow up on translations").assertIsDisplayed()
    }

    @Test fun peek() {
        compose.setContent { Study(Layout.Peek) }
        capture("3-peek")
        compose.onNodeWithText("2 working").performSemanticsAction(SemanticsActions.OnClick)
        capture("3-peek-open")
        compose.onNodeWithText("Settled").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Clean up old builds").performScrollTo().assertIsDisplayed()
    }

    @Test fun empty() {
        compose.setContent { Study(Layout.Ambient, Sample.Empty) }
        capture("2-empty")
        compose.onNodeWithText("Settled").performSemanticsAction(SemanticsActions.OnClick)
        capture("2-settled")
    }

    @Test fun long() {
        compose.setContent { Study(Layout.Peek, Sample.Long) }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(12)
        capture("3-long")
        compose.onNodeWithText("24 working").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Settled").assertIsDisplayed()
        capture("3-long-open")
        compose.onNodeWithText("1 stalled").performClick()
        compose.onNodeWithText("Stalled").assertIsDisplayed()
    }

    @Test fun jumpToDisclosures() {
        compose.setContent { Study(Layout.Inline, Sample.Long) }
        compose.onNodeWithContentDescription("Jump to queues").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Settled").assertIsDisplayed()
        capture("1-long")
        compose.onNodeWithContentDescription("Back to Ready").performClick()
        compose.onNodeWithText("Stalled").assertIsDisplayed()
    }

    @Test fun stickySentence() {
        compose.setContent { Study(Layout.Ambient, Sample.Long) }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(12)
        compose.onNodeWithText("24 working").assertIsDisplayed()
        capture("2-long")
    }

    @Test fun compareLayouts() {
        compose.setContent { Study() }
        compose.onNodeWithText("New agent").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("New local task")
        compose.onNodeWithText("Start").performClick()
        compose.onNodeWithContentDescription("Study settings").performClick()
        compose.onNodeWithText("Ambient").performClick()
        compose.onNodeWithText("3 working").performClick()
        compose.onNodeWithText("Working").performClick()
        compose.onNodeWithText("New local task").assertIsDisplayed()
    }
}
