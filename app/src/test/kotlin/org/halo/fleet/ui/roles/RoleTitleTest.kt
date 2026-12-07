package org.halo.fleet.ui.roles

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A role page's title, while the role itself loads. */
@RunWith(RobolectricTestRunner::class)
class RoleTitleTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a loading role page shows the title the role list gave, not the role's name`() {
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                RolePageScreen(
                    name = "reviewer",
                    knownTitle = "Code reviewer",
                    state = PageLoad.Loading(),
                    open = emptyList(),
                    lookups = emptyMap(),
                    onBack = {}, onEdit = {}, onNewAgent = {}, onOpen = {}, onClose = {}, onRetry = {}, onNewRole = {},
                )
            }
        }

        compose.onNodeWithText("Code reviewer").assertIsDisplayed()
        // The name is the line under the title, as it is once the role loads, never the title itself.
        compose.onNodeWithText("reviewer").assertIsDisplayed()
    }
}
