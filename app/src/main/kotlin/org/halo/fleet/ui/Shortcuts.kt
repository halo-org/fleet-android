package org.halo.fleet.ui

import android.view.KeyEvent
import androidx.annotation.StringRes
import org.halo.fleet.R

/** The action of the launcher's **New agent** shortcut, declared in `res/xml/shortcuts.xml`. */
const val ACTION_NEW_AGENT = "org.halo.fleet.action.NEW_AGENT"

/** What a keyboard shortcut does in the signed-in app. */
enum class Shortcut { NewAgent, ToggleList }

/**
 * The shortcut a key press with Ctrl makes, if any. Fleet Web's Ctrl+Shift+O
 * starts a new agent as well as Android's usual Ctrl+N.
 */
fun shortcutFor(keyCode: Int, ctrl: Boolean, shift: Boolean, alt: Boolean, meta: Boolean): Shortcut? {
    if (!ctrl || alt || meta) return null
    return when (keyCode) {
        KeyEvent.KEYCODE_N -> Shortcut.NewAgent.takeIf { !shift }
        KeyEvent.KEYCODE_O -> Shortcut.NewAgent.takeIf { shift }
        KeyEvent.KEYCODE_B -> Shortcut.ToggleList.takeIf { !shift }
        else -> null
    }
}

/** A shortcut as Settings and the system's shortcut list show it: what it does and its keys. */
data class ShortcutKeys(@StringRes val label: Int, val keyCode: Int, val modifiers: Int)

/** Every shortcut the app has, in the order they are listed. */
val shortcutList = listOf(
    ShortcutKeys(R.string.shortcut_new_agent, KeyEvent.KEYCODE_N, KeyEvent.META_CTRL_ON),
    ShortcutKeys(R.string.shortcut_new_agent, KeyEvent.KEYCODE_O, KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON),
    ShortcutKeys(R.string.shortcut_toggle_list, KeyEvent.KEYCODE_B, KeyEvent.META_CTRL_ON),
    ShortcutKeys(R.string.shortcut_send, KeyEvent.KEYCODE_ENTER, KeyEvent.META_CTRL_ON),
    ShortcutKeys(R.string.shortcut_queue, KeyEvent.KEYCODE_ENTER, KeyEvent.META_ALT_ON),
)

/** The keys of a shortcut by name, such as “Ctrl”, “Shift” and “N”. Its key is Enter or a letter. */
fun ShortcutKeys.keyNames(): List<String> = buildList {
    if (modifiers and KeyEvent.META_CTRL_ON != 0) add("Ctrl")
    if (modifiers and KeyEvent.META_ALT_ON != 0) add("Alt")
    if (modifiers and KeyEvent.META_SHIFT_ON != 0) add("Shift")
    add(if (keyCode == KeyEvent.KEYCODE_ENTER) "Enter" else ('A' + (keyCode - KeyEvent.KEYCODE_A)).toString())
}
