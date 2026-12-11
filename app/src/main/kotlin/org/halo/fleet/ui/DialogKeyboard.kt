package org.halo.fleet.ui

import android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE
import android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider

/**
 * Focuses [field] as its dialog opens, with the keyboard up. Call it from
 * the dialog's content, which composes after the dialog's caller.
 *
 * A dialog's window leaves the keyboard state unspecified, and Android
 * hides the keyboard when such a window gains focus without a text field
 * connected to the keyboard. Compose connects a focused field only once
 * its window has focus, so that hide can come after the field shows the
 * keyboard. A window that asks for the keyboard is not hidden this way.
 */
@Composable
fun FocusWithKeyboard(field: FocusRequester, key: Any? = Unit) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    DisposableEffect(window) {
        window?.setSoftInputMode(window.attributes.softInputMode and SOFT_INPUT_MASK_STATE.inv() or SOFT_INPUT_STATE_VISIBLE)
        onDispose {}
    }
    LaunchedEffect(key) { runCatching { field.requestFocus() } }
}
