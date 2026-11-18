package com.gardavo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.Card
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/**
 * Accepts the guard's pairing ticket and offers a retry after connection failure. [connectingTo] identifies
 * an attempt in progress.
 */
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

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Pair Watcher with Guarded Device",
                    style = MaterialTheme.typography.h5,
                    fontWeight = FontWeight.Bold,
                    // Wrap the title to preserve room for the pairing actions.
                    modifier = Modifier.weight(1f),
                )
                if (onBack != null) {
                    OutlinedButton(onClick = onBack) {
                        Text("Back to Home")
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth(), elevation = 4.dp) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Enter Pairing Ticket",
                        style = MaterialTheme.typography.subtitle1,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text =
                            "Paste the host:port:key:token ticket shown on the guarded device. The link is " +
                                "ready only after both devices prove their identities, and it is " +
                                "encrypted from then on.",
                        style = MaterialTheme.typography.body2,
                    )
                    OutlinedTextField(
                        value = ticketInput,
                        onValueChange = { ticketInput = it },
                        label = { Text("Ticket (host:port:key:token)") },
                        placeholder = { Text("192.168.1.25:8947:02a1b2…:c3d4e5…") },
                        singleLine = true,
                        visualTransformation =
                            if (showTicket) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                        trailingIcon = {
                            TextButton(onClick = { showTicket = !showTicket }) {
                                Text(if (showTicket) "Hide" else "Show")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { onConnectTicket(ticketInput) },
                        ) {
                            Text("Connect & Verify Peer")
                        }
                        if (ticketInput.isNotBlank()) {
                            OutlinedButton(
                                onClick = { ticketInput = "" },
                            ) {
                                Text("Clear")
                            }
                        }
                        if (onRetryConnection != null && (connectionError != null || peerAuthFailed || peerConnected)) {
                            OutlinedButton(onClick = onRetryConnection) {
                                Text("Retry Connection")
                            }
                        }
                    }

                    if (ticketError != null) {
                        Text(
                            text = "Ticket error: $ticketError",
                            color = MaterialTheme.colors.error,
                            style = MaterialTheme.typography.body2,
                        )
                    }
                    if (connectionError != null && !peerConnected) {
                        Text(
                            text = "Connection error: $connectionError",
                            color = MaterialTheme.colors.error,
                            style = MaterialTheme.typography.body2,
                        )
                        Text(
                            text =
                                "Check that the guarded device shows “Listening”, that both devices are on " +
                                    "the same network, and that the address and port match its ticket. " +
                                    "The watcher keeps retrying.",
                            style = MaterialTheme.typography.caption,
                        )
                    }
                    if (peerAuthFailed) {
                        Text(
                            text =
                                "Authentication failed: the guarded device refused this ticket, or it is not " +
                                    "the device the ticket names. Check that this is the current ticket " +
                                    "shown on the guarded device, then retry.",
                            color = MaterialTheme.colors.error,
                            style = MaterialTheme.typography.body2,
                        )
                    } else if (peerConnected && !peerVerified) {
                        Text(
                            text = "Socket connected — exchanging keys with the guarded peer…",
                            color = MaterialTheme.colors.primary,
                            style = MaterialTheme.typography.body2,
                        )
                    } else if (peerConnected && peerVerified) {
                        Text(
                            text = "Authenticated with guarded peer.",
                            color = MaterialTheme.colors.secondary,
                            style = MaterialTheme.typography.body2,
                            fontWeight = FontWeight.SemiBold,
                        )
                    } else if (connectingTo != null && connectionError == null && ticketError == null) {
                        Text(
                            text = "Connecting to $connectingTo…",
                            color = MaterialTheme.colors.primary,
                            style = MaterialTheme.typography.body2,
                        )
                    }
                }
            }
        }
    }
}
