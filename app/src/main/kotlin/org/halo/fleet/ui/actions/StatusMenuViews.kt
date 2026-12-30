package org.halo.fleet.ui.actions

import android.text.format.DateFormat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import org.halo.fleet.R
import org.halo.fleet.sync.Inbox
import org.halo.fleet.ui.AnchoredMenuPosition
import org.halo.fleet.ui.GroupedMenu
import org.halo.fleet.ui.LocalMenuPosition
import org.halo.fleet.ui.MenuGroup
import org.halo.fleet.ui.MenuItem
import org.halo.fleet.ui.MenuItemPadding
import org.halo.fleet.ui.MenuItemSpacing
import org.halo.fleet.ui.menuItemShapes
import org.halo.fleet.ui.menuShadowRoom
import org.halo.fleet.ui.overMenuShadowRoom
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
    SearchMessages,
    ShowTrace,
    ShowChat,
    ShowSubagents,
    Delete,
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
            onAction = { action ->
                if (action == MenuAction.SearchMessages) refocus = false
                onAction(action)
            },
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
    var turns by remember { mutableIntStateOf(0) }
    // The page turned away from, which leaves as the new one comes in.
    var previous by remember { mutableStateOf<MenuPage?>(null) }
    fun turn(to: MenuPage) {
        if (focused != null) focusAfterTurn = if (to == MenuPage.Snooze) MenuAction.SnoozeHour else OpenSnooze
        focused = null
        previous = page
        chosenPage = to
        turns++
    }
    val forward = if (LocalLayoutDirection.current == LayoutDirection.Ltr) Key.DirectionRight else Key.DirectionLeft
    val backward = if (forward == Key.DirectionRight) Key.DirectionLeft else Key.DirectionRight
    // Each turn moves along a shared horizontal axis, as going into and back out of a level does: the old page slides
    // toward one side as it fades out, then the new one slides in from the other as it fades in. The window keeps its
    // size, and a page is all but faded by the time it reaches its edge.
    val turnSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val progress = remember(turns) { Animatable(if (turns == 0) 1f else 0f) }
    LaunchedEffect(progress) {
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) progress.snapTo(1f) else progress.animateTo(1f, turnSpec)
    }
    // Into Snooze the pages move toward the start, the new one coming from the end; back out of it, the other way.
    val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val shift = with(LocalDensity.current) { TURN_SHIFT.toPx() } * (if (page == MenuPage.Snooze) 1 else -1) * (if (ltr) 1 else -1)
    val menuPosition = LocalMenuPosition.current
    val placement = remember(page, previous, progress, shift, menuPosition) { PagePlacement(page, previous, progress, shift, menuPosition) }
    Layout(
        content = {
            pages.keys.filter { it == MenuPage.Main || menu.snooze }.forEach { eachPage ->
                key(eachPage) {
                    val groups = pages.getValue(eachPage)
                    val until = menu.until?.takeIf { eachPage == MenuPage.Main }
                    val labelled = groups.indexOfFirst { group -> group.any { it.key == MenuAction.Restore } }.coerceAtLeast(0)
                    // The page not shown is measured but not placed: it takes no touches or focus, and it is hidden from accessibility.
                    Column(Modifier.layoutId(eachPage).menuShadowRoom().then(if (eachPage == page) Modifier else Modifier.clearAndSetSemantics {})) {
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
        },
        // Each page fades in a layer of its own, which keeps its groups' shadows.
        modifier = Modifier
            .overMenuShadowRoom()
            .pointerInput(placement) {
                // A touch beside a shorter page is outside the menu, as it looks.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (!placement.bounds.contains(down.position.round())) {
                        down.consume()
                        onClose()
                    }
                }
            }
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
        measurePolicy = placement,
    )
}

/**
 * Lays out the menu's pages as large as the largest, so that turning a page
 * changes neither the size nor the place of the menu's window, and shows
 * only [page], moved and faded by [progress], against the edge [position] keeps: its top,
 * or its bottom when the menu opened above its anchor.
 */
