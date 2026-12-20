package org.halo.fleet.ui

import android.content.ComponentName
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.halo.fleet.ui.ScreenshotTest.Appearance
import org.halo.fleet.ui.conversation.GalleryItem
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.ConversationBody
import org.halo.fleet.ui.conversation.GalleryViewer
import org.halo.fleet.ui.conversation.OpenedGallery
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * Images in chat, alone and in collages, and the viewer they open in. Each
 * capture waits for the images to load, so it shows them rather than their
 * placeholders.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImagesScreenshotTest(private val appearance: Appearance) {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun configure() {
        RuntimeEnvironment.setQualifiers(appearance.qualifiers)
        if (appearance.night) RuntimeEnvironment.setQualifiers("+night")
        RuntimeEnvironment.setFontScale(appearance.fontScale)
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    /** Messages with one, two and three images. */
    @Test
    fun images() = capture("chat_images", Appearance.entries) { Chat(SampleConversation.pictures()) }

    /** A message with more images than its collage shows, and images from a tool. */
    @Test
    fun collage() = capture("chat_collage", Appearance.entries) { Chat(SampleConversation.collage()) }

    @Test
    fun videos() = capture("chat_videos", Appearance.entries) { Chat(SampleConversation.videos()) }

    /** The second of a message's three images, a tall one, fitted below the bar. The viewer is black in either theme. */
    @Test
    fun viewer() = capture("image_viewer", listOf(Appearance.PhoneLight, Appearance.PhoneLargeFont, Appearance.TabletLight)) {
        GalleryViewer(OpenedGallery(listOf("1", "5", "3").map(::GalleryItem), start = 1), SampleConversation.images, onClose = {})
    }

    @Composable
    private fun Chat(chat: ChatState) {
        ConversationBody(chat, SampleConversation.images, connectionDown = false, onRetry = {}, onLoadOlder = {}, onLeave = {})
    }

    private fun capture(screen: String, only: List<Appearance>, content: @Composable () -> Unit) {
        assumeTrue(appearance in only)
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent { FleetTheme(appearance.colorScheme) { Surface(content = content) } }
            }
            compose.waitForIdle()
            ShadowLooper.idleMainLooper()
            val suffix = appearance.name.replace(Regex("(?<=.)([A-Z])"), "_$1").lowercase()
            captureScreenRoboImage("src/test/screenshots/${screen}_$suffix.png")
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun appearances() = Appearance.entries.map { arrayOf(it) }
    }
}
