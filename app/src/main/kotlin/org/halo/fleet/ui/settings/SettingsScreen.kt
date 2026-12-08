package org.halo.fleet.ui.settings

import org.halo.fleet.ui.toggled
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.notifications.NotificationState
import org.halo.fleet.notifications.NotificationStatus
import org.halo.fleet.ui.roles.RoleContentWidth
import org.halo.fleet.ui.roles.RoleScaffold

/** What Settings can do, each leading elsewhere or changing a setting. */
class SettingsActions(
    val onBack: () -> Unit,
    val onOpenRoles: () -> Unit,
    val onOpenProviders: () -> Unit,
    val onNotificationsChange: (Boolean) -> Unit,
    val onOpenNotificationSettings: () -> Unit,
    val onFindPushApp: () -> Unit,
    val onSignOut: () -> Unit,
    val onOpenSkills: () -> Unit = {},
    val onOpenUsage: () -> Unit = {},
)

private enum class SettingsDialog { Shortcuts, SignOut, ChangeServer }

/**
 * Settings, in groups: the pages that configure agents, notifications, the
 * keyboard shortcuts, and the server with **Sign out**. While Fleet cannot
 * be reached, it says so above them.
 */
@Composable
fun SettingsScreen(
    server: String,
    unreachable: Boolean,
    notifications: NotificationState,
    signingOut: Boolean,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
    /** Whether this Fleet stores skills, so that Settings offers them. */
    skills: Boolean = false,
    /** Whether this Fleet records token usage, so that Settings offers it. */
    usage: Boolean = false,
) {
    var dialog by rememberSaveable { mutableStateOf<SettingsDialog?>(null) }
    RoleScaffold(title = stringResource(R.string.settings), onBack = actions.onBack, modifier = modifier) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.widthIn(max = RoleContentWidth).fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                if (unreachable) {
                    item(key = "unreachable", contentType = "notice") { Unreachable(server) }
                    gap("unreachable-gap")
                }
                val pages = 2 + (if (skills) 1 else 0) + (if (usage) 1 else 0)
                val providers = if (skills) 2 else 1
                item(key = "roles", contentType = ROW) {
                    LinkRow(R.drawable.ic_badge, R.string.roles_title, R.string.settings_roles_hint, 0, pages, actions.onOpenRoles)
                }
                if (skills) {
                    item(key = "skills", contentType = ROW) {
                        LinkRow(R.drawable.ic_menu_book, R.string.skills_title, R.string.settings_skills_hint, 1, pages, actions.onOpenSkills)
                    }
                }
                item(key = "providers", contentType = ROW) {
                    LinkRow(R.drawable.ic_hub, R.string.providers_title, R.string.settings_providers_hint, providers, pages, actions.onOpenProviders)
                }
                if (usage) {
                    item(key = "usage", contentType = ROW) {
                        LinkRow(R.drawable.ic_bar_chart, R.string.usage_title, R.string.settings_usage_hint, providers + 1, pages, actions.onOpenUsage)
                    }
                }
                gap("notifications-gap")
                notificationRows(notifications, actions)
                gap("keyboard-gap")
                item(key = "shortcuts", contentType = ROW) {
                    LinkRow(R.drawable.ic_keyboard, R.string.keyboard_shortcuts, R.string.settings_shortcuts_hint, 0, 1) {
                        dialog = SettingsDialog.Shortcuts
                    }
                }
                gap("account-gap")
                item(key = "server", contentType = ROW) {
                    SettingRow(
                        icon = R.drawable.ic_dns,
                        headline = stringResource(R.string.settings_server),
                        supporting = server,
                        index = 0,
                        count = 2,
                        enabled = !signingOut,
                        onClick = { dialog = SettingsDialog.ChangeServer },
                    )
                }
                item(key = "sign-out", contentType = ROW) {
                    SettingRow(
                        icon = R.drawable.ic_logout,
                        headline = stringResource(if (signingOut) R.string.signing_out else R.string.sign_out),
                        index = 1,
                        count = 2,
                        enabled = !signingOut,
                        onClick = { dialog = SettingsDialog.SignOut },
                    )
                }
            }
        }
    }
    when (dialog) {
        SettingsDialog.Shortcuts -> KeyboardShortcutsDialog(onDismiss = { dialog = null })
        SettingsDialog.SignOut -> SignOutDialog(R.string.sign_out_title, R.string.sign_out_text, onDismiss = { dialog = null }) {
            dialog = null
            actions.onSignOut()
        }
        SettingsDialog.ChangeServer -> SignOutDialog(R.string.change_server_title, R.string.change_server_text, onDismiss = { dialog = null }) {
            dialog = null
            actions.onSignOut()
        }
        null -> Unit
    }
}

