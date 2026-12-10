package org.halo.fleet.ui.signin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.api.SignInCheck
import org.halo.fleet.api.SignInCheck.Unreachable.Reason
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.TokenProblem

/**
 * Asks for the server's address and admin token, warning when an `http://`
 * address would send the token in the clear, and says why a sign-in failed.
 */
@Composable
fun SignInScreen(
    server: TextFieldState,
    token: TextFieldState,
    status: SignInStatus,
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val problem = (status as? SignInStatus.Failed)?.problem
    val checking = status == SignInStatus.Checking
    val sendsTokenInClear by remember(server) {
        derivedStateOf {
            val parsed = ServerAddress.parse(server.text.toString())
            parsed is ServerAddress.Parsed.Valid && parsed.address.sendsTokenInClear
        }
    }

    Surface(modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.imePadding()) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = maxHeight)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Column(Modifier.widthIn(max = 420.dp)) {
                    Header()
                    Spacer(Modifier.heightIn(min = 32.dp))
                    ServerField(server, problem, sendsTokenInClear)
                    Spacer(Modifier.heightIn(min = 8.dp))
                    TokenField(token, problem, onSignIn)
                    Spacer(Modifier.heightIn(min = 24.dp))
                    SignInButton(checking, onSignIn)
                    if (problem != null && problem.field == Field.Form) {
                        Text(
                            problem.message(),
                            Modifier
                                .padding(top = 16.dp)
                                .semantics { liveRegion = LiveRegionMode.Assertive },
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Header() {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(
            painterResource(R.drawable.ic_launcher_monochrome),
            contentDescription = null,
            modifier = Modifier.size(96.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(
            stringResource(R.string.sign_in_title),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.sign_in_intro),
            Modifier.padding(top = 8.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ServerField(state: TextFieldState, problem: SignInProblem?, sendsTokenInClear: Boolean) {
    val error = problem?.takeIf { it.field == Field.Server }
    OutlinedTextField(
        state = state,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.server_label)) },
        placeholder = { Text(stringResource(R.string.server_placeholder)) },
        isError = error != null,
        supportingText = {
            when {
                error != null -> ErrorText(error.message())
                sendsTokenInClear -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painterResource(R.drawable.ic_warning),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = LocalContentColor.current,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.server_cleartext_warning))
                }
                else -> Text(stringResource(R.string.server_hint))
            }
        },
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Next,
        ),
    )
}

@Composable
private fun TokenField(state: TextFieldState, problem: SignInProblem?, onSignIn: () -> Unit) {
    val error = problem?.takeIf { it.field == Field.Token }
    var revealed by rememberSaveable { mutableStateOf(false) }
    OutlinedSecureTextField(
        state = state,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentType = ContentType.Password },
        label = { Text(stringResource(R.string.token_label)) },
        trailingIcon = {
            IconButton(onClick = { revealed = !revealed }) {
                Icon(
                    painterResource(if (revealed) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                    contentDescription = stringResource(if (revealed) R.string.token_hide else R.string.token_show),
                )
            }
        },
        isError = error != null,
        supportingText = error?.let { { ErrorText(it.message()) } },
        textObfuscationMode = if (revealed) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
        onKeyboardAction = { onSignIn() },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SignInButton(checking: Boolean, onSignIn: () -> Unit) {
    Button(
        onClick = onSignIn,
        enabled = !checking,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
    ) {
        if (checking) {
            LoadingIndicator(Modifier.size(24.dp), color = LocalContentColor.current)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.signing_in))
        } else {
            Text(stringResource(R.string.sign_in))
        }
    }
}

@Composable
private fun ErrorText(text: String) {
    Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
}

private enum class Field { Server, Token, Form }

private val SignInProblem.field: Field
    get() = when (this) {
        is SignInProblem.InvalidAddress, is SignInProblem.LocalNetworkDenied -> Field.Server
        is SignInProblem.InvalidToken, SignInProblem.TokenNoLongerAccepted -> Field.Token
        is SignInProblem.Refused -> when (check) {
            SignInCheck.TokenRejected -> Field.Token
            SignInCheck.NotFleet, is SignInCheck.Redirected, is SignInCheck.Unreachable -> Field.Server
            is SignInCheck.ServerError -> Field.Form
        }
    }

@Composable
private fun SignInProblem.message(): String = when (this) {
    is SignInProblem.InvalidAddress -> stringResource(
        when (problem) {
            ServerAddress.Parsed.Invalid.Missing -> R.string.server_missing
            ServerAddress.Parsed.Invalid.UnsupportedScheme -> R.string.server_unsupported_scheme
            ServerAddress.Parsed.Invalid.Malformed -> R.string.server_malformed
            ServerAddress.Parsed.Invalid.HasExtras -> R.string.server_has_extras
            ServerAddress.Parsed.Invalid.CleartextOutsideLocalNetwork -> R.string.server_cleartext_public
        },
    )
    is SignInProblem.InvalidToken -> stringResource(
        when (problem) {
            TokenProblem.Missing -> R.string.token_missing
            TokenProblem.TooShort -> R.string.token_too_short
            TokenProblem.UnsupportedCharacters -> R.string.token_unsupported_characters
        },
    )
    SignInProblem.TokenNoLongerAccepted -> stringResource(R.string.token_no_longer_accepted)
    is SignInProblem.LocalNetworkDenied -> stringResource(R.string.server_unreachable, host) + " " + stringResource(R.string.local_network_denied)
    is SignInProblem.Refused -> when (val check = check) {
        SignInCheck.TokenRejected -> stringResource(R.string.token_rejected)
        SignInCheck.NotFleet -> stringResource(R.string.server_not_fleet, host)
        is SignInCheck.Redirected -> check.location
            ?.let { stringResource(R.string.server_redirected, host, it) }
            ?: stringResource(R.string.server_redirected_nowhere, host)
        is SignInCheck.Unreachable -> stringResource(
            when (check.reason) {
                Reason.UnknownHost -> R.string.server_unknown_host
                Reason.Refused -> R.string.server_refused
                Reason.TimedOut -> R.string.server_timed_out
                Reason.UntrustedCertificate -> R.string.server_untrusted_certificate
                Reason.Insecure -> R.string.server_insecure
                Reason.Other -> R.string.server_unreachable
            },
            host,
        )
        is SignInCheck.ServerError -> check.message
            ?.let { stringResource(R.string.server_error_message, it) }
            ?: stringResource(R.string.server_error, check.status)
    }
}
