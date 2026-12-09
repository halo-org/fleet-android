package org.halo.fleet.ui.roles

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.provider.Settings
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.halo.fleet.ui.back.LIGHT_SCRIM
import org.halo.fleet.ui.back.WindowPages
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowWindowManagerImpl
import kotlin.math.abs

/**
 * Back from a page a role opens over the whole window, such as its system
 * prompt, which goes as back between screens does: the page is let go the
 * moment back commits and plays out on its own, while the role page under
 * it settles into place, its scrim fades and it takes taps at once.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RoleSubpageBackTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val open = mutableStateListOf<String>()

    private fun showPrompt(animated: Boolean = true) = show(listOf("prompt"), animated)

    private fun show(opened: List<String>, animated: Boolean = true) {
        val scale = if (animated) 1f else 0f
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
        open += opened
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                WindowPages {
                    RolePageScreen(
                        name = "reviewer",
                        state = PageLoad.Loaded(RolePage(SampleRole.reviewerWithNotes)),
                        open = open,
                        lookups = SampleRole.lookups,
                        onBack = {},
                        onEdit = {},
                        onNewAgent = {},
                        onOpen = { open += it },
                        onClose = { open.removeAt(open.lastIndex) },
                        onRetry = {},
                        onNewRole = {},
                        modifier = Modifier.testTag(ROLE),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private val dialog get() = ShadowDialog.getLatestDialog() as ComponentDialog

    private fun role(): Rect = compose.onNodeWithTag(ROLE, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    /** How opaque the page's window is at [x], as a part of its width, halfway down. */
    private fun opacity(x: Float): Float {
        val view = dialog.window!!.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return Color.alpha(bitmap.getPixel((x * (view.width - 1)).toInt(), view.height / 2)) / 255f
    }

    /** How dark the page's scrim is, at the window's left edge, which the page moves off. */
    private fun scrim(): Float = opacity(0f)

    /** Swipes back from the left edge to [progress] without letting go. */
    private fun swipeBack(progress: Float) {
        val back = dialog.onBackPressedDispatcher
        compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 800f, 0f, BackEventCompat.EDGE_LEFT)) }
        for (step in 1..4) {
            val p = progress * step / 4
            compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(p * 600f, 800f, p, BackEventCompat.EDGE_LEFT)) }
            compose.mainClock.advanceTimeByFrame()
        }
    }

    /** The role page, the scrim and how much the page covers the role page, each frame from now until back has played out. */
    private fun frames(): List<Frame> = buildList {
        repeat(MOTION_FRAMES) {
            add(Frame(role(), scrim(), cover = opacity(0.5f)))
            compose.mainClock.advanceTimeByFrame()
        }
    }

    /** Where the role page is, how dark the scrim is, and how much the page over the role page covers it. */
    private data class Frame(val role: Rect, val scrim: Float, val cover: Float)

    /**
     * The role page grows back to full size and into place, and the scrim
     * fades away, each frame on from the last. It moves without a jump, but
     * for setting back where the page over it still covers it.
     */
    private fun assertSettles(frames: List<Frame>, rest: Rect) {
        val growing = frames.dropWhile { it.role.width < frames.first().role.width - 1f }
        frames.zipWithNext().forEach { (a, b) ->
            assertTrue("scrim fades: ${frames.map { it.scrim }}", b.scrim <= a.scrim + 0.01f)
            val jump = abs(b.role.left - a.role.left) >= rest.width * 0.1f
            assertTrue("no jump in view: ${frames.map { it.role.left to it.cover }}", !jump || b.cover > 0.95f)
        }
        growing.zipWithNext().drop(growing.size / 3).forEach { (a, b) ->
            assertTrue("grows back: ${frames.map { it.role.width }}", b.role.width >= a.role.width - 0.5f)
        }
        assertEquals(rest, frames.last().role)
        assertEquals(0f, frames.last().scrim, 0.01f)
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        assertFalse("its window has gone", dialog.isShowing)
    }

    @Test
    fun `a released gesture lets the page go at once and the role page settles as it plays out`() {
        showPrompt()
        val rest = role()
        swipeBack(0.8f)
        assertEquals(0.9f, role().width / rest.width, 0.02f)
        assertEquals("the scrim is the page's own, at its darkest", LIGHT_SCRIM, scrim(), 0.02f)
        assertEquals(0, dialog.window!!.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND)

        compose.runOnIdle { dialog.onBackPressedDispatcher.onBackPressed() }
        assertEquals(emptyList<String>(), open.toList())
        assertSettles(frames(), rest)
    }

    @Test
    fun `back from the button plays out the same way`() {
        showPrompt()
        val rest = role()
        compose.onAllNodesWithContentDescription("Back").onLast().performClick()
        assertEquals(emptyList<String>(), open.toList())
        compose.mainClock.advanceTimeByFrame()
        val frames = frames()
        assertTrue("the role page moves into place: ${frames.map { it.role.left }}", frames.any { it.role.left < -1f })
        assertTrue("the scrim shows: ${frames.map { it.scrim }}", frames.any { it.scrim > LIGHT_SCRIM / 2 })
        assertSettles(frames, rest)
    }

    @Test
    fun `the role page takes taps the moment back commits`() {
        showPrompt()
        swipeBack(0.8f)
        compose.runOnIdle { dialog.onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.advanceTimeByFrame()
        val passing = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        assertEquals("touches and focus pass to the role page", passing, dialog.window!!.attributes.flags and passing)
        val prompt = compose.onNode(isDialog()).fetchSemanticsNode()
        assertTrue("hidden from accessibility", prompt.children.any { SemanticsProperties.HideFromAccessibility in it.config })

        compose.onNodeWithText("Tools").performClick()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(listOf("section:Tools"), open.toList())
        assertTrue(dialog.isShowing)
    }

    @Test
    fun `a sheet opened from a page shows over it when both open at once, as on recreation`() {
        show(listOf("section:Tools", "tool:read"))
        val views = Shadow.extract<ShadowWindowManagerImpl>(compose.activity.windowManager).views
        val windows = views.map { it.findViewById<ViewGroup>(android.R.id.content).getChildAt(0).javaClass.simpleName }
        assertEquals(listOf("ComposeView", "DialogLayout", "ModalBottomSheetDialogLayout"), windows)
        val dimming = views.filter { (it.layoutParams as WindowManager.LayoutParams).flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0 }
        assertEquals("the sheet draws its own scrim, as over the role page", emptyList<Any>(), dimming)
    }

    @Test
    fun `with animations removed back goes at once`() {
        showPrompt(animated = false)
        val rest = role()
        swipeBack(0.8f)
        assertEquals(rest, role())
        compose.runOnIdle { dialog.onBackPressedDispatcher.onBackPressed() }
        assertEquals(emptyList<String>(), open.toList())
        // One frame to let the page go, and one for its window to go.
        repeat(2) { compose.mainClock.advanceTimeByFrame() }
        assertFalse(dialog.isShowing)
        assertEquals(rest, role())
    }
}

private const val ROLE = "role"

/** Frames enough for back to play out, at 16 ms each. */
private const val MOTION_FRAMES = 32