/**
 * The notification switch, and below it what stands in its way: blocked
 * notifications lead to system settings, a missing push app to where one can
 * be found, and a failure says what went wrong.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun LazyListScope.notificationRows(state: NotificationState, actions: SettingsActions) {
    val status = state.status
    val count = if (status == NotificationStatus.Off || status == NotificationStatus.On) 1 else 2
    item(key = "notifications", contentType = SWITCH) {
        val on = status == NotificationStatus.On
        val busyText = stringResource(R.string.notifications_updating)
        val enabled = !state.busy && status != NotificationStatus.Blocked
        // A switch row, untinted when on, as in system settings.
        val haptics = LocalHapticFeedback.current
        SegmentedListItem(
            onClick = {
                haptics.toggled(!on)
                actions.onNotificationsChange(!on)
            },
            shapes = ListItemDefaults.segmentedShapes(0, count),
            enabled = enabled,
            modifier = Modifier.semantics {
                role = Role.Switch
                toggleableState = ToggleableState(on)
                if (state.busy) stateDescription = busyText
            },
            leadingContent = { LeadingIcon(R.drawable.ic_notifications) },
            supportingContent = { Text(stringResource(R.string.notifications_hint)) },
            trailingContent = { Switch(checked = on, onCheckedChange = null, enabled = enabled) },
        ) {
            Text(stringResource(R.string.notifications_switch))
        }
    }
    when (status) {
        NotificationStatus.Blocked -> item(key = "notifications-note", contentType = ROW) {
            SettingRow(
                icon = R.drawable.ic_open_in_new,
                headline = stringResource(R.string.notifications_open_settings),
                supporting = stringResource(R.string.notifications_blocked),
                index = 1,
                count = 2,
                onClick = actions.onOpenNotificationSettings,
                live = true,
            )
        }
        NotificationStatus.NoPushService -> item(key = "notifications-note", contentType = ROW) {
            SettingRow(
                icon = R.drawable.ic_open_in_new,
                headline = stringResource(R.string.notifications_find_app),
                supporting = stringResource(R.string.notifications_no_push_app),
                index = 1,
                count = 2,
                onClick = actions.onFindPushApp,
                live = true,
            )
        }
        is NotificationStatus.Failed -> item(key = "notifications-note", contentType = ROW) {
            SettingRow(
                icon = R.drawable.ic_error,
                headline = status.message,
                index = 1,
                count = 2,
                error = true,
                live = true,
            )
        }
        NotificationStatus.Off, NotificationStatus.On -> Unit
    }
}

private fun LazyListScope.gap(key: String) = item(key = key, contentType = GAP) { Spacer(Modifier.height(12.dp)) }

@Composable
private fun LinkRow(icon: Int, headline: Int, supporting: Int, index: Int, count: Int, onClick: () -> Unit) =
    SettingRow(icon, stringResource(headline), supporting = stringResource(supporting), index = index, count = count, onClick = onClick)

/** A row of a group, with an icon and its text, which does [onClick] when it has one. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SettingRow(
    icon: Int,
    headline: String,
    index: Int,
    count: Int,
    supporting: String? = null,
    enabled: Boolean = true,
    error: Boolean = false,
    live: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val modifier = if (live) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier
    val leading: @Composable () -> Unit = { LeadingIcon(icon, error) }
    val supportingText: (@Composable () -> Unit)? = supporting?.let { { Text(it) } }
    val shapes = ListItemDefaults.segmentedShapes(index, count)
    if (onClick == null) {
        SegmentedListItem(shapes = shapes, modifier = modifier, leadingContent = leading, supportingContent = supportingText) {
            Text(headline, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        }
    } else {
        SegmentedListItem(
            onClick = onClick,
            shapes = shapes,
            modifier = modifier,
            enabled = enabled,
            leadingContent = leading,
            supportingContent = supportingText,
        ) {
            Text(headline)
        }
    }
}

/** A row's icon in a tonal circle, or an error's in the error colors. */
@Composable
private fun LeadingIcon(icon: Int, error: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color = if (error) colors.errorContainer else colors.secondaryContainer,
        contentColor = if (error) colors.onErrorContainer else colors.onSecondaryContainer,
        modifier = Modifier.size(40.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun Unreachable(server: String) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(painterResource(R.drawable.ic_warning), contentDescription = null)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.settings_unreachable_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.settings_unreachable, server), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun SignOutDialog(title: Int, text: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(text)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.sign_out)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private const val ROW = "row"
private const val SWITCH = "switch"
private const val GAP = "gap"
