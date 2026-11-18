package com.gardavo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.Card
import androidx.compose.material.MaterialTheme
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.gardavo.engine.Role
import com.gardavo.engine.TriggerReason

/** Shows the trigger on either device. The guard accepts a PIN and the watcher can request remote disarm. */
@Composable
fun AlarmScreen(
    role: Role = Role.GUARDED,
    reason: TriggerReason = TriggerReason.INPUT,
    audioAvailable: Boolean = true,
    peerConnected: Boolean = true,
    onSubmitPin: (String) -> Unit = {},
    onRequestDisarm: () -> Unit = {},
    canDisarmPeer: Boolean = true,
) {
    var pinInput by rememberSaveable(reason) { mutableStateOf("") }
    var showPin by rememberSaveable { mutableStateOf(false) }
    var attemptedWrongPin by rememberSaveable(reason) { mutableStateOf(false) }

    Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            elevation = 10.dp,
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "SIREN ALARM ACTIVE",
                    style = MaterialTheme.typography.h4,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colors.error,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "Trigger: ${reason.description()}",
                    style = MaterialTheme.typography.h6,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )

                if (!audioAvailable) {
                    Text(
                        text = "Audio output line unavailable on this device — visual alarm is active.",
                        color = MaterialTheme.colors.primary,
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                    )
                }

                when (role) {
                    Role.GUARDED -> {
                        Text(
                            text = "Enter the session PIN to silence the siren and disarm.",
                            style = MaterialTheme.typography.body2,
                            textAlign = TextAlign.Center,
                        )
                        OutlinedTextField(
                            value = pinInput,
                            onValueChange = { pinInput = it },
                            label = { Text("Disarm PIN") },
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
                        if (attemptedWrongPin) {
                            Text(
                                text = "Incorrect PIN — alarm remains active.",
                                color = MaterialTheme.colors.error,
                                style = MaterialTheme.typography.body2,
                                textAlign = TextAlign.Center,
                            )
                        }
                        Button(
                            onClick = {
                                val candidate = pinInput.trim()
                                if (candidate.isNotEmpty()) {
                                    attemptedWrongPin = true
                                    pinInput = ""
                                    onSubmitPin(candidate)
                                } else {
                                    attemptedWrongPin = true
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Disarm with PIN")
                        }
                    }

                    Role.WATCHER -> {
                        Text(
                            text =
                                if (!canDisarmPeer) {
                                    "The manual heartbeat timer expired before the guard announced a session."
                                } else if (peerConnected) {
                                    "Peer link is connected. Pressing disarm will silence this watcher and " +
                                        "send an encrypted disarm request to the guarded device."
                                } else {
                                    "Peer link is currently disconnected. Pressing disarm will silence this " +
                                        "watcher locally and mark remote disarm as unconfirmed until the " +
                                        "guarded device confirms it."
                                },
                            style = MaterialTheme.typography.body2,
                            textAlign = TextAlign.Center,
                        )
                        Button(
                            onClick = onRequestDisarm,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                if (!canDisarmPeer) {
                                    "Silence Watcher"
                                } else if (peerConnected) {
                                    "Silence & Disarm Guarded Device"
                                } else {
                                    "Silence Locally & Request Disarm"
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
