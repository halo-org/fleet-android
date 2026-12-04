package org.halo.fleet.ui.composer

import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.withTimeoutOrNull
import org.halo.fleet.R

/**
 * Shows [messages] one at a time as snackbars, for 6.5 s or 12 s with an
 * action, or longer when accessibility settings ask for more time.
 */
@Composable
fun ShortMessageHost(messages: ShortMessages, modifier: Modifier = Modifier) {
    val host = remember { SnackbarHostState() }
    val accessibility = LocalAccessibilityManager.current
    val message = messages.current
    LaunchedEffect(message) {
        if (message == null) return@LaunchedEffect
        val millis = message.duration.inWholeMilliseconds.coerceAtMost(Int.MAX_VALUE.toLong()).let {
            accessibility?.calculateRecommendedTimeoutMillis(
                it,
                containsIcons = true,
                containsText = true,
                containsControls = message.action != null,
            ) ?: it
        }
        val result = withTimeoutOrNull(millis) {
            host.showSnackbar(
                message.text,
                actionLabel = message.action?.label,
                withDismissAction = true,
                duration = SnackbarDuration.Indefinite,
            )
        }
        messages.dismiss(message)
        if (result == SnackbarResult.ActionPerformed) message.action?.run?.invoke()
    }
    SnackbarHost(host, modifier) { data ->
        Snackbar(
            action = data.visuals.actionLabel?.let { label ->
                {
                    TextButton(
                        onClick = data::performAction,
                        colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor),
                    ) { Text(label) }
                }
            },
            dismissAction = {
                IconButton(
                    onClick = data::dismiss,
                    colors = IconButtonDefaults.iconButtonColors(contentColor = SnackbarDefaults.dismissActionContentColor),
                ) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.dismiss_notification))
                }
            },
        ) { Text(data.visuals.message) }
    }
}
