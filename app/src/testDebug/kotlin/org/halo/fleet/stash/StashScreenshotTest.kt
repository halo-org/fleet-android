package org.halo.fleet.stash

import androidx.compose.runtime.remember
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import org.halo.fleet.ui.ScreenshotTest.Appearance
import org.halo.fleet.ui.composer.ComposerScreens
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
internal class StashScreenshotTest(private val example: Example) : ComposerScreens(example.theme) {
    @get:Rule override val compose = createEmptyComposeRule()

    enum class Example(
        val layout: Layout,
        val theme: Appearance = Appearance.PhoneLight,
        val typing: Boolean = false,
        val idle: Boolean = false,
    ) {
        Row(Layout.Row), Badge(Layout.Badge), Peek(Layout.Peek),
        RowOpen(Layout.Row), BadgeOpen(Layout.Badge), PeekOpen(Layout.Peek),
        RowDraft(Layout.Row, typing = true), BadgeDraft(Layout.Badge, typing = true), PeekDraft(Layout.Peek, typing = true),
        BadgeSave(Layout.Badge, typing = true),
        Idle(Layout.Row, typing = true, idle = true), IdleSaved(Layout.Row, typing = true, idle = true),
        IdleOpen(Layout.Row, typing = true, idle = true),
        Queue(Layout.Row), Moved(Layout.Row), List(Layout.Row), Edit(Layout.Row), Delete(Layout.Row),
        Released(Layout.Row, typing = true), Steered(Layout.Row, typing = true),
        NarrowQueue(Layout.Row, Appearance.PhoneLargeFont),
        DarkRow(Layout.Row, Appearance.PhoneDark), DarkBadge(Layout.Badge, Appearance.PhoneDark),
        DarkPeek(Layout.Peek, Appearance.PhoneDark), Wide(Layout.Row, Appearance.TabletLight),
        Dynamic(Layout.Peek, Appearance.PhoneWallpaper), Large(Layout.Badge, Appearance.PhoneLargeFont, typing = true),
    }

    @Test fun render() {
        if (example == Example.NarrowQueue) RuntimeEnvironment.setQualifiers("+w360dp")
        captureScreen("stash_${example.name.lowercase()}", beforeCapture = {
            when (example) {
                Example.RowOpen, Example.PeekOpen, Example.Dynamic, Example.Wide -> open()
                Example.BadgeOpen, Example.BadgeSave -> tapDescription("2 stashed")
                Example.IdleSaved, Example.IdleOpen -> {
                    tap("Stash")
                    compose.onNodeWithText("3 stashed").assertIsDisplayed()
                    compose.onNodeWithText(DRAFT).assertDoesNotExist()
                    if (example == Example.IdleOpen) {
                        tap("3 stashed")
                        settle()
                        compose.onNodeWithText(DRAFT).assertIsDisplayed()
                        compose.onAllNodesWithText("Send now").onFirst().assertIsDisplayed()
                    }
                }
                Example.Queue, Example.NarrowQueue, Example.Moved -> {
                    tapDescription(FIRST_QUEUE)
                    compose.onNodeWithText("Stash").assertIsDisplayed()
                    if (example == Example.Moved) {
                        tap("Stash")
                        tap("3 stashed")
                        compose.onNodeWithText(FIRST_QUEUE).assertIsDisplayed()
                    }
                }
                Example.Edit, Example.Delete -> {
                    open()
                    val verb = if (example == Example.Edit) "Edit" else "Delete"
                    compose.onAllNodesWithContentDescription("$verb stashed message").onFirst().performClick()
                    settle()
                }
                Example.Steered -> {
                    open()
                    compose.onAllNodesWithText("Steer").onFirst().performClick()
                    settle()
                    compose.onNodeWithText(FIRST_STASH).assertIsDisplayed()
                    compose.onNodeWithText(DRAFT).assertIsDisplayed()
                }
                Example.Released -> {
                    open()
                    compose.onAllNodesWithText("Queue").onFirst().performClick()
                    settle()
                    compose.onNodeWithText("1 stashed").assertIsDisplayed()
                    compose.onNodeWithContentDescription(FIRST_STASH, substring = true).assertIsDisplayed()
                    compose.onNodeWithText(DRAFT).assertIsDisplayed()
                }
                else -> Unit
            }
        }) {
            val samples = remember {
                val chats = examples(example.idle, example.typing)
                if (example == Example.Large) {
                    val chat = chats.getValue("1")
                    repeat(8) {
                        chat.draft.text.edit { replace(0, length, "Test region ${it + 1}") }
                        chat.stashDraft()
                    }
                    chat.draft.text.edit { append(DRAFT) }
                }
                chats
            }
            StashDemo(example.layout, samples, startOnList = example == Example.List)
        }
    }

    private fun open() = tap("2 stashed")

    private fun tap(text: String) {
        compose.onNodeWithText(text).performClick()
        settle()
    }

    private fun tapDescription(text: String) {
        compose.onNodeWithContentDescription(text, substring = true).performClick()
        settle()
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(1500L)
        ShadowLooper.idleMainLooper()
        compose.mainClock.advanceTimeBy(1500L)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun examples() = Example.entries.map { arrayOf(it) }
    }
}
