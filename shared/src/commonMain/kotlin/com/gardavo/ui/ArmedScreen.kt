package com.gardavo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.gardavo.engine.DeviceSnapshot
import com.gardavo.engine.GuardedState

/**
 * Any interaction in [GuardedState.Armed] reports an input trigger through [onInteraction] and opens the PIN
 * grace window.
 */
@Composable
fun ArmedScreen(
    snapshot: DeviceSnapshot = DeviceSnapshot(onExternalPower = null, attachedDevices = emptySet()),
    peerConnected: Boolean = false,
    peerVerified: Boolean = false,
    onInteraction: () -> Unit = {},
) {
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onInteraction,
                ).padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            elevation = 8.dp,
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "DEVICE ARMED",
                    style = MaterialTheme.typography.h4,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colors.secondary,
                )
                Text(
                    text =
                        "Gardavo is actively monitoring power, attached peripherals, input, and motion. " +
                            "Any interaction opens the PIN grace window.",
                    style = MaterialTheme.typography.body1,
                    textAlign = TextAlign.Center,
                )
                val powerSummary =
                    when (snapshot.onExternalPower) {
                        true -> "External power connected"
                        false -> "Running on battery"
                        null -> "Power sensor N/A"
                    }
                Text(
                    text = "Baseline: $powerSummary • ${snapshot.attachedDevices.size} USB peripheral(s)",
                    style = MaterialTheme.typography.caption,
                )
                Text(
                    text =
                        when {
                            peerConnected && peerVerified -> "Watcher link: Connected & sending encrypted heartbeats"
                            peerConnected -> "Watcher link: Connected (awaiting verification)"
                            else -> "Watcher link: Offline (local guard active)"
                        },
                    style = MaterialTheme.typography.caption,
                    color =
                        if (peerConnected && peerVerified) {
                            MaterialTheme.colors.secondary
                        } else {
                            MaterialTheme.colors.primary
                        },
                )
                Button(
                    onClick = onInteraction,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Unlock / Enter PIN")
                }
            }
        }
    }
}
