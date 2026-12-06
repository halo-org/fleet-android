package org.halo.fleet.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuAnchorPosition
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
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
    DropdownMenuItem(
        onClick = onClick,
        text = { Text(text) },
        shape = MenuDefaults.itemShape(index, count).shape,
        leadingIcon = icon?.let { { Icon(painterResource(it), contentDescription = iconDescription) } },
        trailingContent = trailingIcon?.let { { Icon(painterResource(it), contentDescription = null) } },
        enabled = enabled,
        colors = MenuDefaults.itemColors(textColor = color, leadingIconColor = color),
        modifier = modifier,
    )
}

/** Room around the groups for their shadows, which the menu's window would otherwise cut off. */
private val MenuShadowRoom = 4.dp
