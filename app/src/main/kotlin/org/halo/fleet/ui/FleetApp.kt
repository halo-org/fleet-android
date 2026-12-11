package org.halo.fleet.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.channels.ReceiveChannel
import androidx.lifecycle.viewmodel.compose.viewModel
import org.halo.fleet.AppContainer
import org.halo.fleet.session.LOCAL_NETWORK_PERMISSION
import org.halo.fleet.session.SessionState
import org.halo.fleet.session.needsLocalNetworkAccess
import org.halo.fleet.ui.signin.SignInScreen
import org.halo.fleet.ui.signin.SignInViewModel

/** The whole app: sign-in while signed out, the signed-in app otherwise, crossfading between them. */
@Composable
fun FleetApp(container: AppContainer, requests: ReceiveChannel<Request>) {
    val state by container.sessions.state.collectAsStateWithLifecycle()
    val motion = MaterialTheme.motionScheme
    AnimatedContent(
        targetState = state,
        transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
        // A class's hash differs between processes, so it would lose state saved before the app was stopped.
        contentKey = { session ->
            when (session) {
                SessionState.Loading -> "loading"
                is SessionState.SignedOut -> "signed-out"
                is SessionState.SignedIn -> "signed-in"
            }
        },
        label = "session",
    ) { session ->
        when (session) {
            SessionState.Loading -> Unit
            is SessionState.SignedOut -> SignInRoute(container)
            is SessionState.SignedIn -> {
                val signedIn = remember(session.session) { container.signedIn(session.session) }
                SignedInApp(signedIn, container, requests)
            }
        }
    }
}

@Composable
private fun SignInRoute(container: AppContainer) {
    val context = LocalContext.current.applicationContext
    val viewModel = viewModel { SignInViewModel(container.api, container.sessions, context::needsLocalNetworkAccess) }
    // Signing in goes on after the answer, and says so when it was no.
    val localNetwork = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { viewModel.signIn() }
    SignInScreen(
        server = viewModel.server,
        token = viewModel.token,
        status = viewModel.status,
        onSignIn = {
            if (viewModel.needsLocalNetworkAccess()) localNetwork.launch(LOCAL_NETWORK_PERMISSION) else viewModel.signIn()
        },
    )
}
