package com.gardavo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Divider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.gardavo.engine.GuardedState
import com.gardavo.engine.Role
import com.gardavo.engine.WatcherState
import com.gardavo.protocol.HandshakeFailure
import com.gardavo.runtime.GuardRuntime
import com.gardavo.sensors.Sensors
import com.gardavo.session.LinkSide
import com.gardavo.transport.Transport

@Composable
fun GuardedRoleContent(
    runtime: GuardRuntime,
    sensors: Sensors,
    transport: Transport,
    link: LinkSetup? = null,
    onOpenSettings: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    val state by runtime.guardedState.collectAsState()
    val config by runtime.config.collectAsState()
    val currentTimeMillis by runtime.currentTimeMillis.collectAsState()
    val peerConnected by transport.connected.collectAsState()
    val peerVerified by runtime.peerVerified.collectAsState()
    val peerAuthFailed by runtime.peerAuthFailed.collectAsState()
    val securityFailure by transport.securityFailure.collectAsState()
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
            GuardedState.Idle -> {
                GuardedSetupScreen(
                    config = config,
                    link = link,
                    peerConnected = peerConnected,
                    peerVerified = peerVerified,
                    peerAuthFailed = peerAuthFailed,
                    securityFailure = securityFailure,
                    connectionError = connectionError,
                    onArmWithPin = runtime::requestArm,
                    hasInputMonitor = sensors.inputMonitor != null,
                    onOpenSettings = onOpenSettings,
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
                val inputCoverage by runtime.inputCoverage.collectAsState()
                ArmedScreen(
                    inputCoverage = inputCoverage,
                    snapshot = current.snapshot,
                    triggers = config.triggers,
                    peerConnected = peerConnected,
                    peerVerified = peerVerified,
                    watcherName = link?.peerName,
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

@Composable
fun WatcherRoleContent(
    runtime: GuardRuntime,
    transport: Transport,
    link: LinkSetup? = null,
    onOpenSettings: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    val state by runtime.watcherState.collectAsState()
    val config by runtime.config.collectAsState()
    val currentTimeMillis by runtime.currentTimeMillis.collectAsState()
    val peerConnected by transport.connected.collectAsState()
    val peerVerified by runtime.peerVerified.collectAsState()
    val peerAuthFailed by runtime.peerAuthFailed.collectAsState()
    val securityFailure by transport.securityFailure.collectAsState()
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
                val notPaired = current == WatcherState.NotWatching && !peerVerified && !remoteDisarmPending
                val connectionDown = connectionError != null || peerAuthFailed || !peerConnected
                when {
                    link != null && link.side == LinkSide.LISTENER && notPaired -> {
                        WatcherCodeScreen(
                            link = link,
                            peerConnected = peerConnected,
                            peerVerified = peerVerified,
                            peerAuthFailed = peerAuthFailed,
                            securityFailure = securityFailure,
                            onOpenSettings = onOpenSettings,
                            onBack = onBack,
                        )
                    }

                    // A device reconnecting to its paired device has no code to show, so it stays on the watching screen.
                    link != null && link.side == LinkSide.CONNECTOR && link.pairingDetails != null && notPaired &&
                        (link.setupError != null || connectionDown) -> {
                        val details = link.pairingDetails
                        PairingScreen(
                            codeScanner = link.codeScanner,
                            joiningAs = Role.WATCHER,
                            initialCode = details.toPairingCode(),
                            peerConnected = peerConnected,
                            peerVerified = peerVerified,
                            peerAuthFailed = peerAuthFailed,
                            securityFailure = securityFailure,
                            peerName = link.peerName ?: details.listenerName,
                            codeError = link.setupError,
                            connectionError = connectionError,
                            viaRelay = details.relay != null,
                            connectingTo = "${details.host}:${details.port}",
                            onConnectCode = link.onConnectCode,
                            onRetryConnection = link.onRetryConnection,
                            onBack = onBack,
                        )
                    }

                    else -> {
                        val connector = link?.side == LinkSide.CONNECTOR
                        val fromCode = connector && link.pairingDetails != null
                        // This screen follows a verified link, so the connector reconnects on identity alone and stops
                        // at any refusal. Only a silent guard is retried, so it is not shown as one.
                        val refusal =
                            securityFailure
                                ?.takeIf { failure -> peerAuthFailed && connector && failure != HandshakeFailure.NO_ANSWER }
                                ?.let { failure ->
                                    val guardName = link?.peerName ?: link?.pairedDevice?.name ?: "The ${Role.GUARDED.deviceName}"
                                    knownPeerRefusalText(guardName, failure)
                                }
                        WatchingScreen(
                            state = current,
                            currentTimeMillis = currentTimeMillis,
                            config = config,
                            guardName = link?.peerName,
                            guardAddress = link?.takeIf { connector }?.connectAddress,
                            peerConnected = peerConnected,
                            peerVerified = peerVerified,
                            remoteDisarmPending = remoteDisarmPending,
                            connectionError = connectionError,
                            refusal = refusal,
                            onStartWatching = runtime::startWatching,
                            peerArmed = session?.armed == true,
                            canDisarmPeer = session != null,
                            onRequestDisarm = { runtime.requestDisarm(session?.id) },
                            onChangeCode = link?.onChangeCode?.takeIf { fromCode },
                            onBack = onBack,
                        )
                    }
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
private fun NotificationBanner(text: String, onDismiss: () -> Unit) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ErrorText(text = text, modifier = Modifier.weight(1f))
            SecondaryButton(text = "Dismiss", onClick = onDismiss)
        }
        Divider(color = GardavoTheme.colors.border)
    }
}
