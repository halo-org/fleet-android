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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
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
) {
    val send by rememberUpdatedState(onSend)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val choose = action is ComposerAction.Send && action.chooseDelivery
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
        is ComposerAction.Send -> stringResource(if (choose) R.string.send_now_or_hold else R.string.send_message)
    }
    val motion = MaterialTheme.motionScheme
    val enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec(), initialScale = 0.6f)
    val exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec(), targetScale = 0.6f)
    val steer = stringResource(R.string.steer)
    val queue = stringResource(R.string.queue)
    Box(modifier) {
        Box(
            Modifier
                .size(48.dp)
                .onGloballyPositioned { coordinates = it }
                .pointerInput(choose) {
                    if (!choose) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                                event.changes.forEach { it.consume() }
                                menu.open()
                                continue
                            }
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
                    onLongClickLabel = if (choose) stringResource(R.string.steer_or_queue) else null,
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
                    val opens = event.type == KeyEventType.KeyDown &&
                        (event.key == Key.Menu || (event.key == Key.F10 && event.isShiftPressed))
                    if (opens && choose) menu.open(byKeyboard = true)
                    opens && choose
                }
                .semantics {
                    contentDescription = label
                    if (choose) {
                        customActions = listOf(
                            CustomAccessibilityAction(steer) {
                                send(Delivery.Steer)
                                true
                            },
                            CustomAccessibilityAction(queue) {
                                send(Delivery.Queue)
                                true
                            },
                        )
                    }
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
        DeliveryOptions(menu, onChoose = { option ->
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

/** **Steer** and **Queue**, just above the send button. A menu opened by touch leaves the keyboard up. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DeliveryOptions(menu: DeliveryMenu, onChoose: (Delivery) -> Unit) {
    val gap = with(LocalDensity.current) { MENU_GAP.roundToPx() }
    val position = remember(gap) { AboveButton(gap) }
    DropdownMenuPopup(
        expanded = menu.open,
        onDismissRequest = menu::close,
        popupPositionProvider = position,
        properties = PopupProperties(focusable = menu.byKeyboard),
    ) {
        DeliveryOptionsGroup(menu.highlighted, onChoose, onPlaced = { option, bounds -> menu.bounds[option] = bounds })
    }
}

/**
 * Places the menu just above the button it belongs to, its end edge on the
 * button's, so that a finger holding the button slides straight onto an
 * option. It moves only as far as it must to stay in the window. Material's
 * own placement keeps a wide margin from a window that leaves out the
 * status bar and keyboard, which lifted the menu well clear of the button.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal class AboveButton(private val gap: Int) : DropdownMenuPopupPositionProvider {
    override var transformOrigin by mutableStateOf(TransformOrigin(1f, 1f))
        private set

    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val width = popupContentSize.width
        val end = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.right - width else anchorBounds.left
        val x = end.coerceIn(0, maxOf(0, windowSize.width - width))
        val y = maxOf(0, anchorBounds.top - gap - popupContentSize.height)
        // It grows out of the button.
        transformOrigin = TransformOrigin(if (width > 0) ((anchorBounds.center.x - x).toFloat() / width).coerceIn(0f, 1f) else 1f, 1f)
        return IntOffset(x, y)
    }
}

private val MENU_GAP = 4.dp

/** The menu's options, apart from its popup so that it can be drawn on its own. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DeliveryOptionsGroup(
    highlighted: Delivery?,
    onChoose: (Delivery) -> Unit,
    onPlaced: (Delivery, Rect) -> Unit = { _, _ -> },
) {
    DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
        Delivery.entries.forEachIndexed { index, option ->
            val shape = MenuDefaults.itemShape(index, Delivery.entries.size).shape
            DropdownMenuItem(
                onClick = { onChoose(option) },
                text = { Text(stringResource(if (option == Delivery.Steer) R.string.steer else R.string.queue)) },
                shape = shape,
                supportingText = {
                    Text(stringResource(if (option == Delivery.Steer) R.string.steer_detail else R.string.queue_detail))
                },
                leadingIcon = {
                    Icon(
                        painterResource(if (option == Delivery.Steer) R.drawable.ic_arrow_upward else R.drawable.ic_schedule),
                        contentDescription = null,
                    )
                },
                modifier = Modifier
                    .onGloballyPositioned { onPlaced(option, Rect(it.localToScreen(Offset.Zero), it.size.toSize())) }
                    .background(if (option == highlighted) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent, shape),
            )
        }
    }
}
