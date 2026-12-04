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
    IconButton(onClick = onClick) {
        BadgedBox(badge = { if (stalled > 0) Badge() }) {
            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = label)
        }
    }
}
