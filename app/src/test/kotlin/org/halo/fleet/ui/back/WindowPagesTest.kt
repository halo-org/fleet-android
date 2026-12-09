package org.halo.fleet.ui.back

import android.provider.Settings
import android.view.WindowManager
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowDialog

/** Pages over the whole window, which a host keeps while back takes them away. */
@RunWith(RobolectricTestRunner::class)
class WindowPagesTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var open by mutableStateOf(true)
    private var backs = 0
    private var made = 0

    @Before
    fun animate() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    private fun show() {
        compose.setContent {
            WindowPages {
                Box(Modifier.fillMaxSize())
                if (open) {
                    WindowPage(key = "page", onBack = { backs++; open = false }) {
                        remember { made++ }
                        var taps by rememberSaveable { mutableIntStateOf(0) }
                        Text("Tapped $taps", Modifier.clickable { taps++ })
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private val dialog get() = ShadowDialog.getLatestDialog() as ComponentDialog

    @Test
    fun `back again before the page has heard the first goes back once and the page still plays out`() {
        show()
        compose.mainClock.autoAdvance = false
        val back = dialog.onBackPressedDispatcher
        compose.runOnIdle {
            back.dispatchOnBackStarted(BackEventCompat(0f, 800f, 0f, BackEventCompat.EDGE_LEFT))
            back.dispatchOnBackProgressed(BackEventCompat(300f, 800f, 0.5f, BackEventCompat.EDGE_LEFT))
        }
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle {
            back.onBackPressed()
            back.onBackPressed()
        }
        assertEquals(1, backs)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertFalse(dialog.isShowing)
    }

    @Test
    fun `a page opened again as it leaves comes back as it was`() {
        show()
        compose.onNodeWithText("Tapped 0").performClick()
        compose.mainClock.autoAdvance = false
        open = false
        repeat(4) { compose.mainClock.advanceTimeByFrame() }
        assertTrue("it plays out", dialog.isShowing)
        open = true
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertTrue(dialog.isShowing)
        assertEquals(1, made)
        compose.onNodeWithText("Tapped 1").assertExists()
        val passing = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        assertEquals("it takes touches again", 0, dialog.window!!.attributes.flags and passing)
    }

    @Test
    fun `a page keeps what it saves when the activity is recreated`() {
        show()
        compose.onNodeWithText("Tapped 0").performClick()
        compose.activityRule.scenario.recreate()
        show()
        compose.onNodeWithText("Tapped 1").assertExists()
    }
}
