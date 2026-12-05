package org.halo.fleet.ui.connection

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import org.halo.fleet.api.Connectivity
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ConnectionPillTest {

    @get:Rule
    val compose = createComposeRule()

    private var state by mutableStateOf<ConnectionPillState?>(ConnectionPillState(Connectivity.Problem.Lost, retry = true))
    private var live by mutableStateOf(false)

    private lateinit var inputMode: InputModeManager

    private fun show() = compose.setContent {
        inputMode = LocalInputModeManager.current
        FleetTheme(lightColorScheme()) {
            val nearby = remember { FocusRequester() }
            Column {
                Button(onClick = {}, modifier = Modifier.focusRequester(nearby)) { Text("Settings") }
                ConnectionPill(state, live, onRetry = {}, nearbyFocus = nearby)
            }
        }
    }

    @Test
    fun `focus on Retry now moves nearby when the button goes away`() {
        show()
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithText("Retry now").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithText("Retry now").assertIsFocused()

        state = ConnectionPillState(Connectivity.Problem.Reconnecting, retry = false)
        compose.waitForIdle()

        compose.onNodeWithText("Settings").assertIsFocused()
    }

    @Test
    fun `screen readers hear Reconnected once the problem is over`() {
        show()
        compose.onNodeWithContentDescription("Reconnected").assertDoesNotExist()

        state = null
        live = true
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Reconnected").assertExists()
        compose.mainClock.advanceTimeBy(3_500)
        compose.onNodeWithContentDescription("Reconnected").assertDoesNotExist()
    }
}
