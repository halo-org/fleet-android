package org.halo.fleet.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.DropdownMenuPopupPositionProvider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorPosition
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemShapes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.window.PopupProperties

/**
 * A menu anchored below the layout around it, or above it where there is
 * no room, offset by [offset]. Its [content] is [MenuGroup]s: rounded
 * sections with small gaps between them, as Material 3 Expressive menus
 * have in place of dividers. A menu taller than the window scrolls. While
 * open, the menu keeps the side and the edges it opened with, as
 * [AnchoredMenuPosition] does.
 */
@Composable
fun GroupedMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    offset: DpOffset = DpOffset.Zero,
    properties: PopupProperties = MenuDefaults.DefaultMenuProperties,
    content: @Composable ColumnScope.() -> Unit,
) {
    val opening = MenuDefaults.rememberDropdownMenuPopupPositionProvider(MenuAnchorPosition.Below, offset)
    val position = remember(opening) { AnchoredMenuPosition(opening) }
    DropdownMenuPopup(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = Modifier.verticalScroll(rememberScrollState()),
        popupPositionProvider = position,
        properties = properties,
    ) {
        // Each time the menu opens, it chooses its side afresh.
        DisposableEffect(position) { onDispose { position.forget() } }
        // Inside the layer that fades the menu in and out, which would otherwise cut the shadows off square.
        Column(Modifier.menuShadowRoom()) {
            CompositionLocalProvider(LocalMenuPosition provides position) { content() }
        }
    }
}

/**
 * Places a menu as [opening] does when it opens, then keeps it there as its
 * size changes: the edge nearest its anchor stays where it was, above or
 * below the anchor and at its start or end, and the menu stays inside the
 * window. A menu that opened above its anchor, where there was no room
 * below, grows and shrinks upward.
 */
class AnchoredMenuPosition(private val opening: DropdownMenuPopupPositionProvider) : DropdownMenuPopupPositionProvider {

    /** Whether the menu opened above its anchor, so that its bottom edge is the one that stays. */
    var opensAbove: Boolean by mutableStateOf(false)
        private set

    private var pin: Pin? = null

    override val transformOrigin: TransformOrigin
        get() = opening.transformOrigin

    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val pin = pin ?: Pin.of(IntRect(opening.calculatePosition(anchorBounds, windowSize, layoutDirection, popupContentSize), popupContentSize), anchorBounds).also {
            pin = it
            opensAbove = it.above
        }
        val at = pin.place(anchorBounds, popupContentSize)
        return IntOffset(
            at.x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            at.y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
        )
    }

    /** Forgets where the menu opened, once it has closed. */
    fun forget() {
        pin = null
        opensAbove = false
    }

    /** The menu's edges nearest its anchor, [above] or below it and at its [right] or left, and their distances from it. */
    private class Pin(val above: Boolean, val right: Boolean, val dx: Int, val dy: Int) {

        fun place(anchor: IntRect, size: IntSize) = IntOffset(
            x = if (right) anchor.right + dx - size.width else anchor.left + dx,
            y = if (above) anchor.top + dy - size.height else anchor.bottom + dy,
        )

        companion object {
            fun of(menu: IntRect, anchor: IntRect): Pin {
                val above = menu.center.y < anchor.center.y
                val right = menu.center.x < anchor.center.x
                return Pin(
                    above = above,
                    right = right,
                    dx = if (right) menu.right - anchor.right else menu.left - anchor.left,
                    dy = if (above) menu.bottom - anchor.top else menu.top - anchor.bottom,
                )
            }
        }
    }
}

/** The position of the [GroupedMenu] around this content, if any. */
val LocalMenuPosition = staticCompositionLocalOf<AnchoredMenuPosition?> { null }

/**
 * Group [index] of the [count] in a menu, shaped for its place, after a gap
 * when another comes before it.
 */
@Composable
fun MenuGroup(index: Int, count: Int, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    if (index > 0) Spacer(Modifier.height(MenuDefaults.GroupSpacing))
    DropdownMenuGroup(shapes = MenuDefaults.groupShape(index, count), modifier = modifier.fillMaxWidth(), content = content)
}

/**
 * Item [index] of the [count] in its group, shaped for its place, with an
 * optional [icon] before its [text]. [color] tints both, as the error
 * color does for deleting.
 */