private class PagePlacement(
    private val page: MenuPage,
    private val previous: MenuPage?,
    private val progress: Animatable<Float, AnimationVector1D>,
    /** How far, in pixels and to which side, the new page comes from and the old one goes the other way. */
    private val shift: Float,
    private val position: AnchoredMenuPosition?,
) : MeasurePolicy {

    /** Where the shown page is, as last placed. */
    var bounds = IntRect.Zero
        private set

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val width = if (constraints.hasFixedWidth) {
            constraints.maxWidth
        } else {
            measurables.maxOf { it.maxIntrinsicWidth(constraints.maxHeight) }.coerceIn(constraints.minWidth, constraints.maxWidth)
        }
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = width, maxWidth = width, minHeight = 0)) }
        val height = placeables.maxOf { it.height }.coerceIn(constraints.minHeight, constraints.maxHeight)
        return layout(width, height) {
            fun top(placeable: Placeable) = if (position?.opensAbove == true) height - placeable.height else 0
            val shown = placeables[measurables.indexOfFirst { it.layoutId == page }.coerceAtLeast(0)]
            val leaving = previous?.takeIf { it != page }?.let { left -> placeables.getOrNull(measurables.indexOfFirst { it.layoutId == left }) }
            // Read here so that the old page, invisible by then, is no longer placed to take taps once the turn ends.
            if (leaving != null && progress.value < 1f) {
                // The old page goes over the first part of the turn.
                leaving.placeWithLayer(0, top(leaving)) {
                    alpha = (1f - progress.value / LEAVE_SHARE).coerceIn(0f, 1f)
                    translationX = -shift * progress.value
                }
            }
            val y = top(shown)
            bounds = IntRect(0, y, width, y + shown.height)
            shown.placeWithLayer(0, y) {
                alpha = ((progress.value - ARRIVE_DELAY) / (1f - ARRIVE_DELAY)).coerceIn(0f, 1f)
                translationX = shift * (1f - progress.value)
            }
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) =
        measurables.maxOf { it.minIntrinsicWidth(height) }

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) =
        measurables.maxOf { it.maxIntrinsicWidth(height) }

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) =
        measurables.maxOf { it.minIntrinsicHeight(width) }

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) =
        measurables.maxOf { it.maxIntrinsicHeight(width) }
}

/** [item], at [index] of the [count] in its group. */
@Composable
private fun MenuItem(item: Item, index: Int, count: Int, modifier: Modifier, onClick: () -> Unit) {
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
        // An action to take rather than a state to read, so nothing in the menu is highlighted.
        (if (menu.pinned) Item(MenuAction.Pin, R.string.action_unpin, R.drawable.ic_keep_off) else Item(MenuAction.Pin, R.string.action_pin, R.drawable.ic_push_pin))
            .takeIf { menu.pin },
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
    listOfNotNull(
        Item(MenuAction.SearchMessages, R.string.message_search, R.drawable.ic_search, quiet = true).takeIf { menu.searchMessages },
        when (menu.trace) {
            false -> Item(MenuAction.ShowTrace, R.string.action_show_trace, R.drawable.ic_timeline, quiet = true)
            true -> Item(MenuAction.ShowChat, R.string.action_show_chat, R.drawable.ic_chat, quiet = true)
            null -> null
        },
        Item(MenuAction.ShowSubagents, R.string.subagents, R.drawable.ic_account_tree, quiet = true).takeIf { menu.subagents },
    ),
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


/** How far a turned page moves, as Material's shared axis has it. */
private val TURN_SHIFT = 30.dp

/**
 * The share of a turn over which the old page fades out. The new page fades in over the rest, so the two never
 * show through each other.
 */
private const val LEAVE_SHARE = 0.3f
private const val ARRIVE_DELAY = LEAVE_SHARE

/** Lines the label up with the items' text. */
private val GROUP_LABEL_PADDING = PaddingValues(horizontal = 16.dp)
