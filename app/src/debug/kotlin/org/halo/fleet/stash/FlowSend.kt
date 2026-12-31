package org.halo.fleet.stash

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.PopupProperties
import org.halo.fleet.R
import org.halo.fleet.ui.composer.AboveButton
import org.halo.fleet.ui.composer.Delivery
import org.halo.fleet.ui.composer.DeliveryMenu
import org.halo.fleet.ui.composer.MENU_GAP
import org.halo.fleet.ui.menuItemShapes
import org.halo.fleet.ui.onSecondaryClick
import org.halo.fleet.ui.opensContextMenu

private enum class Choice(val title: String, val detail: String, val icon: Int, val delivery: Delivery?) {
    Steer("Steer", "Join the current turn", R.drawable.ic_arrow_upward, Delivery.Steer),
    Queue("Queue", "Send after this turn", R.drawable.ic_schedule, Delivery.Queue),
    Now("Send", "Start a turn", R.drawable.ic_arrow_upward, Delivery.Steer),
    Stash("Stash", "Keep for later", R.drawable.ic_bookmark, null),
}

/** SendButton's press, slide and release interaction. Stash is not a wire Delivery mode. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun FlowSend(flow: StashFlow, menu: DeliveryMenu) {
    val choices = if (flow.sample.busy) listOf(Choice.Steer, Choice.Queue, Choice.Stash) else listOf(Choice.Now, Choice.Stash)
    val gap = with(LocalDensity.current) { MENU_GAP.roundToPx() }
    val position = remember(gap) { AboveButton(gap) }
    val haptic = LocalHapticFeedback.current
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val bounds = remember { mutableMapOf<Choice, Rect>() }
    var highlighted by remember { mutableStateOf<Choice?>(null) }
    DisposableEffect(menu) { onDispose { menu.close() } }
    LaunchedEffect(menu.open) {
        if (!menu.open) {
            highlighted = null
            bounds.clear()
        }
    }
    fun choose(choice: Choice) {
        menu.close()
        flow.submit(choice.delivery)
    }
    BackHandler(menu.open, menu::close)
    Box {
        Box(Modifier.size(48.dp).onGloballyPositioned { coordinates = it }
            .onSecondaryClick { menu.open() }
            .pointerInput(flow) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (!menu.held) continue
                        val change = event.changes.firstOrNull() ?: continue
                        val screen = coordinates?.localToScreen(change.position) ?: continue
                        // A tall menu can overlap Send in landscape. Lifting on the button
                        // must leave the menu open, never select the item drawn over it.
                        val onButton = Rect(Offset.Zero, size.toSize()).contains(change.position)
                        val option = if (onButton) null else bounds.entries.firstOrNull { it.value.contains(screen) }?.key
                        if (event.type == PointerEventType.Move) {
                            if (option != null && highlighted != option) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            highlighted = option
                        } else if (event.type == PointerEventType.Release) {
                            menu.held = false
                            highlighted = null
                            if (option != null) choose(option) else if (!onButton) menu.close()
                        }
                    }
                }
            }.clip(CircleShape).background(MaterialTheme.colorScheme.primary)
            .combinedClickable(role = Role.Button, onLongClickLabel = "Delivery options",
                onLongClick = { menu.held = true; menu.open() }, onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    flow.submit(Delivery.Steer)
                })
            .onKeyEvent { event ->
                opensContextMenu(event).also { if (it) menu.open(byKeyboard = true) }
            }.semantics {
                contentDescription = if (flow.sample.busy) "Send now. Hold for steer, queue or stash." else "Send now. Hold for send or stash."
                customActions = choices.map { choice -> CustomAccessibilityAction(choice.title) { choose(choice); true } }
            }, contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_arrow_upward), null, tint = MaterialTheme.colorScheme.onPrimary)
        }
        DropdownMenuPopup(expanded = menu.open, onDismissRequest = menu::close, popupPositionProvider = position,
            properties = PopupProperties(focusable = menu.byKeyboard)) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                choices.forEachIndexed { index, option ->
                    DropdownMenuItem(
                        onClick = { choose(option) },
                        shape = menuItemShapes(index, choices.size).shape,
                        text = { Text(option.title) }, supportingText = { Text(option.detail) },
                        leadingIcon = { Icon(painterResource(option.icon), null) },
                        colors = if (option == highlighted) MenuDefaults.itemColors().copy(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                        else MenuDefaults.itemColors(),
                        modifier = Modifier.onGloballyPositioned { bounds[option] = Rect(it.localToScreen(Offset.Zero), it.size.toSize()) },
                    )
                }
            }
        }
    }
}
