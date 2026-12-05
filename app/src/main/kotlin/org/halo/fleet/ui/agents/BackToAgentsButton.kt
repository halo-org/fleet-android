package org.halo.fleet.ui.agents

import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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

@Composable
private fun ListButton(icon: Int, label: String, stalled: Int, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        // Large text would make a numbered badge cover the icon, so it becomes a dot.
        val numbered = LocalDensity.current.fontScale <= LARGE_TEXT
        BadgedBox(
            badge = {
                when {
                    stalled <= 0 -> Unit
                    numbered -> Badge { Text(if (stalled > MAX_COUNT) "$MAX_COUNT+" else stalled.toString()) }
                    else -> Badge()
                }
            },
        ) {
            Icon(painterResource(icon), contentDescription = label)
        }
    }
}

private const val MAX_COUNT = 99
private const val LARGE_TEXT = 1.3f
