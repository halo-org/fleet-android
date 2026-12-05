package org.halo.fleet.ui

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * How an item enters, moves within and leaves a lazy list, with the theme's
 * motion. Each part can be left out: items that stand in for one another,
 * such as a reply in progress and the reply it becomes, swap without a
 * fade, and items that change height while others follow them, such as
 * streamed text or an opening Trace row, do not move with a spring, which
 * would trail behind. The system's remove-animations setting holds them all
 * still.
 */
@Composable
fun Modifier.itemMotion(scope: LazyItemScope, fadeIn: Boolean = true, move: Boolean = true, fadeOut: Boolean = true): Modifier {
    if (!fadeIn && !move && !fadeOut) return this
    val motion = MaterialTheme.motionScheme
    return with(scope) {
        animateItem(
            fadeInSpec = if (fadeIn) motion.defaultEffectsSpec() else null,
            placementSpec = if (move) motion.defaultSpatialSpec() else null,
            fadeOutSpec = if (fadeOut) motion.fastEffectsSpec() else null,
        )
    }
}
