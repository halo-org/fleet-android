package org.halo.fleet.stash

import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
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
internal class QuietStashScreenshotTest(
    private val layout: Layout,
    private val scene: Scene,
) : ComposerScreens(scene.theme) {
    @get:Rule override val compose = createEmptyComposeRule()

    enum class Scene(
        val file: String,
        val queued: Boolean = true,
        val typing: Boolean = false,
        val theme: Appearance = Appearance.PhoneLight,
    ) {
        Queue("queue"), NoQueue("noqueue", queued = false),
        Typing("typing", typing = true), TypingNoQueue("typing_noqueue", queued = false, typing = true),
        Dark("queue", theme = Appearance.PhoneDark), DarkNoQueue("noqueue", queued = false, theme = Appearance.PhoneDark),
        Open("open"),
        Large("typing", typing = true, theme = Appearance.PhoneLargeFont),
        Tablet("queue", theme = Appearance.TabletLight),
        Wallpaper("noqueue", queued = false, theme = Appearance.PhoneWallpaper),
    }

    @Test fun render() {
        if (scene == Scene.Large) RuntimeEnvironment.setQualifiers("+w360dp")
        val letter = layout.label.first().lowercaseChar()
        captureScreen("stash_${letter}_${scene.file}", beforeCapture = {
            val entry = compose.onNode(SemanticsMatcher("opens stash") {
                it.config.getOrNull(SemanticsActions.OnClick)?.label == "Open stashed messages"
            })
            entry.assertIsDisplayed().assert(hasText("2 stashed") or hasContentDescription("2 stashed"))
                .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            val queue = compose.onNodeWithContentDescription(FIRST_QUEUE, substring = true)
            if (scene.queued) queue.assertIsDisplayed() else queue.assertDoesNotExist()
            if (scene.typing) compose.onNodeWithText(DRAFT).assertIsDisplayed()
            if (scene == Scene.Open) {
                entry.performTouchInput { click() }
                compose.mainClock.advanceTimeBy(1500L)
                ShadowLooper.idleMainLooper()
                compose.mainClock.advanceTimeBy(1500L)
                compose.onNodeWithText(FIRST_STASH).assertIsDisplayed()
            }
        }) {
            val samples = remember { examples(idle = false, typing = scene.typing, queued = scene.queued) }
            StashDemo(layout, samples)
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}-{1}")
        fun examples() = listOf(Layout.Rule, Layout.Pill, Layout.Header, Layout.Tab, Layout.Divider).flatMap { layout ->
            Scene.entries.map { scene -> arrayOf(layout, scene) }
        }
    }
}
