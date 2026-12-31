package org.halo.fleet.ui.composer

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.DropdownMenuPopupPositionProvider
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.PopupProperties
import org.halo.fleet.R
import org.halo.fleet.ui.menuItemShapes
import org.halo.fleet.ui.onSecondaryClick
import org.halo.fleet.ui.opensContextMenu

/**
 * The delivery menu of the send button. Holding send opens it, and the
 * finger can slide onto an option and let go, or let go and tap one.
 */
@Stable
class DeliveryMenu {
    var open by mutableStateOf(false)
        private set

    /** Opened from a keyboard, so it takes focus. */
    var byKeyboard by mutableStateOf(false)
        private set

    /** The option under the finger that is still holding send. */
    var highlighted by mutableStateOf<Delivery?>(null)
        internal set

    internal var held = false
    internal val bounds = HashMap<Delivery, Rect>()

    fun open(byKeyboard: Boolean = false) {
        this.byKeyboard = byKeyboard
        open = true
    }

    fun close() {
        open = false
        bounds.clear()
        held = false
        highlighted = null
    }

    internal fun optionAt(screen: Offset): Delivery? = bounds.entries.firstOrNull { it.value.contains(screen) }?.key
}

/**
 * Send, or Interrupt with a stop icon while an empty draft could stop
 * interruptible work. While steer and queue differ, holding send opens
 * [menu] with a haptic tick, and so do a right click, the context-menu key
 * and Shift+F10. Each option is also an accessibility action.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SendButton(
    action: ComposerAction,
    menu: DeliveryMenu,
    onSend: (Delivery?) -> Unit,
    onInterrupt: () -> Unit,
    modifier: Modifier = Modifier,
    canStash: Boolean = false,
) {
    val send by rememberUpdatedState(onSend)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val working = action is ComposerAction.Send && action.chooseDelivery
    val choose = action is ComposerAction.Send && action.enabled && (working || canStash)
    val options = remember(working, canStash) {
        buildList {
            add(Delivery.Steer)
            if (working) add(Delivery.Queue)
            if (canStash) add(Delivery.Stash)
        }
    }
    val interrupt = action is ComposerAction.Interrupt
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val colors = MaterialTheme.colorScheme
    val container by animateColorAsState(
        when {
            !action.enabled && !(interrupt && (action as ComposerAction.Interrupt).pending) -> colors.onSurface.copy(alpha = 0.10f)
            interrupt -> colors.secondaryContainer
            else -> colors.primary
        },
        MaterialTheme.motionScheme.defaultEffectsSpec(),
    )
    val content by animateColorAsState(
        when {
            !action.enabled && !interrupt -> colors.onSurface.copy(alpha = 0.38f)
            interrupt -> colors.onSecondaryContainer
            else -> colors.onPrimary
        },
        MaterialTheme.motionScheme.defaultEffectsSpec(),
    )
    val haptics = LocalHapticFeedback.current
    // Round at rest, squarer while pressed, and a rounded square to stop.
    val corner by animateIntAsState(
        when {
            pressed -> 30
            interrupt -> 34
            else -> 50
        },
        MaterialTheme.motionScheme.fastSpatialSpec(),
    )
    val label = when (action) {
        is ComposerAction.Interrupt -> stringResource(if (action.pending) R.string.interrupting else R.string.interrupt_agent)
        is ComposerAction.Send -> stringResource(when {
            choose && canStash -> R.string.send_hold_delivery
            choose -> R.string.send_now_or_hold
            else -> R.string.send_message
        })
    }
    val motion = MaterialTheme.motionScheme
    val enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec(), initialScale = 0.6f)
    val exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec(), targetScale = 0.6f)
    val actions = options.map { option ->
        CustomAccessibilityAction(stringResource(option.label(working))) {
            send(option)
            true
        }
    }
    Box(modifier) {
        Box(
            Modifier
                .size(48.dp)
                .onGloballyPositioned { coordinates = it }
                .onSecondaryClick { if (choose) menu.open() }
                .pointerInput(choose, options) {
                    if (!choose) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (!menu.held) continue
                            val change = event.changes.firstOrNull() ?: continue
                            val screen = coordinates?.localToScreen(change.position) ?: continue
                            when (event.type) {
                                PointerEventType.Move -> {
                                    val option = menu.optionAt(screen)
                                    // A light tick as the finger reaches each option.
                                    if (option != null && option != menu.highlighted) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                    menu.highlighted = option
                                }
                                PointerEventType.Release -> {
                                    menu.held = false
                                    val option = menu.optionAt(screen)
                                    val onButton = Rect(Offset.Zero, size.toSize()).contains(change.position)
                                    when {
                                        option != null -> {
                                            menu.close()
                                            send(option)
                                        }
                                        !onButton -> menu.close()
                                        else -> menu.highlighted = null
                                    }
                                }
                            }
                        }
                    }
                }
                .clip(RoundedCornerShape(corner))
                .background(container)
                .combinedClickable(
                    interactionSource = interaction,
                    indication = ripple(),
                    enabled = action.enabled,
                    role = Role.Button,
                    onLongClickLabel = if (choose) stringResource(if (canStash) R.string.delivery_choices else R.string.steer_or_queue) else null,
                    onLongClick = if (choose) {
                        {
                            menu.open()
                            menu.held = true
                        }
                    } else {
                        null
                    },
                    onClick = {
                        if (interrupt) {
                            onInterrupt()
                        } else {
                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                            send(null)
                        }
                    },
                )
                .onKeyEvent { event ->
                    val opens = choose && opensContextMenu(event)
                    if (opens) menu.open(byKeyboard = true)
                    opens
                }
                .semantics {
                    contentDescription = label
                    if (choose) customActions = actions
                },
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = action.icon,
                transitionSpec = { enter togetherWith exit },
                label = "send icon",
            ) { icon ->
                when (icon) {
                    ButtonIcon.Pending -> LoadingIndicator(Modifier.size(32.dp), color = content)
                    ButtonIcon.Stop -> Icon(painterResource(R.drawable.ic_stop), contentDescription = null, tint = content)
                    ButtonIcon.Send -> Icon(painterResource(R.drawable.ic_arrow_upward), contentDescription = null, tint = content)
                }
            }
        }
        DeliveryOptions(menu, options, onChoose = { option ->
            menu.close()
            send(option)
        })
    }
}

private enum class ButtonIcon { Send, Stop, Pending }

private val ComposerAction.icon: ButtonIcon
    get() = when (this) {
        is ComposerAction.Interrupt -> if (pending) ButtonIcon.Pending else ButtonIcon.Stop
        is ComposerAction.Send -> ButtonIcon.Send
    }

private fun Delivery.label(working: Boolean) = when (this) {
    Delivery.Steer -> if (working) R.string.steer else R.string.send_idle
    Delivery.Queue -> R.string.queue
    Delivery.Stash -> R.string.stash
}

/** Delivery options just above the send button. A menu opened by touch leaves the keyboard up. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DeliveryOptions(menu: DeliveryMenu, options: List<Delivery>, onChoose: (Delivery) -> Unit) {
    val gap = with(LocalDensity.current) { MENU_GAP.roundToPx() }
    val position = remember(gap) { AboveButton(gap) }
    DropdownMenuPopup(
        expanded = menu.open,
        onDismissRequest = menu::close,
        popupPositionProvider = position,
        properties = PopupProperties(focusable = menu.byKeyboard),
    ) {
        DeliveryOptionsGroup(menu.highlighted, onChoose, options, onPlaced = { option, bounds -> menu.bounds[option] = bounds })
    }
}

/**
 * Places the menu [gap] above the button it belongs to, its end edge on the
 * button's, or its start edge with [alignStart], so that a finger holding
 * the button slides straight onto an option. [inset] is the room around a
 * button smaller than its touch target, measured from the button itself.
 * It moves only as far as it must to stay in the window. Material's own
 * placement keeps a wide margin from a window that leaves out the status
 * bar and keyboard, which lifted the menu well clear of the button.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal class AboveButton(
    private val gap: Int,
    private val alignStart: Boolean = false,
    private val inset: Int = 0,
) : DropdownMenuPopupPositionProvider {
    override var transformOrigin by mutableStateOf(TransformOrigin(1f, 1f))
        private set

    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val width = popupContentSize.width
        val fromLeft = alignStart == (layoutDirection == LayoutDirection.Ltr)
        val edge = if (fromLeft) anchorBounds.left + inset else anchorBounds.right - inset - width
        val x = edge.coerceIn(0, maxOf(0, windowSize.width - width))
        val y = maxOf(0, anchorBounds.top + inset - gap - popupContentSize.height)
        // It grows out of the button.
        transformOrigin = TransformOrigin(if (width > 0) ((anchorBounds.center.x - x).toFloat() / width).coerceIn(0f, 1f) else 1f, 1f)
        return IntOffset(x, y)
    }
}

/** The room between a menu and the button that opens it. */
internal val MENU_GAP = 8.dp

