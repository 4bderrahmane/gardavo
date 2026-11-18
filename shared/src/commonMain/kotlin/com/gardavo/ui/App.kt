package com.gardavo.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.gardavo.engine.Role
import com.gardavo.platform.AlarmPlayer
import com.gardavo.platform.NoOpAlarmPlayer
import com.gardavo.platform.NoOpSessionKeepAlive
import com.gardavo.platform.SessionKeepAlive
import com.gardavo.protocol.IdentityStore
import com.gardavo.protocol.InMemoryIdentityStore
import com.gardavo.sensors.Sensors
import com.gardavo.sensors.SimulatedSensors
import com.gardavo.session.AppSessionController
import com.gardavo.session.AppSessionStore
import com.gardavo.transport.LanAddressProvider
import com.gardavo.transport.LoopbackLanAddressProvider

/** Shared entry point for the Android activity and desktop window. */
@Composable
fun App(
    sensors: Sensors = SimulatedSensors(),
    alarmPlayer: AlarmPlayer = NoOpAlarmPlayer,
    keepAlive: SessionKeepAlive = NoOpSessionKeepAlive,
    lanAddressProvider: LanAddressProvider = LoopbackLanAddressProvider,
    identityStore: IdentityStore = remember { InMemoryIdentityStore() },
) {
    val controller =
        remember(sensors, alarmPlayer, keepAlive, lanAddressProvider) {
            AppSessionStore.getOrCreate(
                sensors = sensors,
                alarmPlayer = alarmPlayer,
                keepAlive = keepAlive,
                lanAddressProvider = lanAddressProvider,
                identityStore = identityStore,
            )
        }
    App(controller = controller)
}

/** Uses the supplied controller to select the current role screen. */
@Composable
fun App(controller: AppSessionController) {
    val selectedRole by controller.selectedRole.collectAsState()
    val runtime by controller.runtime.collectAsState()
    val transport by controller.transport.collectAsState()
    val pairingDetails by controller.pairingDetails.collectAsState()
    val setupError by controller.setupError.collectAsState()
    val serverReady by controller.serverReady.collectAsState()
    val deviceFingerprint by controller.deviceFingerprint.collectAsState()
    val identityError by controller.identityError.collectAsState()

    GardavoTheme(modifier = Modifier.fillMaxSize()) {
        when (selectedRole) {
            null -> {
                HomeScreen(
                    onGuard = controller::startGuardedSession,
                    onWatch = controller::startWatcherSession,
                    deviceFingerprint = deviceFingerprint,
                    identityError = identityError,
                )
            }

            Role.GUARDED -> {
                val activeRuntime = runtime
                val activeTransport = transport
                if (activeRuntime != null && activeTransport != null) {
                    GuardedRoleContent(
                        runtime = activeRuntime,
                        sensors = controller.currentSensors,
                        transport = activeTransport,
                        pairingDetails = pairingDetails,
                        serverReady = serverReady,
                        setupError = setupError,
                        onUpdateTimings = controller::updateTimings,
                        onRegenerateTicket = controller::regenerateGuardedTicket,
                        onRetryListener = controller::startGuardedSession,
                        onBack = controller::leaveSession,
                    )
                }
            }

            Role.WATCHER -> {
                WatcherRoleContent(
                    runtime = runtime,
                    transport = transport,
                    pairingDetails = pairingDetails,
                    requireTicketPairing = true,
                    ticketError = setupError,
                    onConnectTicket = { ticket -> controller.connectWatcherTicket(ticket) },
                    onRetryConnection = controller::retryWatcherConnection,
                    onEditTicket = controller::editWatcherTicket,
                    onBack = controller::leaveSession,
                )
            }
        }
    }
}
