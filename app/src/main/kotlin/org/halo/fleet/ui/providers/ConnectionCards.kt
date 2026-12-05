package org.halo.fleet.ui.providers

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.view.textclassifier.TextClassifier
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.providers.Connection
import org.halo.fleet.providers.SignInAttempt
import org.halo.fleet.providers.SignInMethod
import org.halo.fleet.providers.SignIns
import org.halo.fleet.providers.signInChoices
import org.halo.fleet.ui.openWebPage
import org.halo.fleet.ui.roles.SectionHeading

/**
 * The Sign-in section of a provider's page: a card for each of its
 * [connections], or nothing when it has none. API keys are typed into
 * [keyField]s, which the page keeps by connection and method.
 */
fun LazyListScope.connectionSection(
    connections: List<Connection>,
    signIns: SignIns,
    keyField: (Connection, SignInMethod) -> TextFieldState,
) {
    if (connections.isEmpty()) return
    item(key = "sign-in", contentType = "heading") { SectionHeading(stringResource(R.string.provider_section_sign_in)) }
    items(connections, key = { "connection:${it.id}" }, contentType = { "connection" }) { connection ->
        ConnectionCard(connection, signIns, { keyField(connection, it) }, Modifier.padding(bottom = 8.dp))
    }
}

/**
 * A connection: who it is signed in as, its sign-in choices, and the
 * sign-in in progress, which continues in the browser.
 */
@Composable
fun ConnectionCard(connection: Connection, signIns: SignIns, keyField: (SignInMethod) -> TextFieldState, modifier: Modifier = Modifier) {
    val attempt = signIns.attempt(connection.id)
    val choices = signInChoices(connection)
    Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.large, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Heading(connection, needsSignIn = choices.methods.isNotEmpty())
            connection.description?.ifEmpty { null }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            choices.note?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (connection.connected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val oauth = choices.methods.filter { it.oauth }
            if (oauth.isNotEmpty()) {
                // Sign-in methods are equal choices, so they share a row and none stands out.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (method in oauth) {
                        SignInButton(method, attempt) { signIns.signIn(connection, method) }
                    }
                }
            }
            if (attempt?.started == true && connection.methods.any { it.name == attempt.method }) {
                AttemptPanel(connection, attempt, signIns)
            }
            for (method in choices.methods.filter { it.apiKey }) {
                KeyRow(connection, method, keyField(method), signIns.savingKey(connection.id, method.name)) { field ->
                    signIns.saveKey(connection, method, field)
                }
            }
            if (connection.connected) ConnectedActions(connection, signIns.signingOut(connection.id)) { signIns.signOut(connection) }
        }
    }
}