/** The menu's options, apart from its popup so that it can be drawn on its own. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DeliveryOptionsGroup(
    highlighted: Delivery?,
    onChoose: (Delivery) -> Unit,
    options: List<Delivery>,
    onPlaced: (Delivery, Rect) -> Unit = { _, _ -> },
) {
    val highlightedColors = MenuDefaults.itemColors().copy(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
        val working = Delivery.Queue in options
        options.forEachIndexed { index, option ->
            DropdownMenuItem(
                onClick = { onChoose(option) },
                text = { Text(stringResource(option.label(working))) },
                shape = menuItemShapes(index, options.size).shape,
                supportingText = {
                    Text(stringResource(when (option) {
                        Delivery.Steer -> if (working) R.string.steer_detail else R.string.send_idle_detail
                        Delivery.Queue -> R.string.queue_detail
                        Delivery.Stash -> R.string.stash_detail
                    }))
                },
                leadingIcon = {
                    Icon(
                        painterResource(when (option) {
                            Delivery.Steer -> R.drawable.ic_arrow_upward
                            Delivery.Queue -> R.drawable.ic_schedule
                            Delivery.Stash -> R.drawable.ic_bookmark
                        }),
                        contentDescription = null,
                    )
                },
                colors = if (option == highlighted) highlightedColors else MenuDefaults.itemColors(),
                modifier = Modifier.onGloballyPositioned { onPlaced(option, Rect(it.localToScreen(Offset.Zero), it.size.toSize())) },
            )
        }
    }
}
