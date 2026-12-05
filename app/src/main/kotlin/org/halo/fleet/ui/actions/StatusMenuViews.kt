package org.halo.fleet.ui.actions

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.halo.fleet.R
import org.halo.fleet.sync.Inbox
import org.halo.fleet.ui.agents.LocalClock
import java.time.Instant
import java.time.format.DateTimeFormatter

/** A choice in the status menu. */
enum class MenuAction {
    Rename,
    Pin,
    Restore,
    Settle,
    SnoozeHour,
    SnoozeThreeHours,
    SnoozeTomorrow,
    SnoozeChoose,
    StopBackground,
    ShowTrace,
    ShowChat,
    Delete,
}

/**
 * The agent's state under its title: “Working”, when a snoozed agent wakes,
 * and whether it is pinned. Nothing while its place in the list is unknown.
 */
@Composable
fun StatusLine(menu: StatusMenu, modifier: Modifier = Modifier) {
    val inbox = menu.inbox ?: return
    val label = stringResource(inboxLabel(inbox))
    val until = menu.until?.let { snoozeTime(it) }
    val state = if (until != null) stringResource(R.string.inbox_status_until, label, until) else label
    val description = if (menu.pinned) stringResource(R.string.inbox_status_pinned, state) else state
    Row(
        modifier.clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(state, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (menu.pinned) Icon(painterResource(R.drawable.ic_push_pin), contentDescription = null, modifier = Modifier.size(16.dp))
    }
}

/**
 * The top app bar's way into the agent's actions: a sheet on phones and a
 * menu below the button on larger windows. [enabled] is false while an
 * inbox or pin write runs. Choosing an item closes it before acting.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun StatusMenuButton(menu: StatusMenu, title: String, enabled: Boolean, onAction: (MenuAction) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val tooltip = when {
        menu.until != null -> stringResource(R.string.inbox_until, snoozeTime(menu.until))
        menu.inbox != null -> stringResource(R.string.change_status)
        else -> stringResource(R.string.agent_actions)
    }
    // Closing the menu, however it closes, returns keyboard focus to its button.
    val buttonFocus = remember { FocusRequester() }
    var refocus by remember { mutableStateOf(false) }
    if (refocus) {
        LaunchedEffect(Unit) {
            withFrameNanos {}
            runCatching { buttonFocus.requestFocus() }
            refocus = false
        }
    }
    val close = {
        open = false
        refocus = true
    }
    // Opened from a keyboard, the menu starts on its first item.
    val inputMode = LocalInputModeManager.current
    var byKeyboard by remember { mutableStateOf(false) }
    Box {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
            tooltip = { PlainTooltip { Text(tooltip) } },
            state = rememberTooltipState(),
        ) {
            val state = stringResource(if (open) R.string.row_expanded else R.string.row_collapsed)
            IconButton(
                onClick = {
                    byKeyboard = inputMode.inputMode == InputMode.Keyboard
                    open = true
                },
                enabled = enabled,
                modifier = Modifier.focusRequester(buttonFocus).semantics { stateDescription = state },
            ) {
                Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.agent_actions))
            }
        }
        val width = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
        if (width >= WIDE) {
            DropdownMenuPopup(expanded = open && enabled, onDismissRequest = close) {
                MenuGroups(menu, inSheet = false, focusFirst = byKeyboard, onClose = close) { action ->
                    close()
                    onAction(action)
                }
            }
        } else if (open && enabled) {
            StatusMenuSheet(menu, title, onDismiss = close, onAction = onAction, focusFirst = byKeyboard)
        }
    }
}

/** The status menu as a sheet, for a phone's top app bar or a long-press in the agent list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatusMenuSheet(menu: StatusMenu, title: String, onDismiss: () -> Unit, onAction: (MenuAction) -> Unit, focusFirst: Boolean = false) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            SheetHeading(menu, title)
            MenuGroups(menu, inSheet = true, focusFirst = focusFirst, onClose = { scope.launch { sheet.hide() }.invokeOnCompletion { onDismiss() } }) { action ->
                // The sheet slides away first, so a dialog the action opens does not overlap it.
                scope.launch { sheet.hide() }.invokeOnCompletion {
                    onDismiss()
                    onAction(action)
                }
            }
        }
    }
}

@Composable
private fun SheetHeading(menu: StatusMenu, title: String) {
    Column(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        CompositionLocalProvider(
            LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant,
            LocalTextStyle provides MaterialTheme.typography.bodyMedium,
        ) { StatusLine(menu) }
    }
}

/**
 * The menu's items in groups: renaming and pinning, the inbox moves, the
 * snooze choices, stopping background work, switching between chat and
 * Trace, and deleting. Groups that have
 * nothing to show are left out, so no separator stands alone.
 *
 * Opened from a keyboard, [focusFirst] gives the first item focus. Arrow keys move
 * between items, Home and End go to the first and last, and Tab closes the
 * menu through [onClose], as does the focused item going away.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MenuGroups(menu: StatusMenu, inSheet: Boolean, focusFirst: Boolean, onClose: () -> Unit, onChoose: (MenuAction) -> Unit) {
    val snoozedNote = menu.until?.let { stringResource(R.string.inbox_until, snoozeTime(it)) }
    val groups = buildList {
        add(
            listOfNotNull(
                Item(MenuAction.Rename, R.string.action_rename, R.drawable.ic_edit).takeIf { menu.rename },
                (if (menu.pinned) Item(MenuAction.Pin, R.string.action_unpin, R.drawable.ic_keep_off) else Item(MenuAction.Pin, R.string.action_pin, R.drawable.ic_push_pin))
                    .takeIf { menu.pin },
            ),
        )
        add(
            listOfNotNull(
                Item(
                    MenuAction.Restore,
                    if (menu.inbox == Inbox.SNOOZED) R.string.action_wake_now else R.string.action_restore,
                    if (menu.inbox == Inbox.SNOOZED) R.drawable.ic_notifications else R.drawable.ic_move_to_inbox,
                ).takeIf { menu.restore },
                Item(MenuAction.Settle, R.string.action_settle, R.drawable.ic_archive).takeIf { menu.settle },
            ),
        )
        if (menu.snooze) {
            add(
                listOf(
                    Item(MenuAction.SnoozeHour, R.string.snooze_hour, R.drawable.ic_snooze),
                    Item(MenuAction.SnoozeThreeHours, R.string.snooze_three_hours, R.drawable.ic_schedule),
                    Item(MenuAction.SnoozeTomorrow, R.string.snooze_tomorrow, R.drawable.ic_wb_sunny),
                    Item(MenuAction.SnoozeChoose, R.string.snooze_choose, R.drawable.ic_calendar),
                ),
            )
        }
        add(listOfNotNull(Item(MenuAction.StopBackground, R.string.action_stop_background, R.drawable.ic_stop).takeIf { menu.stopBackground }))
        when (menu.trace) {
            false -> add(listOf(Item(MenuAction.ShowTrace, R.string.action_show_trace, R.drawable.ic_timeline, quiet = true)))
            true -> add(listOf(Item(MenuAction.ShowChat, R.string.action_show_chat, R.drawable.ic_chat, quiet = true)))
            null -> {}
        }
        add(listOfNotNull(Item(MenuAction.Delete, R.string.action_delete, R.drawable.ic_delete, danger = true).takeIf { menu.delete }))
    }.filter { it.isNotEmpty() }
    val actions = groups.flatten().map { it.action }
    val focus = remember { MenuAction.entries.associateWith { FocusRequester() } }
    // The focused item stays known when it goes, which closes the menu.
    var focused by remember { mutableStateOf<MenuAction?>(null) }
    val shown by rememberUpdatedState(actions)
    LaunchedEffect(Unit) {
        if (!focusFirst) return@LaunchedEffect
        // The menu's window takes focus as it opens, then gives it to the first item.
        withFrameNanos {}
        actions.firstOrNull()?.let { runCatching { focus.getValue(it).requestFocus() } }
    }
    LaunchedEffect(actions) {
        if (focused != null && focused !in actions) onClose()
    }
    Column(
        Modifier.onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val target = when (event.key) {
                Key.MoveHome -> actions.firstOrNull()
                Key.MoveEnd -> actions.lastOrNull()
                Key.Tab -> {
                    onClose()
                    return@onPreviewKeyEvent true
                }
                else -> return@onPreviewKeyEvent false
            }
            target?.let { runCatching { focus.getValue(it).requestFocus() } }
            true
        },
    ) {
        if (!inSheet && snoozedNote != null) {
            Text(
                snoozedNote,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        groups.forEachIndexed { index, items ->
            if (index > 0) Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            DropdownMenuGroup(
                shapes = MenuDefaults.groupShape(index, groups.size),
                containerColor = if (inSheet) MaterialTheme.colorScheme.surfaceContainerHigh else MenuDefaults.groupStandardContainerColor,
                shadowElevation = if (inSheet) 0.dp else MenuDefaults.ShadowElevation,
            ) {
                if (items.first().action == MenuAction.SnoozeHour) {
                    MenuDefaults.DropdownMenuGroupLabel { Text(stringResource(R.string.action_snooze)) }
                }
                items.forEachIndexed { position, item ->
                    val color = when {
                        item.danger -> MaterialTheme.colorScheme.error
                        item.quiet -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> Color.Unspecified
                    }
                    DropdownMenuItem(
                        onClick = { onChoose(item.action) },
                        text = { Text(stringResource(item.label)) },
                        shape = MenuDefaults.itemShape(position, items.size).shape,
                        leadingIcon = { Icon(painterResource(item.icon), contentDescription = null) },
                        colors = MenuDefaults.itemColors(textColor = color, leadingIconColor = color),
                        modifier = Modifier
                            .focusRequester(focus.getValue(item.action))
                            .onFocusChanged {
                                if (it.isFocused) {
                                    focused = item.action
                                } else if (focused == item.action && item.action in shown) {
                                    focused = null
                                }
                            },
                    )
                }
            }
        }
    }
}

private class Item(val action: MenuAction, val label: Int, val icon: Int, val danger: Boolean = false, val quiet: Boolean = false)

fun inboxLabel(inbox: String): Int = when (inbox) {
    Inbox.BUSY -> R.string.section_working
    Inbox.SNOOZED -> R.string.section_snoozed
    Inbox.SETTLED -> R.string.section_settled
    else -> R.string.section_ready
}

/** When a snoozed agent wakes, with its day, as “5 Dec, 09:00”. */
@Composable
fun snoozeTime(until: Long): String {
    val clock = LocalClock.current
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val is24Hour = DateFormat.is24HourFormat(context)
    return remember(until, clock.zone, locale, is24Hour) {
        val pattern = DateFormat.getBestDateTimePattern(locale, "MMMd" + if (is24Hour) "Hm" else "hm")
        DateTimeFormatter.ofPattern(pattern, locale).format(Instant.ofEpochMilli(until).atZone(clock.zone))
    }
}

private val WIDE = 600.dp
