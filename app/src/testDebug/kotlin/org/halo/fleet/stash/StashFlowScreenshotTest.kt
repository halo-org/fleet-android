package org.halo.fleet.stash

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.halo.fleet.ui.ScreenshotTest.Appearance
import org.halo.fleet.ui.composer.ComposerScreens
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** Walk entire flows in one activity. Only the simulated network runs on the separate test clock. */
@OptIn(ExperimentalCoroutinesApi::class, com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
internal class StashFlowScreenshotTest(private val story: Story) : ComposerScreens(story.theme) {
    @get:Rule override val compose = createEmptyComposeRule()
    private val network = TestScope()
    private lateinit var flow: StashFlow

    enum class Story(val last: String, val scene: Scene = Scene.Mixed, val theme: Appearance = Appearance.PhoneLight) {
        First("a07_sent", Scene.First), Add("b05_added"), Edit("c09_queued"),
        Upload("d09_preview", Scene.First), Queue("e04_moved", theme = Appearance.PhoneDark),
        Hold("f02_stashed", theme = Appearance.PhoneWallpaper), Idle("g02_stashed"),
        Delete("h03_deleted"), Cancel("i03_restored"), Steer("j03_steered"), Tablet("tablet", theme = Appearance.TabletLight),
        Old("role_i", Scene.Original), New("role_new", Scene.Twelve), Narrow("role_narrow", Scene.Twelve),
        Large("role_large", Scene.Twelve, Appearance.PhoneLargeFont), LargeSheet("large_sheet", Scene.Twelve, Appearance.PhoneLargeFont),
    }

    @Test fun walkthrough() {
        if (story == Story.Narrow) RuntimeEnvironment.setQualifiers("+w320dp")
        if (story == Story.Large || story == Story.LargeSheet) RuntimeEnvironment.setQualifiers("+w360dp")
        val samples = examples(idle = story == Story.First || story == Story.Idle, typing = story.scene != Scene.First)
        flow = StashFlow(samples.getValue("1"), network, story.scene, failFirst = story == Story.Edit || story == Story.Add)
        val images = fixtureImages(RuntimeEnvironment.getApplication(), Dispatchers.Unconfined)
        captureScreen("flow_${story.last}", beforeCapture = {
            when (story) {
                Story.First -> first()
                Story.Add -> add()
                Story.Edit -> edit()
                Story.Upload -> upload()
                Story.Queue -> queue()
                Story.Hold, Story.Idle -> shortcut()
                Story.Delete -> {
                    browse(3)
                    tap("Surf.mp3")
                    frame("h01_audio")
                    click("Delete stashed message")
                    text("Delete stashed message?").assertIsDisplayed()
                    frame("h02_confirm")
                    tap("Delete")
                    advance(600)
                    assertEquals(2, flow.sample.stash.size)
                }
                Story.Cancel -> {
                    browse(3)
                    tap("Check the missing tiles", substring = true)
                    click("Edit stashed message")
                    click("Remove Image 1")
                    compose.onNode(hasSetTextAction()).performTextClearance()
                    settle()
                    text("Save").assertIsNotEnabled()
                    frame("i01_removed")
                    tap("Cancel")
                    text(TRAIL).assertIsDisplayed()
                    frame("i02_original")
                    compose.runOnIdle { flow.dismiss() }
                    settle()
                    text(DRAFT).assertIsDisplayed()
                }
                Story.Steer -> {
                    browse(3)
                    tap("Check the missing tiles", substring = true)
                    frame("j01_expand")
                    tap("Steer")
                    frame("j02_sending")
                    advance(600)
                    assertEquals(2, flow.sample.stash.size)
                    text(DRAFT).assertIsDisplayed()
                }
                Story.Tablet, Story.LargeSheet -> {
                    browse(flow.sample.stash.size)
                    tap("Check the missing tiles", substring = true)
                }
                else -> {
                    description("12 stashed").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                    description("Role: ${story.scene.role}").assertIsDisplayed()
                }
            }
        }) {
            StashDemo(Layout.Chip, samples, flows = mapOf("1" to flow), media = images)
        }
    }

    private fun first() {
        description("Stash current draft").assertDoesNotExist()
        frame("a01_empty")
        compose.onNode(hasSetTextAction()).performTextInput(DRAFT)
        settle()
        description("Stash current draft").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        frame("a02_draft")
        click("Stash current draft")
        assertEquals(DRAFT, flow.draft.text.text.toString())
        advance(600)
        text("Message stashed").assertIsDisplayed()
        frame("a03_feedback")
        compose.mainClock.advanceTimeBy(4000)
        frame("a04_count")
        browse(1)
        frame("a05_browse")
        tap(DRAFT)
        text("Steer").assertDoesNotExist()
        frame("a06_expand")
        tap("Send now")
        advance(600)
        assertTrue(flow.sample.stash.isEmpty())
        text(DRAFT).assertIsDisplayed()
    }

    private fun add() {
        frame("b01_draft")
        browse(3)
        frame("b02_browse")
        tap("Stash current draft")
        frame("b03_pending")
        advance(600)
        assertEquals(1, flow.draft.images.size)
        frame("b04_error")
        tap("Retry stash")
        advance(600)
        assertFalse(flow.hasDraft)
        browse(4)
        text(DRAFT).assertIsDisplayed()
    }

    private fun edit() {
        browse(3)
        tap("Check the missing tiles", substring = true)
        frame("c01_expand")
        click("Edit stashed message")
        description("Send now").assertDoesNotExist()
        frame("c02_edit")
        compose.onNode(hasSetTextAction()).performTextReplacement("Zoom at Coast Camp.")
        click("Attach media")
        tap("Walkthrough.mp4")
        advance(1800)
        text("Save").assertIsNotEnabled()
        frame("c03_upload")
        advance(2100)
        frame("c04_ready")
        tap("Save")
        advance(600)
        frame("c05_error")
        tap("Retry")
        advance(600)
        frame("c06_saved")
        tap("Queue")
        frame("c07_pending")
        advance(600)
        assertEquals(3, flow.sample.stash.size)
        frame("c08_error")
        tap("Retry")
        advance(600)
        assertEquals(2, flow.sample.stash.size)
        assertEquals(3, flow.sample.queue.last().content.size)
        assertEquals(Fixture.Sunset.id, flow.draft.images.single().blobId)
        text(DRAFT).assertIsDisplayed()
    }

    private fun upload() {
        click("Attach media")
        tap("Fail this upload once")
        frame("d01_choose")
        tap("Sky Trail.jpg")
        advance(1450)
        description("Stash current draft").assertIsNotEnabled()
        description("Send message").assertIsNotEnabled()
        frame("d02_progress")
        advance(900)
        frame("d03_failed")
        click("Retry")
        advance(740)
        frame("d04_retry")
        advance(1000)
        frame("d05_ready")
        click("Stash current draft")
        advance(600)
        frame("d06_stashed")
        browse(1)
        frame("d07_browse")
        tap("Sky Trail.jpg")
        frame("d08_expand")
        click("Preview Sky Trail.jpg")
    }

    private fun queue() {
        frame("e01_chat")
        click(FIRST_QUEUE)
        frame("e02_queue")
        tap("Stash")
        advance(600)
        frame("e03_feedback")
        browse(4)
        tap(FIRST_QUEUE)
        text("Steer").assertIsDisplayed()
        assertTrue(flow.sample.queue.isEmpty())
    }

    private fun shortcut() {
        description("Send now. Hold").performSemanticsAction(SemanticsActions.OnLongClick)
        settle()
        text("Stash").assertIsDisplayed()
        if (story == Story.Idle) {
            text("Queue").assertDoesNotExist()
            text("Send now").assertIsDisplayed()
        } else text("Queue").assertIsDisplayed()
        // The popup window attaches on the next Android traversal.
        settle()
        frame(if (story == Story.Hold) "f01_menu" else "g01_menu")
        tap("Stash")
        advance(600)
        assertEquals(4, flow.sample.stash.size)
        description("4 stashed").assertIsDisplayed()
    }

    private fun browse(n: Int) = click("Browse stash, $n stashed")
    private fun text(label: String) = compose.onNodeWithText(label)
    private fun description(label: String) = compose.onNodeWithContentDescription(label, substring = true)
    private fun tap(label: String, substring: Boolean = false) {
        compose.onNodeWithText(label, substring = substring).performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }
    private fun click(label: String) {
        description(label).performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }
    private fun frame(name: String) {
        captureScreenRoboImage("src/test/screenshots/flow_$name.png")
    }
    private fun advance(ms: Long) {
        network.advanceTimeBy(ms)
        network.runCurrent()
        settle()
    }
    private fun settle() {
        compose.mainClock.advanceTimeBy(500)
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeBy(500)
    }

    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun stories() = Story.entries.map { arrayOf(it) }
    }
}
