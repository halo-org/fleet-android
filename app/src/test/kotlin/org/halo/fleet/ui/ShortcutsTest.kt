package org.halo.fleet.ui

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShortcutsTest {

    private fun shortcut(keyCode: Int, ctrl: Boolean = true, shift: Boolean = false, alt: Boolean = false, meta: Boolean = false) =
        shortcutFor(keyCode, ctrl, shift, alt, meta)

    @Test
    fun ctrlNAndCtrlShiftOStartANewAgent() {
        assertEquals(Shortcut.NewAgent, shortcut(KeyEvent.KEYCODE_N))
        assertEquals(Shortcut.NewAgent, shortcut(KeyEvent.KEYCODE_O, shift = true))
        assertNull(shortcut(KeyEvent.KEYCODE_O))
        assertNull(shortcut(KeyEvent.KEYCODE_N, shift = true))
    }

    @Test
    fun ctrlBShowsOrHidesTheList() {
        assertEquals(Shortcut.ToggleList, shortcut(KeyEvent.KEYCODE_B))
        assertNull(shortcut(KeyEvent.KEYCODE_B, ctrl = false))
    }

    @Test
    fun otherModifiersAreNotShortcuts() {
        assertNull(shortcut(KeyEvent.KEYCODE_N, alt = true))
        assertNull(shortcut(KeyEvent.KEYCODE_N, meta = true))
        assertNull(shortcut(KeyEvent.KEYCODE_A))
    }

    @Test
    fun shortcutsAreNamedByTheirKeys() {
        assertEquals(
            listOf(listOf("Ctrl", "N"), listOf("Ctrl", "Shift", "O"), listOf("Ctrl", "B"), listOf("Ctrl", "Enter"), listOf("Alt", "Enter")),
            shortcutList.map { it.keyNames() },
        )
    }
}
