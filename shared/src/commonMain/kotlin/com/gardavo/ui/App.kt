package com.gardavo.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.gardavo.engine.Role
import com.gardavo.platform.AlarmPlayer
import com.gardavo.platform.CodeScanner
import com.gardavo.platform.ComposeSystemThemeSource
import com.gardavo.platform.DefaultDeviceNameProvider
import com.gardavo.platform.DeviceNameProvider
import com.gardavo.platform.NoOpAlarmPlayer
import com.gardavo.platform.NoOpScreenLocker
import com.gardavo.platform.NoOpSessionKeepAlive
import com.gardavo.platform.NoOpSystemBars
import com.gardavo.platform.ScreenLocker
import com.gardavo.platform.SessionKeepAlive
import com.gardavo.platform.SystemBars
import com.gardavo.platform.SystemThemeSource
import com.gardavo.platform.UnavailableCodeScanner
import com.gardavo.protocol.IdentityStore
import com.gardavo.protocol.InMemoryIdentityStore
import com.gardavo.sensors.Sensors
import com.gardavo.sensors.SimulatedSensors
import com.gardavo.session.AppSessionController
import com.gardavo.session.AppSessionStore
import com.gardavo.session.InMemoryPeerStore
import com.gardavo.session.InMemorySettingsStore
import com.gardavo.session.LinkSide
import com.gardavo.session.PeerStore
import com.gardavo.session.SettingsStore
import com.gardavo.transport.LanAddressProvider
import com.gardavo.transport.LoopbackLanAddressProvider

@Composable
fun App(
    sensors: Sensors = SimulatedSensors(),
    alarmPlayer: AlarmPlayer = NoOpAlarmPlayer,
    keepAlive: SessionKeepAlive = NoOpSessionKeepAlive,
    screenLocker: ScreenLocker = NoOpScreenLocker,
    lanAddressProvider: LanAddressProvider = LoopbackLanAddressProvider,
    deviceNameProvider: DeviceNameProvider = DefaultDeviceNameProvider,
    identityStore: IdentityStore = remember { InMemoryIdentityStore() },
    settingsStore: SettingsStore = remember { InMemorySettingsStore() },
    peerStore: PeerStore = remember { InMemoryPeerStore() },
    systemBars: SystemBars = NoOpSystemBars,
    systemTheme: SystemThemeSource = ComposeSystemThemeSource,
    codeScanner: CodeScanner = UnavailableCodeScanner,
    onOpenDemo: (() -> Unit)? = null,
) {
    val controller =
        remember(sensors, alarmPlayer, keepAlive, screenLocker, lanAddressProvider, deviceNameProvider) {
            AppSessionStore.getOrCreate(
                sensors = sensors,
                alarmPlayer = alarmPlayer,
                keepAlive = keepAlive,
                lanAddressProvider = lanAddressProvider,
                screenLocker = screenLocker,
                identityStore = identityStore,
                settingsStore = settingsStore,
                peerStore = peerStore,
                deviceNameProvider = deviceNameProvider,
            )
        }
    App(
        controller = controller,
        systemBars = systemBars,
        systemTheme = systemTheme,
        codeScanner = codeScanner,
        onOpenDemo = onOpenDemo,
    )
}

