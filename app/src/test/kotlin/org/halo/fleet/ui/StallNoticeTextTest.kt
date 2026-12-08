package org.halo.fleet.ui

import org.halo.fleet.sync.Activity
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.StallReason
import org.halo.fleet.sync.StallReport
import org.halo.fleet.sync.deadlineTime
import org.halo.fleet.sync.stallNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.ZoneId
import java.util.Locale
import org.halo.fleet.sync.RootSummary

/** The stall notice's wording, ported from Fleet Web's `stalled.test.mjs`. */
@RunWith(RobolectricTestRunner::class)
class StallNoticeTextTest {

    private val resources = RuntimeEnvironment.getApplication().resources

    // Noon on 3 December 2026 in Los Angeles, eight hours behind UTC.
    private val now = 1796328000000L
    private val today = 1796335500000L // 14:05 there
    private val later = 1796520600000L // 5 December, 17:30 there
    private val toolNotFound = StallReason("tool_not_found", role = "broken", alias = "missing", tool = "tools:missing")
    private val modelError = StallReason("model_error", model = "openai:gpt")

    private fun words(activity: StallReport, descendant: StallReport? = null): Pair<String, String?>? {
        val notice = stallNotice(activity, descendant) ?: return null
        val text = stallNoticeText(resources, notice) {
            deadlineTime(it, now, ZoneId.of("America/Los_Angeles"), Locale.forLanguageTag("en-GB"), is24Hour = true)
        }
        return text.title to text.reason
    }

    private fun child(stalled: StallReason?, until: Long? = null) = RootSummary(id = "3", stalled = stalled, stalledUntil = until)

    @Test
    fun `unknown kinds have no detail`() {
        assertEquals("This agent can’t continue." to null, words(Activity(stalled = StallReason("quota_exhausted"))))
    }

    @Test
    fun `the agent's own stall leads, and stalls below start general`() {
        assertNull(words(Activity(turn = "active")))
        assertEquals("A subagent can’t continue." to null, words(Activity(stalledDescendants = 1)))
        val gone = child(StallReason("role_not_found", role = "gone"))
        assertEquals("2 subagents can’t continue." to "Role “gone” doesn’t exist.", words(Activity(stalledDescendants = 2), gone))
        assertEquals(
            "This agent and 1 subagent can’t continue." to "Role “broken” uses tool “tools:missing”, which doesn’t exist.",
            words(Activity(stalled = toolNotFound, stalledDescendants = 1), gone),
        )
    }

    @Test
    fun `a stall with a deadline waits instead of needing someone`() {
        assertEquals(
            "This agent is waiting until 14:05." to "Model “openai:gpt” is unavailable until then.",
            words(Activity(stalled = modelError, stalledUntil = today)),
        )
        assertEquals(
            "This agent is waiting until 5 Dec, 17:30." to "Model “openai:gpt” is unavailable until then.",
            words(Activity(stalled = modelError, stalledUntil = later)),
        )
        // Reasons that no deadline fixes keep their sentence, and unknown kinds have none.
        assertEquals(
            "Role “broken” uses tool “tools:missing”, which doesn’t exist.",
            words(Activity(stalled = toolNotFound, stalledUntil = today))?.second,
        )
        assertEquals("This agent is waiting until 14:05." to null, words(Activity(stalled = StallReason("quota"), stalledUntil = today)))
    }

    @Test
    fun `a missing deadline is a stall that needs someone`() {
        assertEquals(
            "This agent can’t continue." to "Model “openai:gpt” can’t be used until its connection or settings are fixed.",
            words(Activity(stalled = modelError)),
        )
    }

    @Test
    fun `a stalled subagent's deadline shows when it is the only one stalled`() {
        val waiting = child(modelError, today)
        assertEquals(
            "A subagent is waiting until 14:05." to "Model “openai:gpt” is unavailable until then.",
            words(Activity(stalledDescendants = 1), waiting),
        )
        // Fleet only counts the others, so they may still need someone.
        assertEquals(
            "2 subagents can’t continue." to "Model “openai:gpt” is unavailable until 14:05.",
            words(Activity(stalledDescendants = 2), waiting),
        )
        assertEquals("One is waiting until 14:05.", words(Activity(stalledDescendants = 2), child(StallReason("quota"), today))?.second)
        assertEquals(
            "This agent is waiting until 5 Dec, 17:30, and 1 subagent can’t continue." to "Model “openai:gpt” is unavailable until then.",
            words(Activity(stalled = modelError, stalledUntil = later, stalledDescendants = 1), waiting),
        )
        // The agent's own stall without a deadline leads as before.
        assertEquals("This agent and 1 subagent can’t continue.", words(Activity(stalled = toolNotFound, stalledDescendants = 1), waiting)?.first)
    }
}
