package org.halo.fleet.ui.agents

import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.halo.fleet.R

/**
 * Returns to the agent list where it is not showing. While agents are marked
 * stalled, it carries a red dot and says how many.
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
        BadgedBox(badge = { if (stalled > 0) Badge() }) {
            Icon(painterResource(icon), contentDescription = label)
        }
    }
}
