package org.halo.fleet.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.halo.fleet.AppContainer
import org.halo.fleet.session.SessionState
import org.halo.fleet.ui.signin.SignInScreen
import org.halo.fleet.ui.signin.SignInViewModel

/** The whole app: sign-in while signed out, the signed-in app otherwise, crossfading between them. */
@Composable
fun FleetApp(container: AppContainer) {
    val state by container.sessions.state.collectAsStateWithLifecycle()
    val motion = MaterialTheme.motionScheme
    AnimatedContent(
        targetState = state,
        transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
        contentKey = { it::class },
        label = "session",
    ) { session ->
        when (session) {
            SessionState.Loading -> Unit
            is SessionState.SignedOut -> SignInRoute(container)
            is SessionState.SignedIn -> {
                val signedIn = remember(session.session) { container.signedIn(session.session) }
                SignedInApp(signedIn, container)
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