@Composable
fun MenuItem(
    text: String,
    onClick: () -> Unit,
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    icon: Int? = null,
    iconDescription: String? = null,
    trailingIcon: Int? = null,
    color: Color = Color.Unspecified,
    enabled: Boolean = true,
) {
    MenuItemSpacing {
        DropdownMenuItem(
            onClick = onClick,
            text = { Text(text) },
            shape = menuItemShapes(index, count).shape,
            leadingIcon = icon?.let { { Icon(painterResource(it), contentDescription = iconDescription) } },
            trailingContent = trailingIcon?.let { { Icon(painterResource(it), contentDescription = null) } },
            enabled = enabled,
            colors = MenuDefaults.itemColors(textColor = color, leadingIconColor = color),
            contentPadding = MenuItemPadding,
            modifier = modifier,
        )
    }
}

/**
 * The shapes of item [index] of the [count] in a group: rounder at the
 * group's ends, so that an item alone in its group is rounded at both, and
 * fully rounded when selected.
 */
@Composable
fun menuItemShapes(index: Int, count: Int): MenuItemShapes {
    val end = MaterialTheme.shapes.medium
    val inner = MaterialTheme.shapes.extraSmall
    val first = index == 0
    val last = index == count - 1
    val shape = remember(end, inner, first, last) {
        RoundedCornerShape(
            topStart = if (first) end.topStart else inner.topStart,
            topEnd = if (first) end.topEnd else inner.topEnd,
            bottomEnd = if (last) end.bottomEnd else inner.bottomEnd,
            bottomStart = if (last) end.bottomStart else inner.bottomStart,
        )
    }
    return MenuDefaults.itemShapes(shape = shape, selectedShape = end)
}

/**
 * Spaces a one-line item, [content], so that its highlight sits 4dp inside
 * its group and 4dp from the next at any text size: 2dp above and below
 * it here, and the group's own 2dp, as Material insets it 4dp at the
 * sides. With [MenuItemPadding] the highlight is 44dp tall and its row
 * 48dp, so Material's minimum, which would instead center a shorter
 * highlight in a 48dp row and leave a taller one without a gap, is off.
 * Touches on the margins still reach the nearest item.
 */
@Composable
fun MenuItemSpacing(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Box(Modifier.padding(vertical = MenuItemMargin)) { content() }
    }
}

/** Padding inside a one-line item in [MenuItemSpacing]. */
val MenuItemPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)

private val MenuItemMargin = 2.dp

/**
 * For a plain Material menu, such as an exposed dropdown's: trims the 8dp
 * it keeps above and below its items to a [MenuGroup]'s 2dp, so that its
 * items sit 4dp inside it as they do in a group.
 */
fun Modifier.menuGroupPadding(): Modifier = layout { measurable, constraints ->
    val trim = (PlainMenuPadding - MenuGroupPadding).roundToPx()
    val placeable = measurable.measure(constraints.offset(vertical = 2 * trim))
    val height = (placeable.height - 2 * trim).coerceIn(constraints.minHeight, constraints.maxHeight)
    layout(placeable.width, height) { placeable.place(0, -trim) }
}

private val PlainMenuPadding = 8.dp
private val MenuGroupPadding = 2.dp

/**
 * Room around a [GroupedMenu]'s groups for their shadows, which the
 * menu's window would otherwise cut off. A translucent layer, as one that
 * fades its content does, cuts off whatever is drawn outside its bounds,
 * so that a layer the size of the groups alone would cut their shadows off
 * square. The menu keeps this room inside the layer it fades in with.
 */
fun Modifier.menuShadowRoom(): Modifier = padding(MenuShadowRoom)

/**
 * For content of a [GroupedMenu] that fades in layers of its own, such as
 * pages that turn: lays it out over the room the menu keeps around its
 * groups, so that each layer, padded with [menuShadowRoom], has room for
 * the shadows too.
 */
fun Modifier.overMenuShadowRoom(): Modifier = layout { measurable, constraints ->
    val room = MenuShadowRoom.roundToPx()
    val placeable = measurable.measure(constraints.offset(2 * room, 2 * room))
    layout(placeable.width - 2 * room, placeable.height - 2 * room) { placeable.place(-room, -room) }
}

private val MenuShadowRoom = 4.dp
