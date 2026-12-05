package org.halo.fleet.ui.agents

import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
    ListButton(R.drawable.ic_arrow_back, label, stalled, onClick)
}

/** Shows the agent list beside the screen again on a wide window, with the same stalled mark. */
@Composable
fun ShowAgentListButton(stalled: Int, onClick: () -> Unit) {
    val label = if (stalled > 0) {
        pluralStringResource(R.plurals.show_agent_list_stalled, stalled, stalled)
    } else {
        stringResource(R.string.show_agent_list)
    }
    ListButton(R.drawable.ic_left_panel_open, label, stalled, onClick)
}

/**
 * The badge sits outside the button, at the top end of its icon, so that it
 * covers neither the glyph nor gets clipped by the button's shape.
 */
@Composable
private fun ListButton(icon: Int, label: String, stalled: Int, onClick: () -> Unit) {
    // Large text would make a numbered badge crowd the icon, so it becomes a dot.
    val numbered = LocalDensity.current.fontScale <= LARGE_TEXT
    BadgedBox(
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
        IconButton(onClick = onClick) {
            Icon(painterResource(icon), contentDescription = label)
        }
    }
}

private const val MAX_COUNT = 99
private const val LARGE_TEXT = 1.3f

/** How far the badge moves in from the button's corner, toward the icon's top end. */
private val BADGE_INSET = 6.dp
