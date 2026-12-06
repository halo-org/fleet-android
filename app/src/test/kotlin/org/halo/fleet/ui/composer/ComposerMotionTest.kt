package org.halo.fleet.ui.composer

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.insert
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import org.halo.fleet.ui.SampleConversation
import org.halo.fleet.ui.WithComposer
import org.halo.fleet.ui.conversation.ChatScroll
import org.halo.fleet.ui.conversation.END_GAP
import org.halo.fleet.ui.conversation.ListInsets
import org.halo.fleet.ui.conversation.rememberListInsets
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The composer eases to its draft's height under a chat that follows its
 * end: clearing many lines, and typing one more, with the chat's end kept
 * clear of it all the while.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp")
class ComposerMotionTest {

    /** The system's animator duration scale, which “Remove animations” sets to 0. */
    private val scale = object : MotionDurationScale {
        override var scaleFactor = 1f
    }

    @get:Rule
    val compose = createComposeRule(effectContext = scale)

    private val field = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)
    private val draft = Draft("7", TextFieldState(lines(10)), mutableStateListOf())
    private lateinit var insets: ListInsets
    private lateinit var scroll: ChatScroll
    private val density get() = compose.density.density

    private fun lines(count: Int) = (1..count).joinToString("\n") { "Line $it of a long message" }

    private fun show() {
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                WithComposer(
                    showComposer = true,
                    composer = {
                        ComposerBar(
                            draft = draft,
                            placeholder = "Send a message…",
                            action = ComposerAction.Send(enabled = true, chooseDelivery = false),
                            enabled = true,
                            sending = false,
                            role = null,
                            queued = emptyList(),
                            messages = ShortMessages(),
                            images = SampleConversation.images,
                            onSend = { _, _ -> },
                            onInterrupt = {},
                            onAttach = {},
                            onRetry = {},
                            onRemove = {},
                        )
                    },
                ) {
                    val list = rememberLazyListState(initialFirstVisibleItemIndex = 99)
                    val scope = rememberCoroutineScope()
                    insets = rememberListInsets()
                    scroll = remember { ChatScroll(list, scope, margin = 0f, latestDistance = 0f, response = { null }) }
                    LaunchedEffect(scroll) {
                        scroll.toLatest(smooth = false)
                        scroll.keepFollowing()
                    }
                    LazyColumn(
                        state = list,
                        modifier = Modifier.fillMaxSize().then(insets.modifier),
                        contentPadding = remember(insets) { insets.padding(horizontal = 16.dp, top = 8.dp, gap = END_GAP) },
                    ) {
                        items(100, key = { it }) { Text("Message $it", Modifier.height(60.dp)) }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun field(): SemanticsNode = compose.onNode(field).fetchSemanticsNode()

    /** The height of the field that shows, in dp. */
    private fun shown(): Float = field().boundsInRoot.height / density

    /** How far up the composer reaches, in dp. */
    private fun composer(): Float = compose.runOnIdle { insets.covered } / density

    private fun attachBottom(): Float = compose.onNodeWithContentDescription("Attach images").fetchSemanticsNode().boundsInRoot.bottom

    private fun assertAtEnd() {
        val distance = compose.runOnIdle { scroll.distanceFromEnd() }
        assertTrue("The chat is $distance px from its end", distance <= 1f)
    }

    @Test
    fun `clearing a long draft eases the composer down to one line`() {
        show()
        val start = composer()
        val buttons = attachBottom()
        assertEquals(EIGHT_LINES, shown(), 1f)
        assertAtEnd()

        compose.runOnUiThread { draft.text.clearText() }
        // Laying out the cleared field starts easing, from the next frame.
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        val samples = (1..4).map {
            compose.mainClock.advanceTimeByFrame()
            assertAtEnd()
            assertEquals(buttons, attachBottom(), 0.5f)
            composer()
        }
        for (height in samples) {
            assertTrue("The composer is $height dp, from $start", height < start - 1f && height > start - (EIGHT_LINES - ONE_LINE) + 1f)
        }
        assertTrue("It keeps moving down: $samples", samples.zipWithNext().all { (a, b) -> b < a })

        compose.mainClock.advanceTimeBy(2_000)
        assertEquals(ONE_LINE, shown(), 0.5f)
        assertEquals(start - (EIGHT_LINES - ONE_LINE), composer(), 1f)
        assertEquals(buttons, attachBottom(), 0.5f)
        assertAtEnd()
    }

    @Test
    fun `a new line eases in from below, the line and buttons in view throughout`() {
        draft.text.edit { replace(0, length, lines(2)) }
        show()
        val start = composer()
        val buttons = attachBottom()
        assertEquals(ONE_LINE + LINE, shown(), 0.5f)

        compose.runOnUiThread {
            draft.text.edit {
                insert(length, "\nLine 3 of a long message")
                placeCursorAtEnd()
            }
        }
        val samples = (1..3).map {
            compose.mainClock.advanceTimeByFrame()
            val node = field()
            // The field's bottom, where the new line and cursor are, is never cut off; only its top is.
            val bottom = node.positionInRoot.y + node.size.height
            assertEquals(bottom, node.boundsInRoot.bottom, 0.5f)
            assertEquals(buttons, attachBottom(), 0.5f)
            assertAtEnd()
            composer()
        }
        assertTrue("The composer eases from $start: $samples", samples.any { it > start + 1f && it < start + LINE - 1f })

        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(ONE_LINE + 2 * LINE, shown(), 0.5f)
        assertEquals(start + LINE, composer(), 1f)
        assertAtEnd()
    }

    @Test
    fun `with animations removed the composer changes height at once`() {
        scale.scaleFactor = 0f
        show()
        val start = composer()
        compose.runOnUiThread { draft.text.clearText() }
        assertEquals(ONE_LINE, shown(), 0.5f)
        compose.mainClock.advanceTimeByFrame()
        assertEquals(start - (EIGHT_LINES - ONE_LINE), composer(), 1f)
        assertAtEnd()
    }
}

private const val LINE = 24f

/** The field's padding around its text, in dp, with native text measurement. */
private const val PADDING = 32f
private const val ONE_LINE = LINE + PADDING
private const val EIGHT_LINES = 8 * LINE + PADDING
