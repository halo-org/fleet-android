package org.halo.fleet.ui.actions

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CheckableDropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.sync.Inbox
import org.halo.fleet.ui.GroupedMenu
import org.halo.fleet.ui.MenuGroup
import org.halo.fleet.ui.MenuItem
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
 * The top app bar's way into the agent's actions: a menu anchored to the
 * button. [enabled] is false while an inbox or pin write runs. Choosing an
 * item closes the menu before acting, and closing it in any way returns
 * keyboard focus to the button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatusMenuButton(menu: StatusMenu, enabled: Boolean, onAction: (MenuAction) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val tooltip = when {
        menu.until != null -> stringResource(R.string.inbox_until, snoozeTime(menu.until))
        menu.inbox != null -> stringResource(R.string.change_status)
        else -> stringResource(R.string.agent_actions)
    }
    val buttonFocus = remember { FocusRequester() }
    var refocus by remember { mutableStateOf(false) }
    if (refocus) {
        LaunchedEffect(Unit) {
            withFrameNanos {}
            runCatching { buttonFocus.requestFocus() }
            refocus = false
        }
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
        StatusMenuPopup(
            menu = menu,
            expanded = open && enabled,
            focusFirst = byKeyboard,
            onDismiss = {
                open = false
                refocus = true
            },
            onAction = onAction,
        )
    }
}

/**
 * The status menu, anchored to the layout around it: below it, or above
 * it where there is no room. Choosing an item calls [onDismiss] and then
 * [onAction]. Opened from a keyboard, [focusFirst] gives the first item
 * focus.
 */
@Composable
fun StatusMenuPopup(menu: StatusMenu, expanded: Boolean, focusFirst: Boolean, onDismiss: () -> Unit, onAction: (MenuAction) -> Unit) {
    GroupedMenu(expanded = expanded, onDismissRequest = onDismiss) {
        MenuContent(menu, focusFirst = focusFirst, onClose = onDismiss) { action ->
            onDismiss()
            onAction(action)
        }
    }
}

private enum class MenuPage { Main, Snooze }

/** The item that turns the menu to the snooze choices. */
private object OpenSnooze

/** The item that turns the menu back from the snooze choices. */
private object CloseSnooze

/**
 * The menu's items in rounded groups: renaming and pinning, what the agent
 * does next (the inbox moves, **Snooze** and stopping background work),
 * switching between chat and Trace, and deleting. Groups that have nothing
 * to show are left out. A snoozed agent's wake time heads the group that
 * wakes it. **Snooze** turns the menu in place to its choices, with a way
 * back at the top.
 *
 * Opened from a keyboard, [focusFirst] gives the first item focus. Arrow keys
 * move between items, Right and Left go into and back out of the snooze
 * choices, Home and End go to the first and last item, and Tab closes the
 * menu through [onClose], as does the focused item going away.
 */
