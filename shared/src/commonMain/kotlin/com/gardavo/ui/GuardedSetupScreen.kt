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
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.gardavo.engine.GuardConfig
import com.gardavo.transport.PairingDetails

private val COUNTDOWN_PRESETS_MILLIS = listOf(3_000L, 5_000L, 10_000L, 20_000L)
private val GRACE_PRESETS_MILLIS = listOf(4_000L, 8_000L, 15_000L, 30_000L)

/**
 * Configures timing and PIN before arming. A failed listener exposes [setupError] and can be restarted
 * through [onRetryListener].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GuardedSetupScreen(
    config: GuardConfig,
    pairingDetails: PairingDetails?,
    serverReady: Boolean,
    peerConnected: Boolean,
    peerVerified: Boolean,
    peerAuthFailed: Boolean,
    setupError: String?,
    onArmWithPin: (String) -> Unit,
    onUpdateTimings: ((countdownMillis: Long, graceMillis: Long) -> Unit)? = null,
    onRegenerateTicket: (() -> Unit)? = null,
    onRetryListener: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    var pinInput by rememberSaveable { mutableStateOf("") }
    var showPin by rememberSaveable { mutableStateOf(false) }
    var revealTicketSecret by rememberSaveable { mutableStateOf(false) }
    var pinError by rememberSaveable { mutableStateOf<String?>(null) }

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
                    text = "Guarded Setup",
                    style = MaterialTheme.typography.h5,
                    fontWeight = FontWeight.Bold,
                    // Let the title wrap so the action buttons fit on narrow screens.
                    modifier = Modifier.weight(1f),
                )
                if (onBack != null) {
                    OutlinedButton(onClick = onBack) {
                        Text("Back to Home")
                    }
                }
            }

            // Pairing and link status.
            Card(modifier = Modifier.fillMaxWidth(), elevation = 4.dp) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Watcher Pairing & Link Status",
                        style = MaterialTheme.typography.subtitle1,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val listenerFailed = setupError != null && !serverReady
                    val statusText =
                        when {
                            listenerFailed -> {
                                "Listener failed to start — a watcher cannot connect yet."
                            }

                            peerConnected && peerVerified -> {
                                "Peer authenticated — Watcher proved its identity; the link is encrypted."
                            }

                            peerAuthFailed -> {
                                "Peer rejected — A device tried to connect without the current ticket."
                            }

                            peerConnected -> {
                                "Link connected — Verifying the peer…"
                            }

                            pairingDetails != null && !serverReady -> {
                                "Starting local WebSocket listener…"
                            }

                            pairingDetails != null -> {
                                "Listening on ${pairingDetails.host}:${pairingDetails.port} — Waiting for watcher…"
                            }

                            else -> {
                                "Demo link disconnected. Use Restore link to reconnect."
                            }
                        }
                    val statusColor =
                        when {
                            listenerFailed -> MaterialTheme.colors.error
                            peerConnected && peerVerified -> MaterialTheme.colors.secondary
                            peerAuthFailed -> MaterialTheme.colors.error
                            else -> MaterialTheme.colors.primary
                        }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.body2,
                        color = statusColor,
                        fontWeight = FontWeight.Medium,
                    )

                    if (pairingDetails != null) {
                        val fullTicket = pairingDetails.toPairingTicket()
                        val displayedTicket =
                            if (revealTicketSecret) {
                                fullTicket
                            } else {
                                pairingDetails.toMaskedTicket()
                            }
                        Text(
                            text = "LAN Address: ${pairingDetails.host}   •   Port: ${pairingDetails.port}",
                            style = MaterialTheme.typography.caption,
                        )
                        if (pairingDetails.host == PairingDetails.DEFAULT_HOST) {
                            Text(
                                text =
                                    "No LAN address was found. This ticket only works for a watcher " +
                                        "running on this same machine.",
                                style = MaterialTheme.typography.caption,
                                color = MaterialTheme.colors.error,
                            )
                        }
                        SelectionContainer {
                            Text(
                                text = displayedTicket,
                                style = MaterialTheme.typography.body2,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { revealTicketSecret = !revealTicketSecret },
                            ) {
                                Text(if (revealTicketSecret) "Hide Ticket Token" else "Reveal Full Ticket")
                            }
                            if (onRegenerateTicket != null) {
                                TextButton(
                                    onClick = onRegenerateTicket,
                                ) {
                                    Text("New Ticket")
                                }
                            }
                        }
                        Text(
                            text =
                                "Reveal the ticket where nobody else can see the screen, then enter all of it " +
                                    "on the watcher device.",
                            style = MaterialTheme.typography.caption,
                        )
                    }

                    if (setupError != null) {
                        Text(
                            text = setupError,
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.error,
                        )
                        if (onRetryListener != null) {
                            OutlinedButton(onClick = onRetryListener) {
                                Text("Restart Listener")
                            }
                        }
                    }
                }
            }

            // Session timing.
            if (onUpdateTimings != null) {
                Card(modifier = Modifier.fillMaxWidth(), elevation = 4.dp) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Session Timings",
                            style = MaterialTheme.typography.subtitle1,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Arming countdown: ${config.countdownMillis / 1000}s",
                            style = MaterialTheme.typography.body2,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (preset in COUNTDOWN_PRESETS_MILLIS) {
                                val selected = config.countdownMillis == preset
                                if (selected) {
                                    Button(onClick = { onUpdateTimings(preset, config.graceMillis) }) {
                                        Text("${preset / 1000}s")
                                    }
                                } else {
                                    OutlinedButton(onClick = { onUpdateTimings(preset, config.graceMillis) }) {
                                        Text("${preset / 1000}s")
                                    }
                                }
                            }
                        }
                        Text(
                            text = "PIN grace window: ${config.graceMillis / 1000}s",
                            style = MaterialTheme.typography.body2,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (preset in GRACE_PRESETS_MILLIS) {
                                val selected = config.graceMillis == preset
                                if (selected) {
                                    Button(onClick = { onUpdateTimings(config.countdownMillis, preset) }) {
                                        Text("${preset / 1000}s")
                                    }
                                } else {
                                    OutlinedButton(onClick = { onUpdateTimings(config.countdownMillis, preset) }) {
                                        Text("${preset / 1000}s")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // PIN and arming.
            Card(modifier = Modifier.fillMaxWidth(), elevation = 4.dp) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Set Disarm PIN & Arm",
                        style = MaterialTheme.typography.subtitle1,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text =
                            "Choose a PIN for this guard session. Once the countdown starts, the active PIN " +
                                "cannot be changed until the device is disarmed.",
                        style = MaterialTheme.typography.body2,
                    )
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = {
                            pinInput = it
                            pinError = null
                        },
                        label = { Text("Session PIN") },
                        singleLine = true,
                        visualTransformation =
                            if (showPin) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                        trailingIcon = {
                            TextButton(onClick = { showPin = !showPin }) {
                                Text(if (showPin) "Hide" else "Show")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (pinError != null) {
                        Text(
                            text = pinError.orEmpty(),
                            color = MaterialTheme.colors.error,
                            style = MaterialTheme.typography.body2,
                        )
                    }
                    Button(
                        onClick = {
                            val trimmed = pinInput.trim()
                            if (trimmed.length < 4) {
                                pinError = "Enter a PIN with at least 4 characters."
                            } else {
                                pinError = null
                                // Clear the input so returning to setup cannot reveal the previous PIN.
                                pinInput = ""
                                showPin = false
                                onArmWithPin(trimmed)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Start ${config.countdownMillis / 1000}s Arming Countdown")
                    }
                }
            }
        }
    }
}
