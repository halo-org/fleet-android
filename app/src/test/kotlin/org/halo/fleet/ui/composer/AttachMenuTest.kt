package org.halo.fleet.ui.composer

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.provider.MediaStore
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
import org.halo.fleet.ui.SampleConversation
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.theme.fleetColorScheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The attach button offers the camera beside the photo picker only when a camera app can take a photo. */
@RunWith(RobolectricTestRunner::class)
class AttachMenuTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val draft = Draft("7", TextFieldState(), mutableStateListOf())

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

    @Test
    fun withACameraAppTheButtonOffersPhotosAndCamera() {
        val camera = ComponentName("org.example.camera", "org.example.camera.Capture")
        shadowOf(RuntimeEnvironment.getApplication().packageManager).run {
            addActivityIfNotPresent(camera)
            addIntentFilterForActivity(camera, IntentFilter(MediaStore.ACTION_IMAGE_CAPTURE).apply { addCategory(Intent.CATEGORY_DEFAULT) })
        }
        showComposer()
        compose.onNodeWithContentDescription("Attach images").performClick()
        compose.onNodeWithText("Photos").assertExists()
        compose.onNodeWithText("Camera").assertExists()
    }

    @Test
    fun withoutACameraAppTheButtonOpensThePhotoPicker() {
        showComposer()
        compose.onNodeWithContentDescription("Attach images").performClick()
        compose.onNodeWithText("Camera").assertDoesNotExist()
        assertEquals(
            MediaStore.ACTION_PICK_IMAGES,
            shadowOf(compose.activity).nextStartedActivityForResult?.intent?.action,
        )
    }
}
