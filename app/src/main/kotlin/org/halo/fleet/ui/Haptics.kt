package org.halo.fleet.ui

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType

/** The platform's light tick for a switch or checkbox turning [on] or off. */
fun HapticFeedback.toggled(on: Boolean) {
    performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
}
