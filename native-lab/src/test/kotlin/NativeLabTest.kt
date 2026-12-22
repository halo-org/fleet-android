package org.halo.fleet.nativelab

import android.content.ComponentName
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.theme.fleetColorScheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NativeLabTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun study(
        colors: ColorScheme = fleetColorScheme(false),
        fontScale: Float = 1f,
        device: String = RobolectricDeviceQualifiers.Pixel7,
        actions: () -> Unit,
    ) {
        RuntimeEnvironment.setQualifiers(device)
        RuntimeEnvironment.setFontScale(fontScale)
        val app = RuntimeEnvironment.getApplication()
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { FleetTheme(colors) { NativeLab() } } }
            idle()
            actions()
        }
    }

    private fun idle() {
        repeat(2) {
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(1000)
        }
        compose.waitForIdle()
    }

    private fun shot(name: String) = captureScreenRoboImage("screenshots/$name.png")

    private fun click(text: String) {
        compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick)
        idle()
    }

    private fun settings() {
        compose.onNodeWithContentDescription("Study settings").performClick()
        idle()
    }

    private fun queues() {
        compose.onNodeWithText("working", substring = true, ignoreCase = false).performSemanticsAction(SemanticsActions.OnClick)
        idle()
    }

    @Test fun grouped() = study {
        shot("inbox")
        queues()
        compose.onNodeWithText("Working · 3").assertIsDisplayed()
        compose.onAllNodesWithText("Offline drafts").assertCountEquals(2)
        compose.onNodeWithText("Snoozed · 1").assertIsDisplayed()
        shot("queues")
        click("Settled")
        compose.onNodeWithText("Clean up old builds").assertIsDisplayed()
        shot("settled")
        compose.onNodeWithContentDescription("Back to inbox").performClick()
        idle()
        compose.onNodeWithText("Push delivery").assertIsDisplayed()
    }

    @Test fun layouts() = study {
        settings()
        shot("settings")
        click("Compact pins")
        click("Done")
        shot("compact")
        settings()
        click("Separate status line")
        click("Done")
        shot("status-line")
        settings()
        click("Compact pins")
        click("Done")
        shot("grouped-status-line")
    }

    @Test fun clear() = study {
        settings()
        click("Clear Ready")
        compose.onNodeWithText("Push delivery").assertDoesNotExist()
        compose.onNodeWithText("Nothing waiting").assertIsDisplayed()
        shot("cleared")
        settings()
        click("Only a working pin")
        compose.onNodeWithText("1\u00a0working").assertIsDisplayed()
        shot("one-pin")
        settings()
        click("Empty both queues")
        shot("no-queues")
        click("Settled")
        compose.onNodeWithText("Offline drafts").assertIsDisplayed()
    }

    @Test fun longList() = study {
        settings()
        click("Long list")
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(18)
        idle()
        shot("long")
        queues()
        compose.onNodeWithText("Settled").assertIsDisplayed()
        shot("long-queues")
        compose.onAllNodes(hasScrollToIndexAction()).onLast().performScrollToIndex(21)
        idle()
        compose.onNodeWithText("Follow up on roles").assertIsDisplayed()
        click("Settled")
        compose.onNodeWithContentDescription("Back to inbox").performClick()
        idle()
        compose.onNodeWithText("Pinned").assertDoesNotExist()
    }

    @Test fun createAndFinish() = study {
        compose.onNodeWithContentDescription("New agent").performClick()
        idle()
        compose.onNode(hasSetTextAction()).performTextInput("Local example")
        idle()
        click("Start")
        compose.onNodeWithText("Working · 4").assertIsDisplayed()
        click("Local example")
        click("Finish")
        compose.onNodeWithText("Local example").assertIsDisplayed()
        click("Local example")
        click("Settle")
        queues()
        click("Settled")
        compose.onNodeWithText("Local example").assertIsDisplayed()
    }

    @Test fun dark() = study(fleetColorScheme(true)) {
        shot("inbox-dark")
        queues()
        shot("queues-dark")
    }

    @Test fun wallpaper() = study(greenScheme) { shot("inbox-wallpaper") }
    @Test fun large() = study(fontScale = 2f) { shot("inbox-large") }
    @Test fun tablet() = study(device = RobolectricDeviceQualifiers.MediumTablet) { shot("inbox-tablet") }
}

// The same wallpaper substitute as Fleet's screenshot suite.
private val greenScheme = lightColorScheme(
    primary = Color(0xFF4C662B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCDEDA3),
    onPrimaryContainer = Color(0xFF354E16),
    secondary = Color(0xFF586249),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE7C8),
    onSecondaryContainer = Color(0xFF404A33),
    tertiary = Color(0xFF386663),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFBCECE7),
    onTertiaryContainer = Color(0xFF1F4E4B),
    background = Color(0xFFF9FAEF),
    onBackground = Color(0xFF1A1C16),
    surface = Color(0xFFF9FAEF),
    onSurface = Color(0xFF1A1C16),
    surfaceVariant = Color(0xFFE1E4D5),
    onSurfaceVariant = Color(0xFF44483D),
    outline = Color(0xFF75796C),
    outlineVariant = Color(0xFFC5C8BA),
    inverseSurface = Color(0xFF2F312A),
    inverseOnSurface = Color(0xFFF1F2E6),
    inversePrimary = Color(0xFFB1D18A),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F4E9),
    surfaceContainer = Color(0xFFEEEFE3),
    surfaceContainerHigh = Color(0xFFE8E9DE),
    surfaceContainerHighest = Color(0xFFE2E3D8),
    surfaceDim = Color(0xFFDADBD0),
    surfaceBright = Color(0xFFF9FAEF),
)
