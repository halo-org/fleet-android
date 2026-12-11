package org.halo.fleet.ui.conversation

import android.content.ClipData
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.halo.fleet.R
import org.halo.fleet.ui.GroupedMenu
import org.halo.fleet.ui.MenuGroup
import org.halo.fleet.ui.MenuItem
import org.halo.fleet.ui.onSecondaryClick

/**
 * Shows text on its own to select from, where the reply that asks for it
 * may give way to another, as a reply in progress does to the one that
 * answers it. Without it, a reply shows its own.
 */
internal val LocalSelectText = staticCompositionLocalOf<((List<MarkdownBlock>) -> Unit)?> { null }

/**
 * A finished reply's [content], which a long-press or a right click opens a
 * small menu on, at the pointer: **Copy**, and **Select text**, which shows
 * the reply on its own to select from. Screen readers find both as actions
 * on the reply.
 */
@Composable
internal fun ReplyActions(reply: ChatItem.AgentReply, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val text = reply.copyText
    if (text == null) {
        Box(modifier) { content() }
        return
    }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    // Where the menu opened, kept after it closes so that it fades out in place.
    var menuAt by remember { mutableStateOf(Offset.Zero) }
    var menuOpen by remember { mutableStateOf(false) }
    var height by remember { mutableStateOf(0) }
    var selecting by remember { mutableStateOf(false) }
    val selectText = LocalSelectText.current
    val select = { if (selectText != null) selectText(reply.blocks) else selecting = true }
    val copyLabel = stringResource(R.string.copy_response)
    val selectLabel = stringResource(R.string.select_text)
    val copy = { scope.launch { clipboard.copy(copyLabel, text) } }
    Box(
        modifier
            .onSizeChanged { height = it.height }
            .onSecondaryClick { at ->
                menuAt = at
                menuOpen = true
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onLongPress = { at ->
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        menuAt = at
                        menuOpen = true
                    },
                )
            }
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(copyLabel) {
                        copy()
                        true
                    },
                    CustomAccessibilityAction(selectLabel) {
                        select()
                        true
                    },
                )
            },
    ) {
        content()
        GroupedMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            // The menu opens where the finger is, rather than below a reply that may be taller than the screen.
            offset = with(density) { DpOffset(menuAt.x.toDp(), (menuAt.y - height).toDp()) },
        ) {
            MenuGroup(0, 1) {
                MenuItem(
                    text = stringResource(R.string.copy),
                    icon = R.drawable.ic_content_copy,
                    index = 0,
                    count = 2,
                    onClick = {
                        menuOpen = false
                        copy()
                    },
                )
                MenuItem(
                    text = selectLabel,
                    icon = R.drawable.ic_select_all,
                    index = 1,
                    count = 2,
                    onClick = {
                        menuOpen = false
                        select()
                    },
                )
            }
        }
    }
    if (selecting) SelectTextDialog(reply.blocks, onClose = { selecting = false })
}

/** A reply over the whole window, where a long-press or double-tap starts selecting its text. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SelectTextDialog(blocks: List<MarkdownBlock>, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.select_text)) },
                    navigationIcon = {
                        IconButton(onClick = onClose) {
                            Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.close))
                        }
                    },
                )
            },
        ) { padding ->
            Box(
                Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)),
                contentAlignment = Alignment.TopCenter,
            ) {
                SelectionContainer(Modifier.widthIn(max = ReadingWidth).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp)) {
                    MarkdownBlocks(blocks)
                }
            }
        }
    }
}

/** Puts [text] on the clipboard, and says whether it could. */
internal suspend fun Clipboard.copy(label: String, text: String): Boolean = try {
    setClipEntry(ClipEntry(ClipData.newPlainText(label, text)))
    true
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    false
}
