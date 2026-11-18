package com.gardavo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.WatcherState
import com.gardavo.transport.PairingDetails

/** Shows peer reachability, heartbeat age, and whether the guard has confirmed a disarm request. */
@Composable
fun WatchingScreen(
    state: WatcherState,
    currentTimeMillis: Long,
    config: GuardConfig,
    pairingDetails: PairingDetails? = null,
    peerConnected: Boolean = false,
    peerVerified: Boolean = false,
    remoteDisarmPending: Boolean = false,
    connectionError: String? = null,
    onStartWatching: () -> Unit = {},
    onRequestDisarm: () -> Unit = {},
    onEditTicket: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    canDisarmPeer: Boolean = true,
    peerArmed: Boolean = true,
) {
    val linkLossTimeoutMillis = config.heartbeatMillis * config.missedHeartbeatThreshold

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
                    text = "Watcher Monitor",
                    style = MaterialTheme.typography.h5,
                    fontWeight = FontWeight.Bold,
                    // Let the title wrap before the watcher controls lose width.
                    modifier = Modifier.weight(1f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onEditTicket != null) {
                        OutlinedButton(onClick = onEditTicket) {
                            Text("Change Ticket")
                        }
                    }
                    if (onBack != null) {
                        OutlinedButton(onClick = onBack) {
                            Text("Leave")
                        }
                    }
                }
            }

            // Connection and authentication.
            Card(modifier = Modifier.fillMaxWidth(), elevation = 4.dp) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Link & Peer Verification",
                        style = MaterialTheme.typography.subtitle1,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (pairingDetails != null) {
                        Text(
                            text = "Peer endpoint: ${pairingDetails.host}:${pairingDetails.port}",
                            style = MaterialTheme.typography.caption,
                        )
                    }
                    val linkStatus =
                        when {
                            peerConnected && peerVerified -> "Connected & Authenticated (encrypted)"
                            peerConnected -> "Link connected — exchanging keys…"
                            pairingDetails == null -> "Demo link disconnected. Use Restore link to reconnect."
                            else -> "Disconnected — attempting to reconnect…"
                        }
                    val linkColor =
                        when {
                            peerConnected && peerVerified -> MaterialTheme.colors.secondary
                            peerConnected -> MaterialTheme.colors.primary
                            else -> MaterialTheme.colors.error
                        }
                    Text(
                        text = linkStatus,
                        color = linkColor,
                        style = MaterialTheme.typography.body2,
                        fontWeight = FontWeight.Medium,
                    )
                    if (!peerConnected && connectionError != null) {
                        Text(
                            text = connectionError,
                            color = MaterialTheme.colors.error,
                            style = MaterialTheme.typography.caption,
                        )
                    }
                }
            }

            // Pending disarm confirmation.
            if (remoteDisarmPending) {
                Card(modifier = Modifier.fillMaxWidth(), elevation = 6.dp) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Remote Disarm Unconfirmed",
                            style = MaterialTheme.typography.h6,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colors.error,
                        )
                        Text(
                            text =
                                "The local watcher siren was silenced, but the guarded device has not yet " +
                                    "confirmed that it disarmed. If the link was interrupted, restore connectivity " +
                                    "or enter the PIN directly on the guarded device.",
                            style = MaterialTheme.typography.body2,
                        )
                        Button(
                            onClick = onRequestDisarm,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Resend Remote Disarm Request")
                        }
                    }
                }
            }

            // Monitoring status.
            Card(modifier = Modifier.fillMaxWidth(), elevation = 6.dp) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    when (state) {
                        WatcherState.NotWatching -> {
                            Text(
                                text =
                                    if (remoteDisarmPending) {
                                        "Awaiting Disarm Confirmation"
                                    } else {
                                        "Waiting for Guarded Device to Arm"
                                    },
                                style = MaterialTheme.typography.h6,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colors.primary,
                            )
                            Text(
                                text =
                                    "Heartbeat deadline monitoring begins automatically as soon as the " +
                                        "guarded device finishes its countdown and sends its Arm " +
                                        "announcement.",
                                style = MaterialTheme.typography.body2,
                            )
                            OutlinedButton(
                                onClick = onStartWatching,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Start Heartbeat Timer Manually")
                            }
                        }

                        is WatcherState.Watching -> {
                            val sinceLastHeartbeatMillis =
                                (currentTimeMillis - state.lastHeartbeatAt).coerceAtLeast(0L)
                            Text(
                                text = if (peerArmed) "WATCHING — PEER ARMED" else "Monitoring heartbeats manually",
                                style = MaterialTheme.typography.h5,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colors.secondary,
                            )
                            Text(
                                text =
                                    "Last verified heartbeat: ${formatRemainingSeconds(sinceLastHeartbeatMillis)} ago",
                                style = MaterialTheme.typography.subtitle1,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text =
                                    "Heartbeat interval: ${config.heartbeatMillis / 1000}s • " +
                                        "Link-loss alarm threshold: ${linkLossTimeoutMillis / 1000}s " +
                                        "(${config.missedHeartbeatThreshold} missed heartbeats)",
                                style = MaterialTheme.typography.caption,
                            )
                            Button(
                                onClick = onRequestDisarm,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(if (canDisarmPeer) "Remote Disarm Guarded Device" else "Stop Monitoring")
                            }
                        }

                        is WatcherState.Alarm -> {
                            Text(
                                text = "Alarm active: ${state.reason.description()}",
                                style = MaterialTheme.typography.h6,
                                color = MaterialTheme.colors.error,
                            )
                        }
                    }
                }
            }
        }
    }
}