@Composable
internal fun MenuContent(menu: StatusMenu, focusFirst: Boolean, onClose: () -> Unit, onChoose: (MenuAction) -> Unit) {
    var chosenPage by remember { mutableStateOf(MenuPage.Main) }
    val page = if (menu.snooze) chosenPage else MenuPage.Main
    val pages = remember(menu) { mapOf(MenuPage.Main to mainGroups(menu), MenuPage.Snooze to SNOOZE_GROUPS) }
    val keys = pages.getValue(page).flatten().map { it.key }
    val focus = remember { (MenuAction.entries + OpenSnooze + CloseSnooze).associateWith { FocusRequester() } }
    fun focus(key: Any) = runCatching { focus.getValue(key).requestFocus() }
    // The focused item stays known when it goes, which closes the menu.
    var focused by remember { mutableStateOf<Any?>(null) }
    // Where focus goes once a turned page shows.
    var focusAfterTurn by remember { mutableStateOf<Any?>(null) }
    val shown by rememberUpdatedState(keys)
    LaunchedEffect(Unit) {
        if (!focusFirst) return@LaunchedEffect
        // The menu's window takes focus as it opens, then gives it to the first item.
        withFrameNanos {}
        keys.firstOrNull()?.let(::focus)
    }
    // Before focus moves on to another item.
    if (focused?.let { it !in keys } == true) {
        SideEffect {
            focused = null
            onClose()
        }
    }
    focusAfterTurn?.let { target ->
        LaunchedEffect(target) {
            withFrameNanos {}
            focus(target)
            focusAfterTurn = null
        }
    }
    fun turn(to: MenuPage) {
        if (focused != null) focusAfterTurn = if (to == MenuPage.Snooze) MenuAction.SnoozeHour else OpenSnooze
        focused = null
        chosenPage = to
    }
    val forward = if (LocalLayoutDirection.current == LayoutDirection.Ltr) Key.DirectionRight else Key.DirectionLeft
    val backward = if (forward == Key.DirectionRight) Key.DirectionLeft else Key.DirectionRight
    val motion = MaterialTheme.motionScheme
    val density = LocalDensity.current
    // The menu keeps its widest width, so that turning pages does not narrow it under the finger.
    var widest by remember { mutableIntStateOf(0) }
    AnimatedContent(
        targetState = page,
        modifier = Modifier
            .widthIn(min = with(density) { widest.toDp() })
            .onSizeChanged { widest = maxOf(widest, it.width) }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when {
                    event.key == Key.Tab -> onClose()
                    event.key == Key.MoveHome -> keys.firstOrNull()?.let(::focus)
                    event.key == Key.MoveEnd -> keys.lastOrNull()?.let(::focus)
                    event.key == forward && focused == OpenSnooze -> turn(MenuPage.Snooze)
                    event.key == backward && page == MenuPage.Snooze -> turn(MenuPage.Main)
                    else -> return@onPreviewKeyEvent false
                }
                true
            },
        transitionSpec = {
            val sign = if (targetState == MenuPage.Snooze) 1 else -1
            val ltr = if (forward == Key.DirectionRight) 1 else -1
            val enter = fadeIn(motion.fastEffectsSpec()) + slideInHorizontally(motion.fastSpatialSpec()) { sign * ltr * it / SLIDE_FRACTION }
            val exit = fadeOut(motion.fastEffectsSpec()) + slideOutHorizontally(motion.fastSpatialSpec()) { -sign * ltr * it / SLIDE_FRACTION }
            (enter togetherWith exit).using(SizeTransform { _, _ -> motion.fastSpatialSpec() })
        },
        label = "status menu page",
    ) { shownPage ->
        val groups = pages.getValue(shownPage)
        val until = menu.until?.takeIf { shownPage == MenuPage.Main }
        val labelled = groups.indexOfFirst { group -> group.any { it.key == MenuAction.Restore } }.coerceAtLeast(0)
        Column {
            groups.forEachIndexed { index, items ->
                MenuGroup(index, groups.size) {
                    if (until != null && index == labelled) {
                        MenuDefaults.DropdownMenuGroupLabel(padding = GROUP_LABEL_PADDING) {
                            Text(stringResource(R.string.inbox_until, snoozeTime(until)), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    items.forEachIndexed { position, item ->
                        MenuItem(
                            item,
                            position,
                            items.size,
                            pinned = menu.pinned,
                            modifier = Modifier
                                .focusRequester(focus.getValue(item.key))
                                .onFocusChanged {
                                    if (it.isFocused) {
                                        focused = item.key
                                    } else if (focused == item.key && item.key in shown) {
                                        focused = null
                                    }
                                },
                        ) {
                            when (val key = item.key) {
                                OpenSnooze -> turn(MenuPage.Snooze)
                                CloseSnooze -> turn(MenuPage.Main)
                                is MenuAction -> onChoose(key)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** [item], at [index] of the [count] in its group. **Pin** is checked while the agent is [pinned]. */
@Composable
private fun MenuItem(item: Item, index: Int, count: Int, pinned: Boolean, modifier: Modifier, onClick: () -> Unit) {
    if (item.key == MenuAction.Pin) {
        CheckableDropdownMenuItem(
            checked = pinned,
            onCheckedChange = { onClick() },
            text = { Text(stringResource(item.label)) },
            shapes = MenuDefaults.itemShape(index, count),
            leadingIcon = { Icon(painterResource(item.icon), contentDescription = null) },
            checkedLeadingIcon = { Icon(painterResource(R.drawable.ic_push_pin_filled), contentDescription = null) },
            modifier = modifier,
        )
        return
    }
    MenuItem(
        text = stringResource(item.label),
        onClick = onClick,
        index = index,
        count = count,
        icon = item.icon,
        iconDescription = if (item.key == CloseSnooze) stringResource(R.string.navigate_back) else null,
        trailingIcon = if (item.key == OpenSnooze) R.drawable.ic_chevron_right else null,
        color = when {
            item.danger -> MaterialTheme.colorScheme.error
            item.quiet -> MaterialTheme.colorScheme.onSurfaceVariant
            else -> Color.Unspecified
        },
        modifier = modifier,
    )
}

private fun mainGroups(menu: StatusMenu): List<List<Item>> = listOf(
    listOfNotNull(
        Item(MenuAction.Rename, R.string.action_rename, R.drawable.ic_edit).takeIf { menu.rename },
        Item(MenuAction.Pin, R.string.action_pin, R.drawable.ic_push_pin).takeIf { menu.pin },
    ),
    listOfNotNull(
        Item(
            MenuAction.Restore,
            if (menu.inbox == Inbox.SNOOZED) R.string.action_wake_now else R.string.action_restore,
            if (menu.inbox == Inbox.SNOOZED) R.drawable.ic_notifications else R.drawable.ic_move_to_inbox,
        ).takeIf { menu.restore },
        Item(MenuAction.Settle, R.string.action_settle, R.drawable.ic_archive).takeIf { menu.settle },
        Item(OpenSnooze, R.string.action_snooze, R.drawable.ic_snooze).takeIf { menu.snooze },
        Item(MenuAction.StopBackground, R.string.action_stop_background, R.drawable.ic_stop).takeIf { menu.stopBackground },
    ),
    when (menu.trace) {
        false -> listOf(Item(MenuAction.ShowTrace, R.string.action_show_trace, R.drawable.ic_timeline, quiet = true))
        true -> listOf(Item(MenuAction.ShowChat, R.string.action_show_chat, R.drawable.ic_chat, quiet = true))
        null -> emptyList()
    },
    listOfNotNull(Item(MenuAction.Delete, R.string.action_delete, R.drawable.ic_delete, danger = true).takeIf { menu.delete }),
).filter { it.isNotEmpty() }

private val SNOOZE_GROUPS = listOf(
    listOf(Item(CloseSnooze, R.string.action_snooze, R.drawable.ic_arrow_back)),
    listOf(
        Item(MenuAction.SnoozeHour, R.string.snooze_hour, R.drawable.ic_snooze),
        Item(MenuAction.SnoozeThreeHours, R.string.snooze_three_hours, R.drawable.ic_schedule),
        Item(MenuAction.SnoozeTomorrow, R.string.snooze_tomorrow, R.drawable.ic_wb_sunny),
        Item(MenuAction.SnoozeChoose, R.string.snooze_choose, R.drawable.ic_calendar),
    ),
)

/** A menu item: a [MenuAction] to choose, or a way between pages. */
private class Item(val key: Any, val label: Int, val icon: Int, val danger: Boolean = false, val quiet: Boolean = false)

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

private const val SLIDE_FRACTION = 4

/** Lines the label up with the items' text. */
private val GROUP_LABEL_PADDING = PaddingValues(horizontal = 16.dp)
