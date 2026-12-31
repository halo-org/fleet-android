package org.halo.fleet.ui.conversation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.ui.GroupedMenu
import org.halo.fleet.ui.MenuGroup
import org.halo.fleet.ui.MenuItemPadding
import org.halo.fleet.ui.MenuItemSpacing
import org.halo.fleet.ui.menuItemShapes

@Composable
internal fun MessageScope.label() = stringResource(
    when (this) {
        MessageScope.All -> R.string.messages_all
        MessageScope.User -> R.string.messages_you
        MessageScope.Agent -> R.string.messages_agent
    },
)

@Composable
internal fun AuthorMenu(panel: MessageSelection, compact: Boolean, onScope: (MessageScope) -> Unit) {
    var expanded by remember(panel) { mutableStateOf(false) }
    val label = panel.scope.label()
    val description = stringResource(R.string.messages_filter, label)
    val colors = MaterialTheme.colorScheme
    Box {
        FilledTonalButton(
            onClick = { expanded = true },
            modifier = Modifier.widthIn(min = 48.dp).semantics { contentDescription = description },
            enabled = !panel.jumping,
            colors = if (panel.scope != MessageScope.All) ButtonDefaults.filledTonalButtonColors() else
                ButtonDefaults.filledTonalButtonColors(containerColor = colors.surfaceContainerHighest, contentColor = colors.onSurface),
            contentPadding = if (compact) PaddingValues(0.dp) else PaddingValues(start = 14.dp, end = 8.dp),
        ) {
            if (compact) {
                Icon(painterResource(R.drawable.ic_tune), null, Modifier.size(20.dp))
            } else {
                Text(label, maxLines = 1)
                Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(20.dp))
            }
        }
        GroupedMenu(expanded, { expanded = false }) {
            MenuGroup(0, 1, Modifier.widthIn(min = 160.dp)) {
                MessageScope.entries.forEachIndexed { i, scope ->
                    MenuItemSpacing {
                        SelectableDropdownMenuItem(
                            selected = panel.scope == scope,
                            onClick = { expanded = false; onScope(scope) },
                            text = { Text(if (scope == MessageScope.All) stringResource(R.string.messages_everyone) else scope.label()) },
                            shapes = menuItemShapes(i, MessageScope.entries.size),
                            selectedLeadingIcon = { Icon(painterResource(R.drawable.ic_check), null) },
                            contentPadding = MenuItemPadding,
                        )
                    }
                }
            }
        }
    }
}
