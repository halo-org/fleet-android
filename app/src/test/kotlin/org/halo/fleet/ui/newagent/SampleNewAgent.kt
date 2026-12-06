package org.halo.fleet.ui.newagent

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import org.halo.fleet.ui.SampleConversation
import org.halo.fleet.ui.composer.ComposerAction
import org.halo.fleet.ui.composer.ComposerBar
import org.halo.fleet.ui.composer.Draft
import org.halo.fleet.ui.composer.ShortMessages

/** The new-agent page with its composer, as the app shows it, for screenshots. */
@Composable
fun SampleNewAgent(page: NewAgentPage = SampleRoles.page(SampleRoles.assistant), optionsOpen: Boolean = false) {
    NewAgentContent(page, {}, {}, optionsOpen = optionsOpen) { chips ->
        ComposerBar(
            draft = remember { Draft("new", TextFieldState(), mutableStateListOf()) },
            placeholder = "Describe your task…",
            action = ComposerAction.Send(enabled = false, chooseDelivery = false),
            enabled = true,
            sending = false,
            role = null,
            queued = emptyList(),
            messages = remember { ShortMessages() },
            images = SampleConversation.images,
            onSend = { _, _ -> },
            onInterrupt = {},
            onAttach = {},
            onRetry = {},
            onRemove = {},
            chips = chips,
        )
    }
}
