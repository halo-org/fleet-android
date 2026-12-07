package org.halo.fleet.ui.agents

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.halo.fleet.R

/**
 * Returns to the agent list where it is not showing. While agents are marked
 * stalled, it carries a small badge with how many.
 */
@Composable
fun BackToAgentsButton(stalled: Int, onClick: () -> Unit) {
    val label = if (stalled > 0) {
        pluralStringResource(R.plurals.back_to_agents_stalled, stalled, stalled)
    } else {
        stringResource(R.string.back_to_agents)
    }
    ListButton(label, stalled, onClick) {
        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = null)
    }
}

/**
 * Hides or shows the list beside the open screen on a wide window. Its icon
 * crossfades between the two, and while the list is [hidden] it carries the
 * same stalled mark as the way back.
 */
@Composable
fun ListToggleButton(hidden: Boolean, stalled: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = when {
        !hidden -> stringResource(R.string.hide_agent_list)
        stalled > 0 -> pluralStringResource(R.plurals.show_agent_list_stalled, stalled, stalled)
        else -> stringResource(R.string.show_agent_list)
    }
    ListButton(label, if (hidden) stalled else 0, onClick, modifier) {
        Crossfade(hidden, animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(), label = "listToggle") { listHidden ->
            Icon(painterResource(if (listHidden) R.drawable.ic_left_panel_open else R.drawable.ic_left_panel_close), contentDescription = null)
        }
    }
}

/**
 * The badge sits outside the button, at the top end of its icon, so that it
 * covers neither the glyph nor gets clipped by the button's shape.
 */
@Composable
private fun ListButton(label: String, stalled: Int, onClick: () -> Unit, modifier: Modifier = Modifier, icon: @Composable () -> Unit) {
    // Large text would make a numbered badge crowd the icon, so it becomes a dot.
    val numbered = LocalDensity.current.fontScale <= LARGE_TEXT
    BadgedBox(
        modifier = modifier,
        badge = {
            when {
                stalled <= 0 -> Unit
                numbered -> Badge(Modifier.offset(x = (-BADGE_INSET), y = BADGE_INSET)) {
                    Text(if (stalled > MAX_COUNT) "$MAX_COUNT+" else stalled.toString())
                }
                else -> Badge(Modifier.offset(x = (-BADGE_INSET), y = BADGE_INSET))
            }
        },
    ) {
        IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = label }, content = icon)
    }
}

private const val MAX_COUNT = 99
private const val LARGE_TEXT = 1.3f

/** How far the badge moves in from the button's corner, toward the icon's top end. */
private val BADGE_INSET = 6.dp
