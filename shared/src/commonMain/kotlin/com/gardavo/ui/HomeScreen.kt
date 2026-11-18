package com.gardavo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.Card
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Role selection and this device's public fingerprint. */
@Composable
fun HomeScreen(
    onGuard: () -> Unit,
    onWatch: () -> Unit,
    onOpenDemo: (() -> Unit)? = null,
    deviceFingerprint: String? = null,
    identityError: String? = null,
) {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "Gardavo",
            style = MaterialTheme.typography.h4,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colors.primary,
        )
        Text(
            text = "Two-device anti-theft guard with encrypted heartbeats and tamper detection",
            style = MaterialTheme.typography.body1,
        )
        Spacer(modifier = Modifier.height(8.dp))

        Card(
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            elevation = 4.dp,
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Guarded Device",
                    style = MaterialTheme.typography.h6,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text =
                        "Leave this device under protection. After a countdown, it snapshots power and USB " +
                            "peripherals, watches for input or motion, and opens a short PIN grace window before " +
                            "sounding the siren.",
                    style = MaterialTheme.typography.body2,
                )
                Button(
                    onClick = onGuard,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Guard this device")
                }
            }
        }

        Card(
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            elevation = 4.dp,
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Watcher Device",
                    style = MaterialTheme.typography.h6,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text =
                        "Carry this device with you. It receives encrypted heartbeats and trigger alerts over " +
                            "the LAN link, sounds an immediate alarm on tamper or link loss, and can request " +
                            "remote disarm.",
                    style = MaterialTheme.typography.body2,
                )
                Button(
                    onClick = onWatch,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Watch the other device")
                }
            }
        }

        if (onOpenDemo != null) {
            Row(
                modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                OutlinedButton(
                    onClick = onOpenDemo,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Open Two-Panel Interactive Demo")
                }
            }
        }

        if (deviceFingerprint != null) {
            Text(
                text = "Device ID: ${deviceFingerprint.chunked(DEVICE_ID_GROUP).joinToString(" ")}",
                style = MaterialTheme.typography.caption,
            )
        } else if (identityError != null) {
            Text(
                text = identityError,
                style = MaterialTheme.typography.caption,
                color = MaterialTheme.colors.error,
            )
        }
    }
}

private const val DEVICE_ID_GROUP = 4