@Composable
private fun Heading(connection: Connection, needsSignIn: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        val colors = MaterialTheme.colorScheme
        val signedIn = connection.connected && !needsSignIn
        Surface(
            shape = CircleShape,
            color = if (signedIn) colors.primaryContainer else colors.secondaryContainer,
            contentColor = if (signedIn) colors.onPrimaryContainer else colors.onSecondaryContainer,
            modifier = Modifier.size(40.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(painterResource(if (signedIn) R.drawable.ic_check else R.drawable.ic_key), contentDescription = null, modifier = Modifier.size(20.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(connection.title, style = MaterialTheme.typography.titleMedium)
            Text(
                when {
                    !connection.connected -> stringResource(R.string.connection_not_connected)
                    else -> connection.email?.ifEmpty { null } ?: stringResource(R.string.connection_connected)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConnectedActions(connection: Connection, signingOut: Boolean, onSignOut: () -> Unit) {
    val context = LocalContext.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onSignOut, enabled = !signingOut, shapes = ButtonDefaults.shapes()) {
            Icon(painterResource(R.drawable.ic_logout), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            Text(stringResource(R.string.sign_out), Modifier.padding(start = ButtonDefaults.IconSpacing))
        }
        val manage = connection.manageUrl?.takeIf { it.startsWith("https://") }
        if (manage != null) {
            TextButton(onClick = { context.openWebPage(manage) }, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.manage_connection))
                Icon(
                    painterResource(R.drawable.ic_open_in_new),
                    contentDescription = null,
                    modifier = Modifier.padding(start = ButtonDefaults.IconSpacing).size(ButtonDefaults.IconSize),
                )
            }
        }
    }
}

/** An OAuth method. While any sign-in of the card runs, none can start, and the one starting says so. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SignInButton(method: SignInMethod, attempt: SignInAttempt?, onClick: () -> Unit) {
    val starting = attempt?.method == method.name && !attempt.started
    FilledTonalButton(onClick = onClick, enabled = attempt == null, shapes = ButtonDefaults.shapes()) {
        Text(if (starting) stringResource(R.string.connecting) else method.title)
    }
}

/** An API key's field, named for the key so that its button says only what it does with it. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun KeyRow(connection: Connection, method: SignInMethod, field: TextFieldState, saving: Boolean, onSave: (TextFieldState) -> Unit) {
    val name = stringResource(R.string.connection_api_key, connection.title)
    val save = stringResource(R.string.save_key_named, method.title)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedSecureTextField(
            state = field,
            label = { Text(method.title) },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
            onKeyboardAction = { onSave(field) },
            modifier = Modifier.weight(1f).semantics { contentDescription = name },
        )
        FilledTonalButton(
            onClick = { onSave(field) },
            enabled = !saving && field.text.isNotEmpty(),
            shapes = ButtonDefaults.shapes(),
            modifier = Modifier.semantics { contentDescription = save },
        ) {
            Text(stringResource(R.string.save_key))
        }
    }
}

/**
 * A sign-in waiting in the browser: where to sign in, a way to open the page
 * again, and when the browser returns to a loopback address, a field for the
 * address it finished on.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AttemptPanel(connection: Connection, attempt: SignInAttempt, signIns: SignIns) {
    val open = remember { FocusRequester() }
    if (attempt.resource != null) {
        // A resource's sign-in waits for the user here, so the way on takes focus.
        LaunchedEffect(attempt.authorization?.id) { runCatching { open.requestFocus() } }
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LoadingIndicator(Modifier.size(32.dp))
                Text(
                    attempt.text,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Button(onClick = { signIns.open(attempt) }, shapes = ButtonDefaults.shapes(), modifier = Modifier.focusRequester(open)) {
                Text(stringResource(R.string.open_sign_in_page))
                Icon(
                    painterResource(R.drawable.ic_open_in_new),
                    contentDescription = null,
                    modifier = Modifier.padding(start = ButtonDefaults.IconSpacing).size(ButtonDefaults.IconSize),
                )
            }
            if (attempt.offersPaste) PasteForm(connection, attempt, signIns)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PasteForm(connection: Connection, attempt: SignInAttempt, signIns: SignIns) {
    val field = signIns.address(attempt)
    val context = LocalContext.current
    // Coming back from the browser with the address copied fills it in. Android lets a window read the clipboard once focused.
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(attempt, focused) {
        if (focused) clipboardText(context, onlyWhenText = true)?.let { signIns.prefill(attempt, it) }
    }
    val name = stringResource(R.string.connection_sign_in_address, connection.title)
    Text(stringResource(R.string.sign_in_paste_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedTextField(
        state = field,
        label = { Text(stringResource(R.string.sign_in_address)) },
        trailingIcon = {
            IconButton(onClick = { clipboardText(context, onlyWhenText = false)?.let { field.setTextAndPlaceCursorAtEnd(it.trim()) } }) {
                Icon(painterResource(R.drawable.ic_content_paste), contentDescription = stringResource(R.string.paste))
            }
        },
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Done,
        ),
        onKeyboardAction = { signIns.finish(attempt) },
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = name },
    )
    FilledTonalButton(
        onClick = { signIns.finish(attempt) },
        enabled = !signIns.finishing(attempt) && field.text.isNotBlank(),
        shapes = ButtonDefaults.shapes(),
    ) {
        Text(stringResource(R.string.finish_sign_in))
    }
}

/**
 * The text on the clipboard. Reading it shows the system's paste notice, so
 * unless the user asked to paste, it is read only when the clip is plain
 * text that has not been looked at before.
 */
private fun clipboardText(context: Context, onlyWhenText: Boolean): String? {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
    val description = clipboard.primaryClipDescription ?: return null
    if (onlyWhenText) {
        if (!description.hasMimeType("text/plain") || description.timestamp == lastLooked) return null
        val classified = description.classificationStatus == ClipDescription.CLASSIFICATION_COMPLETE
        if (classified && description.getConfidenceScore(TextClassifier.TYPE_URL) == 0f) return null
    }
    val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString() ?: return null
    lastLooked = description.timestamp
    return text
}

// The clip last read without being asked, by its timestamp, so it is not read again on each return.
private var lastLooked = 0L
