package org.halo.fleet.ui

import android.provider.Settings
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.navigation3.runtime.NavBackStack
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.sync.Inbox
import org.halo.fleet.ui.agents.AgentListContent
import org.halo.fleet.ui.agents.AgentListPane
import org.halo.fleet.ui.agents.AgentRowModel
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.back.ViewBackHandler
import org.halo.fleet.ui.back.rememberViewBackState
import org.halo.fleet.ui.conversation.ConversationBody
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * How screens and views replace one another: along the shared axis through
 * the hierarchy, fading through between peer screens, crossfading in place
 * between views of one screen, and at once with animations removed or after
 * a back gesture already showed the change.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class TransitionsTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val list = AgentListState(AgentList().apply { page(SampleAgents.all) }.snapshot, complete = true, status = SubscriptionStatus.Live)
    private val agent = Destination.Agent(SampleAgents.READY)
    private val other = Destination.Agent(SampleAgents.STALLED)
    private lateinit var back: OnBackPressedDispatcher
    private val density get() = compose.density.density
    private val clock get() = compose.mainClock

    @Before
    fun animate() = animations(1f)

    private fun animations(scale: Float) {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
    }

    private fun show(backStack: NavBackStack<Destination>, direction: LayoutDirection = LayoutDirection.Ltr) {
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            CompositionLocalProvider(LocalClock provides SampleAgents.clock, LocalLayoutDirection provides direction) {
                FleetTheme(lightColorScheme()) { Navigation(backStack) }
            }
        }
        compose.waitForIdle()
    }

    /** The list, with each agent a solid red screen tagged with its id, and the other screens tagged by what they are. */
    @Composable
    private fun Navigation(backStack: NavBackStack<Destination>) {
        AgentNavigation(
            backStack = backStack,
            list = list,
            roleTitles = SampleAgents.roleTitles,
            connection = ConnectionState(Connectivity.Stage.Live, null),
            section = Section.Ready,
            onChooseSection = {},
            onLoadSettled = {},
            onRetryConnection = {},
            newAgent = { Box(Modifier.fillMaxSize().testTag(NEW_AGENT)) },
            roleScreen = { Box(Modifier.fillMaxSize().testTag(ROLE)) },
            agentScreen = { agent, _ -> Box(Modifier.fillMaxSize().background(Color.Red).testTag(agent.id)) },
        )
    }

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    /** Where the screen tagged [tag] starts, past any clipping. */
    private fun left(tag: String): Float = compose.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.x

    private fun row(): Rect = compose.onNode(hasText(ROW)).fetchSemanticsNode().boundsInRoot

    /** How much of the window shows the red agent screen, from 0 to 1. */
    private fun red(): Float {
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        var sum = 0f
        for (x in 0 until pixels.width step 8) for (y in 0 until pixels.height step 8) {
            val color = pixels[x, y]
            sum += (color.red - color.green).coerceAtLeast(0f)
        }
        return sum / ((pixels.width + 7) / 8 * ((pixels.height + 7) / 8))
    }

    /** Makes [change] and lets [millis] pass after the frame that starts its transition. */
    private fun during(millis: Long = 0, change: () -> Unit) {
        clock.autoAdvance = false
        compose.runOnIdle(change)
        // A frame to compose the change, and one for the navigation to start its transition.
        advance(2 * FRAME + millis)
    }

    /** Lets [millis] pass a frame at a time, running what each frame starts. */
    private fun advance(millis: Long) {
        repeat((millis / FRAME).toInt()) {
            clock.advanceTimeByFrame()
            compose.waitForIdle()
        }
    }

    /** Lets frames pass until [condition] holds, for at most half a second. */
    private fun advanceUntil(condition: () -> Boolean) {
        repeat(30) {
            if (condition()) return
            advance(FRAME)
        }
        throw AssertionError("still waiting after 30 frames")
    }

    private fun settle() {
        clock.autoAdvance = true
        compose.waitForIdle()
    }

    @Test
    fun `an agent opened from the list comes in from the end and fades in after the list fades out`() {
        val backStack = NavBackStack<Destination>(Destination.AgentList)
        show(backStack)
        val listRest = row()

        during(48) { backStack.add(agent) }
        val early = bounds(agent.id)
        assertTrue("starts toward the end, ${early.left}", early.left > 0f && early.left <= 30 * density)
        assertTrue("the list moves toward the start", row().left < listRest.left)
        assertTrue("not showing yet", red() < 0.15f)

        advance(96)
        assertTrue("fading in", red() in 0.15f..0.9f)
        assertTrue("still arriving", bounds(agent.id).left in 0f..early.left)

        settle()
        assertEquals(0f, bounds(agent.id).left)
        assertTrue(red() > 0.95f)
    }

    @Test
    fun `back without a gesture moves the other way`() {
        val backStack = NavBackStack<Destination>(Destination.AgentList)
        show(backStack)
        val listRest = row()
        compose.runOnIdle { backStack.add(agent) }
        compose.waitForIdle()

        during(48) { back.onBackPressed() }
        assertTrue("the agent leaves toward the end", bounds(agent.id).left > 0f)
        assertTrue("the list comes from the start", row().left < listRest.left)

        settle()
        assertEquals(listRest, row())
        compose.onNodeWithTag(agent.id).assertDoesNotExist()
    }

    @Test
    fun `the end is on the left in right-to-left layouts`() {
        val backStack = NavBackStack<Destination>(Destination.AgentList)
        show(backStack, LayoutDirection.Rtl)
        during(48) { backStack.add(agent) }
        assertTrue(bounds(agent.id).left < 0f)
    }

    @Test
    fun `an agent that replaces another fades through`() {
        val backStack = NavBackStack<Destination>(Destination.AgentList, agent)
        show(backStack)
        val rest = bounds(agent.id)

        during(48) { backStack.show(other) }
        val early = bounds(other.id)
        assertEquals(0.92f, early.width / rest.width, 0.01f)
        assertEquals(rest.center.x, early.center.x, 1f)

        settle()
        assertEquals(rest, bounds(other.id))
    }

    @Test
    fun `back after a gesture carries the gesture's preview on, the list settling into place`() {
        val backStack = NavBackStack<Destination>(Destination.AgentList)
        show(backStack)
        val listRest = row()
        compose.runOnIdle { backStack.add(agent) }
        compose.waitForIdle()
        // A slow swipe, half way over half a second.
        compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 800f, 0f, BackEventCompat.EDGE_LEFT, 1_000)) }
        compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(0f, 800f, 0.5f, BackEventCompat.EDGE_LEFT, 1_500)) }
        compose.waitForIdle()
        val setBack = row()
        assertTrue("the list sits set back under the gesture", setBack.width < listRest.width)

        during { back.onBackPressed() }
        var last = setBack
        repeat(30) {
            val now = row()
            assertTrue(
                "the list grows back toward its place, dipping no more than a little as the release bounces",
                now.width >= last.width - 0.02f * listRest.width && now.width <= listRest.width + 0.5f,
            )
            last = now
            advance(FRAME)
        }
        settle()
        assertEquals(listRest, row())
        assertEquals(listOf<Destination>(Destination.AgentList), backStack.toList())
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun `beside the list a role opened from an agent comes forward in the pane`() {
        val backStack = NavBackStack<Destination>(Destination.AgentList, agent)
        show(backStack)
        val pane = bounds(agent.id)
        val listRest = row()

        during(48) { backStack.add(Destination.Role("assistant")) }
        val role = left(ROLE)
        assertTrue("starts toward the end, ${role - pane.left}", role > pane.left && role <= pane.left + 30 * density)
        assertTrue("the agent moves toward the start", left(agent.id) < pane.left)
        assertEquals(listRest, row())

        settle()
        assertEquals(pane, bounds(ROLE))
        compose.onNodeWithTag(agent.id).assertDoesNotExist()

        during(48) { back.onBackPressed() }
        assertTrue("back brings the agent from the start", left(agent.id) < pane.left)
        assertTrue("and the role leaves toward the end", left(ROLE) > pane.left)
        settle()
        assertEquals(pane, bounds(agent.id))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun `beside the list another agent fades through in the pane`() {
        val backStack = NavBackStack<Destination>(Destination.AgentList, agent)
        show(backStack)
        val pane = bounds(agent.id)

        during(48) { backStack.show(other) }
        assertEquals(0.92f, bounds(other.id).width / pane.width, 0.01f)
        assertEquals(pane.center.x, bounds(other.id).center.x, 1f)

        settle()
        assertEquals(pane, bounds(other.id))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun `beside the list back after a gesture shows the new agent page without another transition`() {
        val backStack = NavBackStack<Destination>(Destination.AgentList, agent)
        show(backStack)
        val pane = bounds(agent.id)
        compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 800f, 0f, BackEventCompat.EDGE_LEFT)) }
        compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(0f, 800f, 0.5f, BackEventCompat.EDGE_LEFT)) }
        compose.waitForIdle()

        during { back.onBackPressed() }
        assertEquals("back goes as it commits", listOf<Destination>(Destination.AgentList), backStack.toList())
        // The 450 ms play-out, and a frame for the pane to end it.
        advance(450 + 2 * FRAME)
        assertEquals("not scaled", pane.width, bounds(NEW_AGENT).width, 1f)
        assertEquals(pane.left, bounds(NEW_AGENT).left, 1f)
    }

    /** Starts a back gesture from the left edge and moves it to [progress]. */
    private fun swipe(progress: Float) {
        compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 800f, 0f, BackEventCompat.EDGE_LEFT)) }
        compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(0f, 800f, progress, BackEventCompat.EDGE_LEFT)) }
        compose.waitForIdle()
    }

    private var traceShowing by mutableStateOf(false)

    /** An agent's conversation on white, as chat or as a red stand-in for Trace, which back leaves. */
    private fun showConversation() {
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            FleetTheme(lightColorScheme()) {
                val chat = remember { SampleConversation.markdown() }
                val backToChat = rememberViewBackState()
                ViewBackHandler(backToChat, enabled = traceShowing) { traceShowing = false }
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    ConversationBody(
                        chat = chat,
                        images = SampleConversation.images,
                        connectionDown = false,
                        onRetry = {},
                        onLoadOlder = {},
                        onLeave = {},
                        trace = if (traceShowing) ({ Box(Modifier.fillMaxSize().background(Color.Red).testTag(TRACE)) }) else null,
                        traceBack = backToChat,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    /** Whether the window's top left corner shows Trace, which a rounded clip would leave bare. */
    private fun cornerRed(): Boolean = compose.onRoot().captureToImage().toPixelMap()[0, 0].let { it.red - it.green > 0.2f }

    @Test
    fun `chat and Trace crossfade in place`() {
        traceShowing = true
        showConversation()
        val rest = bounds(TRACE)
        compose.runOnIdle { traceShowing = false }
        compose.waitForIdle()

        during { traceShowing = true }
        advanceUntil { red() > 0.05f }
        assertEquals("not scaled", rest, bounds(TRACE))
        assertTrue("fading in, ${red()}", red() < 0.95f)
        settle()
        assertEquals(rest, bounds(TRACE))
        assertTrue(red() > 0.95f)
    }

    @Test
    fun `a back gesture from Trace dims it in place, and cancelling restores it`() {
        traceShowing = true
        showConversation()
        val rest = bounds(TRACE)

        swipe(0.5f)
        assertEquals("not scaled or moved", rest, bounds(TRACE))
        assertTrue("corners not clipped", cornerRed())
        assertTrue("dimmed, ${red()}", red() in 0.5f..0.95f)

        compose.runOnIdle { back.dispatchOnBackCancelled() }
        compose.waitForIdle()
        assertTrue(traceShowing)
        assertTrue(red() > 0.95f)
    }

    @Test
    fun `a committed back gesture from Trace crossfades to chat from where it dimmed`() {
        traceShowing = true
        showConversation()
        swipe(1f)
        val dimmed = red()

        during { back.onBackPressed() }
        assertTrue(!traceShowing)
        var last = dimmed
        repeat(4) {
            val now = red()
            assertTrue("fades from the dimmed view, $now after $last", now <= last + 0.01f)
            last = now
            advance(FRAME)
        }
        settle()
        compose.onNodeWithTag(TRACE).assertDoesNotExist()
    }

    private var section by mutableStateOf(Section.Ready)

    /** The list, whose rows are named for their section, such as “Working 1”. */
    private fun showSections() {
        fun rows(label: String) = (1..5).map { AgentRowModel("$label$it", "$label $it", "Assistant", Inbox.PENDING, 0L) }
        fun content(label: String) = AgentListContent(
            pinned = emptyList(), agents = rows(label), empty = null, working = 0, snoozed = 0, stalled = 0,
            loadMore = false, loadingMore = false, settledFailed = false,
        )
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            FleetTheme(lightColorScheme()) {
                AgentListPane(
                    content = content(section.name), section = section, openAgent = null, connection = null, live = true,
                    onChooseSection = { section = it }, onOpenAgent = {}, onNewAgent = {}, onLoadSettled = {},
                    onRetryConnection = {}, onOpenSettings = {},
                )
            }
        }
        compose.waitForIdle()
    }

    private fun textBounds(text: String): Rect = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot

    private fun capture(): PixelMap = compose.onRoot().captureToImage().toPixelMap()

    private fun PixelMap.ink(point: IntOffset): Float = this[point.x, point.y].let { 1f - (it.red + it.green + it.blue) / 3f }

    /** The points of the list's first five rows that are inked in [shown] and blank in [other], where only [shown]'s rows draw. */
    private fun onlyIn(shown: PixelMap, other: PixelMap, rows: Rect): List<IntOffset> =
        (rows.top.toInt() until rows.bottom.toInt()).flatMap { y ->
            (0 until shown.width).map { x -> IntOffset(x, y) }
        }.filter { shown.ink(it) > 0.3f && other.ink(it) < 0.02f }.also { assertTrue("no ink of its own", it.isNotEmpty()) }

    /** How much of [shown]'s ink at [points] the window shows now, from 0 to 1. */
    private fun shownInk(points: List<IntOffset>, shown: PixelMap): Float {
        val now = capture()
        return points.sumOf { now.ink(it).toDouble() }.toFloat() / points.sumOf { shown.ink(it).toDouble() }.toFloat()
    }

    /** Shows [first] and then [second] at rest, and gives what each looks like and where their rows are. */
    private fun sections(first: Section, second: Section): Triple<PixelMap, PixelMap, Rect> {
        section = first
        showSections()
        val firstLooks = capture()
        val rows = Rect(0f, textBounds("${first.name} 1").top, 0f, textBounds("${first.name} 5").bottom)
        compose.runOnIdle { section = second }
        compose.waitForIdle()
        return Triple(firstLooks, capture(), rows)
    }

    @Test
    fun `switching sections crossfades the rows in place, under a bar that stays`() {
        val (working, ready, rows) = sections(Section.Working, Section.Ready)
        val restRow = textBounds("Ready 1")
        val bar = textBounds("Working")
        val workingOnly = onlyIn(working, ready, rows)

        during { section = Section.Working }
        advanceUntil { shownInk(workingOnly, working) > 0.05f }
        assertEquals("not scaled or moved", restRow.topLeft, textBounds("Working 1").topLeft)
        assertTrue("fading in, ${shownInk(workingOnly, working)}", shownInk(workingOnly, working) < 0.95f)
        compose.onNodeWithText("Ready 1").assertExists()
        assertEquals(bar, textBounds("Working"))

        settle()
        compose.onNodeWithText("Ready 1").assertDoesNotExist()
        assertEquals(1f, shownInk(workingOnly, working), 0.01f)
    }

    @Test
    fun `a back gesture from a section dims its rows in place, and cancelling restores them`() {
        val (ready, working, rows) = sections(Section.Ready, Section.Working)
        val rest = textBounds("Working 1")
        val bar = textBounds("Working")
        val inked = onlyIn(working, ready, rows)

        swipe(0.5f)
        assertEquals("not scaled or moved", rest, textBounds("Working 1"))
        assertEquals(bar, textBounds("Working"))
        assertTrue("dimmed, ${shownInk(inked, working)}", shownInk(inked, working) in 0.4f..0.95f)

        compose.runOnIdle { back.dispatchOnBackCancelled() }
        compose.waitForIdle()
        assertEquals(Section.Working, section)
        assertEquals(1f, shownInk(inked, working), 0.01f)
    }

    @Test
    fun `a committed back gesture from a section crossfades to Ready from where it dimmed`() {
        val (ready, settled, rows) = sections(Section.Ready, Section.Settled)
        val settledOnly = onlyIn(settled, ready, rows)
        swipe(1f)
        val dimmed = shownInk(settledOnly, settled)
        assertTrue("dimmed, $dimmed", dimmed < 0.95f)

        during { back.onBackPressed() }
        assertEquals(Section.Ready, section)
        var last = dimmed
        repeat(4) {
            val now = shownInk(settledOnly, settled)
            assertTrue("fades from the dimmed rows, $now after $last", now <= last + 0.01f)
            last = now
            advance(FRAME)
        }
        settle()
        compose.onNodeWithText("Settled 1").assertDoesNotExist()
        assertTrue("faded out", shownInk(settledOnly, settled) < 0.05f)
    }
}

private const val FRAME = 16L
private const val ROW = "Release checklist for 2.4"
private const val ROLE = "role"
private const val NEW_AGENT = "new agent"
private const val TRACE = "trace"
