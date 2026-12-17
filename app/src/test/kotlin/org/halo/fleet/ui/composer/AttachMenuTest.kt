package org.halo.fleet.ui.composer

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.halo.fleet.ui.SampleConversation
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.theme.fleetColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The attach button offers the camera beside the photo picker only when a camera app can take a photo. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class AttachMenuTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val draft = Draft("7", TextFieldState(), mutableStateListOf())

    private fun addCamera() {
        val camera = ComponentName("org.example.camera", "org.example.camera.Capture")
        shadowOf(RuntimeEnvironment.getApplication().packageManager).run {
            addActivityIfNotPresent(camera)
            addIntentFilterForActivity(camera, IntentFilter(MediaStore.ACTION_VIDEO_CAPTURE).apply { addCategory(Intent.CATEGORY_DEFAULT) })
            addIntentFilterForActivity(camera, IntentFilter(MediaStore.ACTION_IMAGE_CAPTURE).apply { addCategory(Intent.CATEGORY_DEFAULT) })
        }
    }

    private fun showComposer() {
        compose.setContent {
            FleetTheme(fleetColorScheme(dark = false)) {
                Surface {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                        ComposerBar(
                            draft = draft,
                            placeholder = "Send a message…",
                            action = ComposerAction.Send(enabled = false, chooseDelivery = false),
                            enabled = true,
                            sending = false,
                            role = "Assistant",
                            queued = emptyList(),
                            messages = ShortMessages(),
                            images = SampleConversation.images,
                            onSend = { _, _ -> },
                            onInterrupt = {},
                            onAttach = {},
                            onRetry = {},
                            onRemove = {},
                        )
                    }
                }
            }
        }
    }

    /** Still frames: the system's remove-animations setting stops the menu's opening motion. */
    @Before
    fun stillFrames() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    @Test
    fun withACameraAppTheButtonOffersPhotosAndCamera() {
        addCamera()
        showComposer()
        compose.onNodeWithContentDescription("Attach media").performClick()
        compose.onNodeWithText("Photos and videos").assertExists()
        compose.onNodeWithText("Browse files").assertExists()
        compose.onNodeWithText("Record video").assertExists()
        compose.onNodeWithText("Take photo").assertExists()
        compose.waitForIdle()
        captureScreenRoboImage("src/test/screenshots/composer_attach_menu.png")
    }

    @Test
    fun backClosesTheMenuAndLeavesTheComposer() {
        addCamera()
        showComposer()
        compose.onNodeWithContentDescription("Attach media").performClick()
        compose.onNodeWithText("Take photo").assertExists()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Take photo").assertDoesNotExist()
        compose.onNodeWithContentDescription("Attach media").assertExists()
        assertFalse(compose.activity.isFinishing)
    }

    @Test
    fun withoutACameraAppTheMenuStillOffersPickingFiles() {
        showComposer()
        compose.onNodeWithContentDescription("Attach media").performClick()
        compose.onNodeWithText("Take photo").assertDoesNotExist()
        compose.onNodeWithText("Record video").assertDoesNotExist()
        compose.onNodeWithText("Browse files").assertExists()
        compose.onNodeWithText("Photos and videos").performClick()
        assertEquals(
            MediaStore.ACTION_PICK_IMAGES,
            shadowOf(compose.activity).nextStartedActivityForResult?.intent?.action,
        )
    }
}
