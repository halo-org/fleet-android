package org.halo.fleet.ui

import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorPosition
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemShapes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.window.PopupProperties

/**
 * A menu anchored below the layout around it, or above it where there is
 * no room, offset by [offset]. Its [content] is [MenuGroup]s: rounded
 * sections with small gaps between them, as Material 3 Expressive menus
 * have in place of dividers. A menu taller than the window scrolls.
 */
@Composable
fun GroupedMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    offset: DpOffset = DpOffset.Zero,
    properties: PopupProperties = MenuDefaults.DefaultMenuProperties,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenuPopup(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = Modifier.verticalScroll(rememberScrollState()).padding(MenuShadowRoom),
        popupPositionProvider = MenuDefaults.rememberDropdownMenuPopupPositionProvider(MenuAnchorPosition.Below, offset),
        properties = properties,
        content = content,
    )
}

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

/** Room around the groups for their shadows, which the menu's window would otherwise cut off. */
private val MenuShadowRoom = 4.dp
