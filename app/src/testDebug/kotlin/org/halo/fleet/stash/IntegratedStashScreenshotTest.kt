package org.halo.fleet.stash

import androidx.compose.runtime.remember
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import org.halo.fleet.ui.ScreenshotTest.Appearance
import org.halo.fleet.ui.composer.ComposerScreens
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
internal class IntegratedStashScreenshotTest(private val layout: Layout, private val scene: Scene) : ComposerScreens(scene.theme) {
    @get:Rule override val compose = createEmptyComposeRule()

    enum class Scene(val theme: Appearance = Appearance.PhoneLight) {
        Queue, NoQueue, Typing, NoQueueTyping, Dark(Appearance.PhoneDark), Open,
    }

    @Test fun render() {
        val letter = layout.label.first().lowercaseChar()
        captureScreen("stash_${letter}_${scene.name.lowercase()}", beforeCapture = {
            val control = compose.onNodeWithContentDescription("2 stashed", substring = true)
            control.assertIsDisplayed().assertHasClickAction().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            if (scene == Scene.Open) {
                control.performClick()
                compose.mainClock.advanceTimeBy(1500L)
                ShadowLooper.idleMainLooper()
                compose.mainClock.advanceTimeBy(1500L)
                compose.onNodeWithText(FIRST_STASH).assertIsDisplayed()
            }
        }) {
            val samples = remember {
                examples(idle = false, typing = scene == Scene.Typing || scene == Scene.NoQueueTyping).also {
                    if (scene == Scene.NoQueue || scene == Scene.NoQueueTyping) it.getValue("1").queue = emptyList()
                }
            }
            StashDemo(layout, samples)
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}-{1}")
        fun examples() = listOf(Layout.Chip, Layout.Tray, Layout.Tail, Layout.Library, Layout.Shelf)
            .flatMap { layout -> Scene.entries.map { scene -> arrayOf(layout, scene) } }
    }
}
