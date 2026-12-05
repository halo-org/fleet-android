package org.halo.fleet.ui.settings

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.halo.fleet.notifications.NotificationState
import org.halo.fleet.notifications.NotificationStatus
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h1200dp")
class SettingsTest {

    @get:Rule
    val compose = createComposeRule()

    private val opened = mutableListOf<String>()

    private fun show() = compose.setContent {
        FleetTheme(lightColorScheme()) {
            SettingsScreen(
                server = "https://fleet.example.com/api",
                unreachable = false,
                notifications = NotificationState(NotificationStatus.Off),
                signingOut = false,
                actions = SettingsActions(
                    onBack = {},
                    onOpenRoles = { opened += "roles" },
                    onOpenProviders = { opened += "providers" },
                    onNotificationsChange = {},
                    onOpenNotificationSettings = {},
                    onFindPushApp = {},
                    onSignOut = { opened += "sign out" },
                ),
            )
        }
    }

    @Test
    fun `changing the server asks first, then signs out`() {
        show()
        compose.onNodeWithText("https://fleet.example.com/api").performClick()
        compose.onNodeWithText("Change server?").assertExists()
        assertEquals(emptyList<String>(), opened)

        compose.onAllNodesWithText("Sign out").onLast().performClick()

        compose.onNodeWithText("Change server?").assertDoesNotExist()
        assertEquals(listOf("sign out"), opened)
    }

    @Test
    fun `Roles and Providers open their pages`() {
        show()
        compose.onNodeWithText("Roles").performClick()
        compose.onNodeWithText("Providers").performClick()

        assertEquals(listOf("roles", "providers"), opened)
    }
}
