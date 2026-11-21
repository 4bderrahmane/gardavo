package com.gardavo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PairingScreen(
    initialTicket: String = "",
    peerConnected: Boolean = false,
    peerVerified: Boolean = false,
    peerAuthFailed: Boolean = false,
    ticketError: String? = null,
    connectionError: String? = null,
    connectingTo: String? = null,
    onConnectTicket: (String) -> Unit = {},
    onRetryConnection: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    var ticketInput by rememberSaveable(initialTicket) { mutableStateOf(initialTicket) }

    // A ticket restored from an earlier attempt stays masked until the owner asks to see it.
    var showTicket by rememberSaveable(initialTicket) { mutableStateOf(initialTicket.isEmpty()) }
    val clipboardManager = LocalClipboardManager.current
    val unreachable = connectionError != null && !peerConnected

    ScreenColumn {
        ScreenHeader(title = "Pair with the guard", subtitle = "Enter the ticket shown on the guarded device.") {
            if (onBack != null) SecondaryButton("Back", onClick = onBack)
        }

        Section {
            OutlinedTextField(
                value = ticketInput,
                onValueChange = { ticketInput = it },
                label = { Text(TICKET_LABEL) },
                placeholder = { Text("host:port:key:token", style = CodeTextStyle) },
                singleLine = true,
                textStyle = CodeTextStyle,
                isError = ticketError != null || unreachable || peerAuthFailed,
                visualTransformation = if (showTicket) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onConnectTicket(ticketInput) }),
                trailingIcon = { QuietButton(if (showTicket) "Hide" else "Show", onClick = { showTicket = !showTicket }) },
                colors = gardavoFieldColors(),
                modifier = Modifier.fillMaxWidth().onEnterKey { onConnectTicket(ticketInput) },
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(
                    text = "Paste",
                    onClick = {
                        val pasted = runCatching { clipboardManager.getText()?.text?.trim() }.getOrNull()
                        if (!pasted.isNullOrEmpty()) ticketInput = pasted
                    },
                )
                if (ticketInput.isNotBlank()) SecondaryButton(text = "Clear", onClick = { ticketInput = "" })
                if (onRetryConnection != null && (connectionError != null || peerAuthFailed || peerConnected)) {
                    SecondaryButton(text = "Retry", onClick = onRetryConnection)
                }
            }
            PrimaryButton(text = "Connect", onClick = { onConnectTicket(ticketInput) })

            when {
                ticketError != null -> {
                    ErrorText("Ticket error: $ticketError")
                }

                peerAuthFailed -> {
                    ErrorText(
                        "Authentication failed: the guarded device refused this ticket, or it is not the device " +
                            "the ticket names. Check that this is its current ticket, then retry.",
                    )
                }

                unreachable -> {
                    ErrorText("Connection error: $connectionError")
                    Hint(
                        "Check that the guard shows “Listening”, that both devices share a network, and that " +
                            "the address and port match. The watcher keeps retrying.",
                    )
                }

                peerConnected && peerVerified -> {
                    StatusLine("Verified", Tone.SUCCESS)
                }

                peerConnected -> {
                    StatusLine("Exchanging keys…", Tone.NEUTRAL)
                }

                connectingTo != null -> {
                    StatusLine("Connecting to $connectingTo…", Tone.NEUTRAL)
                }
            }
        }

        Hint("The link opens only after both devices prove who they are, and it is encrypted from then on.")
    }
}

/** Label of the ticket field, also used by UI tests to find it. */
internal const val TICKET_LABEL = "Pairing ticket"