@Composable
fun App(
    controller: AppSessionController,
    systemBars: SystemBars = NoOpSystemBars,
    systemTheme: SystemThemeSource = ComposeSystemThemeSource,
    codeScanner: CodeScanner = UnavailableCodeScanner,
    onOpenDemo: (() -> Unit)? = null,
) {
    val selectedRole by controller.selectedRole.collectAsState()
    val codeEntryOpen by controller.codeEntryOpen.collectAsState()
    val linkSide by controller.linkSide.collectAsState()
    val pairingCodeOpen by controller.pairingCodeOpen.collectAsState()
    val pairingCodeExpired by controller.pairingCodeExpired.collectAsState()
    val peerName by controller.peerName.collectAsState()
    val settingsOpen by controller.settingsOpen.collectAsState()
    val settings by controller.config.collectAsState()
    val settingsError by controller.settingsError.collectAsState()
    val appearance by controller.appearance.collectAsState()
    val relayEndpoint by controller.relayEndpoint.collectAsState()
    val runtime by controller.runtime.collectAsState()
    val transport by controller.transport.collectAsState()
    val pairingDetails by controller.pairingDetails.collectAsState()
    val setupError by controller.setupError.collectAsState()
    val serverReady by controller.serverReady.collectAsState()
    val deviceFingerprint by controller.deviceFingerprint.collectAsState()
    val identityError by controller.identityError.collectAsState()
    val pairedDevice by controller.pairedDevice.collectAsState()
    val peerStoreError by controller.peerStoreError.collectAsState()

    // Reconnects to the paired device when the app starts. The controller does this once, so recomposition and
    // activity recreation do not restart a session.
    LaunchedEffect(controller) { controller.restoreRememberedPeer() }

    val relayError =
        if (pairingDetails?.relay != null && linkSide == LinkSide.LISTENER) {
            transport?.lastError?.collectAsState()?.value
        } else {
            null
        }
    val connectCode = { code: String -> controller.connectWithCode(code).isSuccess }
    val link =
        linkSide?.let { side ->
            LinkSetup(
                side = side,
                pairingDetails = pairingDetails,
                pairingCodeOpen = pairingCodeOpen,
                pairingCodeExpired = pairingCodeExpired,
                pairingCodeTtlMillis = controller.pairingCodeTtlMillis,
                peerName = peerName,
                pairedDevice = pairedDevice,
                serverReady = serverReady,
                setupError = setupError,
                relayError = relayError,
                preferredRelay = relayEndpoint,
                onChangeNetwork = controller::changeListenerNetwork,
                codeScanner = codeScanner,
                onConnectCode = connectCode,
                onRetryConnection = controller::retryConnection,
                onChangeCode = controller::changeCode,
                onNewCode = controller::regeneratePairingCode,
                onRestartListener = controller::restartListener,
            )
        }

    val darkTheme = appearance.isDark(systemTheme)
    LaunchedEffect(darkTheme, systemBars) { systemBars.matchTheme(darkTheme) }

    GardavoTheme(modifier = Modifier.fillMaxSize(), darkTheme = darkTheme) {
        if (settingsOpen) {
            SettingsScreen(
                settings = settings,
                appearance = appearance,
                onChange = { controller.updateSettings(it) },
                onAppearanceChange = controller::updateAppearance,
                relayEndpoint = relayEndpoint,
                onRelayChange = controller::updateRelayEndpoint,
                onDone = controller::closeSettings,
                saveError = settingsError,
            )
        } else {
            when (selectedRole) {
                null -> {
                    if (codeEntryOpen) {
                        PairingScreen(
                            codeScanner = codeScanner,
                            startScanning = true,
                            codeError = setupError,
                            onConnectCode = connectCode,
                            onBack = controller::leaveSession,
                        )
                    } else {
                        // Until the key exchange gives it a role, a device reconnecting to its paired device waits here.
                        val attempt = transport?.takeIf { linkSide == LinkSide.CONNECTOR }?.let { reconnecting ->
                            PairedLinkAttempt(
                                connected = reconnecting.connected.collectAsState().value,
                                connectionError = reconnecting.lastError.collectAsState().value,
                                failure = reconnecting.securityFailure.collectAsState().value,
                            )
                        }
                        HomeScreen(
                            onGuard = controller::startGuardedSession,
                            onWatch = controller::startWatcherSession,
                            onPairWithCode = controller::openCodeEntry,
                            canScan = codeScanner.available,
                            onOpenSettings = controller::openSettings,
                            onOpenDemo = onOpenDemo?.let { openDemo ->
                                {
                                    controller.leaveSession()
                                    openDemo()
                                }
                            },
                            deviceFingerprint = deviceFingerprint,
                            identityError = identityError,
                            pairedDevice = pairedDevice,
                            pairedLinkAttempt = attempt,
                            peerStoreError = peerStoreError,
                            onReconnect = controller::reconnectToPairedDevice,
                            onForget = { controller.forgetPairedDevice() },
                        )
                    }
                }

                Role.GUARDED -> {
                    val activeRuntime = runtime
                    val activeTransport = transport
                    if (activeRuntime != null && activeTransport != null) {
                        GuardedRoleContent(
                            runtime = activeRuntime,
                            sensors = controller.currentSensors,
                            transport = activeTransport,
                            link = link,
                            onOpenSettings = controller::openSettings,
                            onBack = controller::leaveSession,
                        )
                    }
                }

                Role.WATCHER -> {
                    val activeRuntime = runtime
                    val activeTransport = transport
                    if (activeRuntime != null && activeTransport != null) {
                        WatcherRoleContent(
                            runtime = activeRuntime,
                            transport = activeTransport,
                            link = link,
                            onOpenSettings = controller::openSettings,
                            onBack = controller::leaveSession,
                        )
                    }
                }
            }
        }
    }
}
