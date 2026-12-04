package org.halo.fleet.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import org.halo.fleet.AppContainer
import org.halo.fleet.session.SessionState
import org.halo.fleet.ui.signin.SignInScreen
import org.halo.fleet.ui.signin.SignInViewModel

@Composable
fun FleetApp(container: AppContainer) {
    val state by container.sessions.state.collectAsStateWithLifecycle()
    AnimatedContent(
        targetState = state,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        contentKey = { it::class },
        label = "session",
    ) { session ->
        when (session) {
            SessionState.Loading -> Unit
            is SessionState.SignedOut -> SignInRoute(container)
            is SessionState.SignedIn -> {
                val scope = rememberCoroutineScope()
                val signedIn = remember(session.session) { container.signedIn(session.session) }
                SignedInApp(signedIn, container.sharedImages, onSignOut = { scope.launch { container.sessions.clear() } })
            }
        }
    }
}

@Composable
private fun SignInRoute(container: AppContainer) {
    val viewModel = viewModel { SignInViewModel(container.api, container.sessions) }
    SignInScreen(
        server = viewModel.server,
        token = viewModel.token,
        status = viewModel.status,
        onSignIn = viewModel::signIn,
    )
}
