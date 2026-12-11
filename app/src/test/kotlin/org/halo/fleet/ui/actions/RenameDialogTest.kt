package org.halo.fleet.ui.actions

import android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE
import android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
class RenameDialogTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `opening Rename agent focuses the title and asks for the keyboard`() {
        var open by mutableStateOf(false)
        val edit = TitleEdit(RootSummary(id = "1234567", role = "assistant", title = "Original", metadataVersion = "5"))
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                if (open) RenameDialog(edit, onSave = {}, onReload = {}, onDismiss = {})
            }
        }

        open = true
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)).assertIsFocused()
        val softInput = ShadowDialog.getLatestDialog().window!!.attributes.softInputMode
        assertEquals(SOFT_INPUT_STATE_VISIBLE, softInput and SOFT_INPUT_MASK_STATE)
    }
}
