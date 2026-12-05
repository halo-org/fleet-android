package org.halo.fleet.ui.providers

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.providers.PluginForm
import org.halo.fleet.providers.PluginRecord
import org.halo.fleet.providers.ProviderRegistry
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a checked upgrade says about the component it would install. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h2000dp")
class PluginUpgradeTest {

    @get:Rule
    val compose = createComposeRule()

    private val installed = PluginRecord(
        "custom",
        source = "installed",
        status = "loaded",
        url = "oci://ghcr.io/halo-org/custom:1.2",
        sha256 = "4e1f9a0c",
        imports = listOf("fleet:providers/configuration@0.0.0"),
        version = "3",
    )

    private fun checked(sha256: String) {
        val form = PluginForm(installed).apply {
            runBlocking {
                submit { request ->
                    val preview = """{"sha256": "$sha256", "imports": ["fleet:providers/configuration@0.0.0"], "providers": []}"""
                    ApiResponse(if (request.path == "/providers") JsonArray(emptyList()) else Json.parseToJsonElement(preview), null)
                }
            }
        }
        compose.setContent {
            val scope = rememberCoroutineScope()
            val load = remember { ListsLoad(ProviderRegistry(scope) { ApiResponse(JsonArray(emptyList()), null) }, scope) }
            FleetTheme(lightColorScheme()) { PluginFormScreen("Upgrade custom", form, null, load, {}, {}, {}) }
        }
    }

    @Test
    fun `an unchanged hash says this is the installed component`() {
        checked(installed.sha256!!)
        compose.onNodeWithText("This is the installed component.").assertExists()
    }

    @Test
    fun `a new hash does not`() {
        checked("9f2c41d7")
        compose.onNodeWithText("This is the installed component.").assertDoesNotExist()
        compose.onNodeWithText("9f2c41d7").assertExists()
    }
}
