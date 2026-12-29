package org.halo.fleet.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import org.halo.fleet.ui.composer.ComposerAction
import org.halo.fleet.ui.composer.ComposerBar
import org.halo.fleet.ui.composer.DeliveryMenu
import org.halo.fleet.ui.composer.Draft
import org.halo.fleet.ui.composer.ShortMessages

@Composable
internal fun DraftComposer() = ComposerBar(
    draft = remember { Draft("7", TextFieldState("Let’s start with the API."), mutableStateListOf()) },
    placeholder = "Send a message…",
    action = ComposerAction.Send(enabled = true, chooseDelivery = false),
    enabled = true,
    sending = false,
    role = "Assistant",
    queued = emptyList(),
    messages = remember { ShortMessages() },
    images = SampleConversation.images,
    onSend = { _, _ -> },
    onInterrupt = {},
    onAttach = {},
    onRetry = {},
    onRemove = {},
    menu = remember { DeliveryMenu() },
)
