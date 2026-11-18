package com.gardavo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Card
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gardavo.engine.GuardedState
import com.gardavo.engine.Role
import com.gardavo.engine.WatcherState
import com.gardavo.runtime.GuardRuntime
import com.gardavo.sensors.Sensors
import com.gardavo.transport.PairingDetails
import com.gardavo.transport.Transport

/** Selects a guarded screen from the runtime's [GuardedState]. */
@Composable
fun GuardedRoleContent(
    runtime: GuardRuntime,
    sensors: Sensors,
    transport: Transport,
    pairingDetails: PairingDetails? = null,
    serverReady: Boolean = true,
    setupError: String? = null,
    onUpdateTimings: ((countdownMillis: Long, graceMillis: Long) -> Unit)? = null,
    onRegenerateTicket: (() -> Unit)? = null,
    onRetryListener: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    val state by runtime.guardedState.collectAsState()
    val config by runtime.config.collectAsState()
    val currentTimeMillis by runtime.currentTimeMillis.collectAsState()
    val peerConnected by transport.connected.collectAsState()
    val peerVerified by runtime.peerVerified.collectAsState()
    val peerAuthFailed by runtime.peerAuthFailed.collectAsState()
    val audioAvailable by runtime.audioAvailable.collectAsState()
    val notification by runtime.lastNotification.collectAsState()

    Column(modifier = Modifier.fillMaxSize()) {
        if (notification != null) {
            NotificationBanner(
                text = notification.orEmpty(),
                onDismiss = runtime::dismissNotification,
            )
        }
        when (val current = state) {
            GuardedState.Idle -> {
                GuardedSetupScreen(
                    config = config,
                    pairingDetails = pairingDetails,
                    serverReady = serverReady,
                    peerConnected = peerConnected,
                    peerVerified = peerVerified,
                    peerAuthFailed = peerAuthFailed,
                    setupError = setupError,
                    onArmWithPin = runtime::requestArm,
                    onUpdateTimings = onUpdateTimings,
                    onRegenerateTicket = onRegenerateTicket,
                    onRetryListener = onRetryListener,
                    onBack = onBack,
                )
            }

            is GuardedState.Arming -> {
                CountdownScreen(
                    state = current,
                    currentTimeMillis = currentTimeMillis,
                    config = config,
                    onCancelArming = runtime::cancelArming,
                )
            }

            is GuardedState.Armed -> {
                ArmedScreen(
                    snapshot = current.snapshot,
                    peerConnected = peerConnected,
                    peerVerified = peerVerified,
                    onInteraction = sensors::reportInput,
                )
            }

            is GuardedState.Suspicious -> {
                GracePinScreen(
                    state = current,
                    currentTimeMillis = currentTimeMillis,
                    config = config,
                    onSubmitPin = runtime::submitPin,
                )
            }

            is GuardedState.Alarm -> {
                AlarmScreen(
                    role = Role.GUARDED,
                    reason = current.reason,
                    audioAvailable = audioAvailable,
                    peerConnected = peerConnected,
                    onSubmitPin = runtime::submitPin,
                )
            }
        }
    }
}

/**
 * Shows [PairingScreen] until authentication, then selects [WatchingScreen] or [AlarmScreen] from the watcher
 * state.
 */
@Composable
fun WatcherRoleContent(
    runtime: GuardRuntime?,
    transport: Transport?,
    pairingDetails: PairingDetails? = null,
    requireTicketPairing: Boolean = true,
    ticketError: String? = null,
    onConnectTicket: (String) -> Unit = {},
    onRetryConnection: (() -> Unit)? = null,
    onEditTicket: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    if (runtime == null || transport == null) {
        PairingScreen(
            initialTicket = pairingDetails?.toPairingTicket().orEmpty(),
            peerConnected = false,
            peerVerified = false,
            peerAuthFailed = false,
            ticketError = ticketError,
            connectionError = null,
            onConnectTicket = onConnectTicket,
            onRetryConnection = onRetryConnection,
            onBack = onBack,
        )
        return
    }

    val state by runtime.watcherState.collectAsState()
    val config by runtime.config.collectAsState()
    val currentTimeMillis by runtime.currentTimeMillis.collectAsState()
    val peerConnected by transport.connected.collectAsState()
    val peerVerified by runtime.peerVerified.collectAsState()
    val peerAuthFailed by runtime.peerAuthFailed.collectAsState()
    val remoteDisarmPending by runtime.remoteDisarmPending.collectAsState()
    val session = runtime.watchedSession.collectAsState().value
    val audioAvailable by runtime.audioAvailable.collectAsState()
    val notification by runtime.lastNotification.collectAsState()
    val connectionError by transport.lastError.collectAsState()

    Column(modifier = Modifier.fillMaxSize()) {
        if (notification != null) {
            NotificationBanner(
                text = notification.orEmpty(),
                onDismiss = runtime::dismissNotification,
            )
        }
        when (val current = state) {
            WatcherState.NotWatching,
            is WatcherState.Watching,
            -> {
                val showTicketSetup =
                    requireTicketPairing &&
                        current == WatcherState.NotWatching &&
                        !peerVerified &&
                        !remoteDisarmPending &&
                        (ticketError != null || connectionError != null || peerAuthFailed || !peerConnected)
                if (showTicketSetup) {
                    PairingScreen(
                        initialTicket = pairingDetails?.toPairingTicket().orEmpty(),
                        peerConnected = peerConnected,
                        peerVerified = peerVerified,
                        peerAuthFailed = peerAuthFailed,
                        ticketError = ticketError,
                        connectionError = connectionError,
                        connectingTo = pairingDetails?.let { "${it.host}:${it.port}" },
                        onConnectTicket = onConnectTicket,
                        onRetryConnection = onRetryConnection,
                        onBack = onBack,
                    )
                } else {
                    WatchingScreen(
                        state = current,
                        currentTimeMillis = currentTimeMillis,
                        config = config,
                        pairingDetails = pairingDetails,
                        peerConnected = peerConnected,
                        peerVerified = peerVerified,
                        remoteDisarmPending = remoteDisarmPending,
                        connectionError = connectionError,
                        onStartWatching = runtime::startWatching,
                        peerArmed = session?.armed == true,
                        canDisarmPeer = session != null,
                        onRequestDisarm = { runtime.requestDisarm(session?.id) },
                        onEditTicket = onEditTicket,
                        onBack = onBack,
                    )
                }
            }

            is WatcherState.Alarm -> {
                AlarmScreen(
                    role = Role.WATCHER,
                    reason = current.reason,
                    audioAvailable = audioAvailable,
                    peerConnected = peerConnected,
                    canDisarmPeer = session != null,
                    onRequestDisarm = { runtime.requestDisarm(session?.id) },
                )
            }
        }
    }
}

@Composable
private fun NotificationBanner(
    text: String,
    onDismiss: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        elevation = 4.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.body2,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colors.error,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss) {
                Text("Dismiss")
            }
        }
    }
}
