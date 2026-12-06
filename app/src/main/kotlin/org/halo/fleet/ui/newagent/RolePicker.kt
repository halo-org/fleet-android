package org.halo.fleet.ui.newagent

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.halo.fleet.R
import org.halo.fleet.sync.RoleSummary
import org.halo.fleet.ui.sheetCatchPoint

/**
 * The role chooser: a sheet on phones and a dialog on larger screens, with a
 * search field above the roles. Choosing a role closes it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RolePicker(
    roles: List<RoleSummary>,
    selected: String,
    wide: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onChoose: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    if (wide) {
        BasicAlertDialog(onDismissRequest = onDismiss) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.heightIn(max = 560.dp),
            ) {
                Column {
                    Row(
                        Modifier.padding(start = 24.dp, end = 8.dp, top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PickerTitle(Modifier.weight(1f))
                        IconButton(onClick = onDismiss) {
                            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.close_role_picker))
                        }
                    }
                    RoleChooser(roles, selected, query, onQueryChange, onChoose = {
                        onChoose(it)
                        onDismiss()
                    })
                }
            }
        }
    } else {
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val scope = rememberCoroutineScope()
        ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
            Column(Modifier.fillMaxHeight(0.85f)) {
                PickerTitle(Modifier.padding(horizontal = 24.dp))
                RoleChooser(roles, selected, query, onQueryChange, onChoose = {
                    onChoose(it)
                    scope.launch { sheet.hide() }.invokeOnCompletion { onDismiss() }
                })
            }
        }
    }
}

@Composable
private fun PickerTitle(modifier: Modifier) {
    Text(
        stringResource(R.string.choose_role),
        style = MaterialTheme.typography.titleLarge,
        modifier = modifier.semantics { heading() },
    )
}

/**
 * The search field and the roles that match it. With a keyboard, arrow keys,
 * Home and End move between roles, Enter in the field picks the selected
 * match or the first, and typing on a role goes back to searching.
 */
@Composable
internal fun RoleChooser(
    roles: List<RoleSummary>,
    selected: String,
    query: String,
    onQueryChange: (String) -> Unit,
    onChoose: (String) -> Unit,
) {
    val ordered = remember(roles) { chooserOrder(roles) }
    val matches = remember(ordered, query) { ordered.matching(query) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = ordered.indexOfFirst { it.name == selected }.coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    // The search field takes focus only from a keyboard, so a touch does not raise the IME.
    val search = remember { FocusRequester() }
    val configuration = LocalConfiguration.current
    val keyboard = configuration.keyboard == Configuration.KEYBOARD_QWERTY &&
        configuration.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
    LaunchedEffect(Unit) { if (keyboard) runCatching { search.requestFocus() } }
    val currentQuery by rememberUpdatedState(query)
    LaunchedEffect(list) {
        snapshotFlow { currentQuery }.drop(1).collect { list.scrollToItem(0) }
    }
    // The field's own value, so that text typed on a role lands with the caret after it.
    var field by remember { mutableStateOf(TextFieldValue(query, TextRange(query.length))) }
    // The role with keyboard focus, and the one to give it to once its option is laid out.
    var focused by remember { mutableStateOf<String?>(null) }
    var focusing by remember { mutableStateOf<String?>(null) }
    fun focusOption(index: Int) {
        val role = matches.getOrNull(index) ?: return
        scope.launch {
            list.scrollToItem(index)
            focusing = role.name
        }
    }
    val searchLabel = stringResource(R.string.search_roles_label)
    Column(
        Modifier.onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val index = matches.indexOfFirst { it.name == focused }
            val typed = event.utf16CodePoint
            when {
                event.key == Key.DirectionDown -> focusOption((index + 1).coerceAtMost(matches.lastIndex))
                event.key == Key.DirectionUp -> focusOption(if (index < 0) matches.lastIndex else (index - 1).coerceAtLeast(0))
                index >= 0 && event.key == Key.MoveHome -> focusOption(0)
                index >= 0 && event.key == Key.MoveEnd -> focusOption(matches.lastIndex)
                index >= 0 && typed > ' '.code && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed -> {
                    val text = field.text + String(Character.toChars(typed))
                    field = TextFieldValue(text, TextRange(text.length))
                    onQueryChange(text)
                    runCatching { search.requestFocus() }
                }
                else -> return@onPreviewKeyEvent false
            }
            true
        },
    ) {
        OutlinedTextField(
            value = field,
            onValueChange = {
                field = it
                if (it.text != query) onQueryChange(it.text)
            },
            placeholder = { Text(stringResource(R.string.search_roles)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                (matches.find { it.name == selected } ?: matches.firstOrNull())?.let { onChoose(it.name) }
            }),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .focusRequester(search)
                .semantics { contentDescription = searchLabel },
        )
        if (matches.isEmpty()) {
            Text(
                stringResource(R.string.no_matching_roles),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        LazyColumn(
            state = list,
            modifier = Modifier.sheetCatchPoint(list),
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(matches, key = { it.name }, contentType = { "role" }) { role ->
                val requester = remember { FocusRequester() }
                if (focusing == role.name) {
                    LaunchedEffect(Unit) {
                        runCatching { requester.requestFocus() }
                        focusing = null
                    }
                }
                RoleOption(
                    role,
                    role.name == selected,
                    onClick = { onChoose(role.name) },
                    modifier = Modifier
                        .focusRequester(requester)
                        .onFocusChanged { state ->
                            if (state.isFocused) focused = role.name else if (focused == role.name) focused = null
                        },
                )
            }
        }
    }
}

@Composable
private fun RoleOption(role: RoleSummary, chosen: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val nameStyle = SpanStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = MaterialTheme.typography.labelMedium.fontSize,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    ListItem(
        headlineContent = {
            Text(
                buildAnnotatedString {
                    append(role.label)
                    if (role.showsName) {
                        append("  ")
                        withStyle(nameStyle) { append(role.name) }
                    }
                },
            )
        },
        supportingContent = role.description?.ifEmpty { null }?.let {
            { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        },
        trailingContent = if (chosen) {
            { Icon(painterResource(R.drawable.ic_check), null, tint = MaterialTheme.colorScheme.primary) }
        } else {
            null
        },
        colors = ListItemDefaults.colors(
            containerColor = if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        ),
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .selectable(selected = chosen, role = Role.RadioButton, onClick = onClick),
    )
}
