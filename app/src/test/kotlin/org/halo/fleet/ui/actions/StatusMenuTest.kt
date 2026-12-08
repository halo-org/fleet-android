package org.halo.fleet.ui.actions

import org.halo.fleet.sync.Activity
import org.halo.fleet.sync.AgentDetails
import org.halo.fleet.sync.AgentParent
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.Inbox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.sync.under

/** Which actions the status menu offers in each state, as Fleet Web's `renderInboxStatus` decides. */
class StatusMenuTest {

    private fun summary(inbox: String, pinned: Long? = null, until: Long? = null) =
        RootSummary(id = "7", role = "assistant", inbox = inbox, pinned = pinned, until = until, metadataVersion = "5")

    private val details = AgentDetails(id = "7", role = "assistant", metadataVersion = "5")

    @Test
    fun `an idle ready agent can be renamed, pinned, settled, snoozed and deleted`() {
        val menu = statusMenu(summary(Inbox.PENDING), details)!!

        assertEquals(Inbox.PENDING, menu.inbox)
        assertTrue(menu.rename && menu.pin && menu.settle && menu.snooze && menu.delete)
        assertFalse(menu.restore)
        assertFalse(menu.pinned)
        assertFalse(menu.stopBackground)
        assertNull(menu.until)
    }

    @Test
    fun `a working agent offers no inbox moves, but can still be deleted`() {
        val menu = statusMenu(summary(Inbox.BUSY), details)!!

        assertTrue(menu.rename && menu.pin && menu.delete)
        assertFalse(menu.restore || menu.settle || menu.snooze)
    }

    @Test
    fun `a snoozed agent says when it wakes and can be woken, settled or snoozed again`() {
        val menu = statusMenu(summary(Inbox.SNOOZED, until = 1796335500000L), details)!!

        assertEquals(1796335500000L, menu.until)
        assertTrue(menu.restore && menu.settle && menu.snooze && menu.pin)
    }

    @Test
    fun `a settled agent can be restored but not pinned or settled`() {
        val menu = statusMenu(summary(Inbox.SETTLED), details)!!

        assertTrue(menu.restore && menu.snooze && menu.delete)
        assertFalse(menu.pin || menu.settle)
    }

    @Test
    fun `pins come from the newest metadata`() {
        val pinned = summary(Inbox.PENDING, pinned = 1).copy(metadataVersion = "4")
        assertTrue(statusMenu(pinned, details.copy(metadataVersion = "3"))!!.pinned)
        assertFalse(statusMenu(pinned, details.copy(metadataVersion = "6"))!!.pinned)
    }

    @Test
    fun `stop background work shows only while async calls run and nothing already stops them`() {
        val busy = summary(Inbox.BUSY)
        assertTrue(statusMenu(busy, details, Activity(), background = true)!!.stopBackground)
        assertFalse(statusMenu(busy, details, Activity(), background = false)!!.stopBackground)
        assertFalse(statusMenu(busy, details, Activity(interruptIncludesAsyncToolCalls = true), background = true)!!.stopBackground)
        assertFalse(statusMenu(busy, details, Activity(), background = true, stopping = true)!!.stopBackground)
    }

    @Test
    fun `an agent opened before its place in the list is known can only be renamed`() {
        val menu = statusMenu(null, details)!!

        assertNull(menu.inbox)
        assertTrue(menu.rename)
        assertFalse(menu.pin || menu.restore || menu.settle || menu.snooze || menu.stopBackground || menu.delete)
    }

    @Test
    fun `renaming waits for the agent's own metadata, unless the list's summary will do`() {
        assertFalse(statusMenu(summary(Inbox.PENDING), null)!!.rename)
        assertTrue(statusMenu(summary(Inbox.PENDING), null, renamable = true)!!.rename)
    }

    @Test
    fun `subagents and unknown agents have no menu`() {
        assertNull(statusMenu(null, null))
        assertNull(statusMenu(summary(Inbox.BUSY).under(AgentParent("1", "call")), details))
        assertNull(statusMenu(null, details.copy(parent = AgentParent("1", "call"))))
    }

    @Test
    fun `snooze presets wake in an hour, three hours, or at nine tomorrow`() {
        val zone = ZoneId.of("America/Los_Angeles")
        val now = Instant.parse("2026-12-03T20:00:00Z").toEpochMilli() // Noon in Los Angeles

        assertEquals(now + 3_600_000, SnoozeChoice.Hour.until(now, zone))
        assertEquals(now + 10_800_000, SnoozeChoice.ThreeHours.until(now, zone))
        assertEquals(Instant.parse("2026-12-04T17:00:00Z").toEpochMilli(), SnoozeChoice.TomorrowMorning.until(now, zone))
        assertEquals(Instant.parse("2026-12-03T21:00:00Z").toEpochMilli(), nextFullHour(now + 1_500_000, zone))
    }
}
