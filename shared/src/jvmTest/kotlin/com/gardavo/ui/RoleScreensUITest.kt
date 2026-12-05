package com.gardavo.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.Role
import com.gardavo.engine.TriggerReason
import com.gardavo.platform.AlarmPlayer
import com.gardavo.platform.SystemTimeProvider
import com.gardavo.platform.TimeProvider
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.protocol.InMemoryIdentityStore
import com.gardavo.protocol.ListenerTrust
import com.gardavo.protocol.PairingToken
import com.gardavo.relay.gardavoRelay
import com.gardavo.sensors.InputActivityMonitor
import com.gardavo.sensors.InputCoverage
import com.gardavo.sensors.Sensors
import com.gardavo.sensors.SimulatedSensors
import com.gardavo.session.AppSessionController
import com.gardavo.session.Appearance
import com.gardavo.session.InMemoryPeerStore
import com.gardavo.session.PeerRoute
import com.gardavo.session.RememberedPeer
import com.gardavo.session.encodePeer
import com.gardavo.transport.PairingDetails
import com.gardavo.transport.RelayEndpoint
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RoleScreensUITest {
    @Test
    fun homeScreensShowADifferentDeviceIdOnEachDevice() = runTwoDeviceUITest { guard, watch, guardController, watchController ->
        guard.await("Device ID: ")
        watch.await("Device ID: ")

        val guardId = assertNotNull(guardController.deviceFingerprint.value).chunked(4).joinToString(" ")
        val watchId = assertNotNull(watchController.deviceFingerprint.value).chunked(4).joinToString(" ")
        assertTrue(guard.shows("Device ID: $guardId"))
        assertTrue(watch.shows("Device ID: $watchId"))
        assertFalse(guard.shows(watchId))
    }

    @Test
    fun ownerPairsArmsTriggersAndDisarmsUsingOnlyTheTwoRoleScreens() = runTwoDeviceUITest { guard, watch, guardController, _ ->
        pair(guard, watch, guardController)

        watch.click("Start heartbeat timer")
        watch.await("Monitoring heartbeats manually")
        watch.click("Stop monitoring")
        watch.await("Waiting for the guard to arm")
        assertFalse(watch.shows("Disarm not confirmed"))

        guard.chooseCountdown("3s")
        guard.await("Watcher verified: Pixel 8")
        guard.type("Session PIN", "4826")
        guard.click("Arm in 3s")
        guard.await("Arming")
        guard.await("This device is armed")
        guard.await("Connected (Pixel 8)")
        watch.await("Guard: ThinkPad")
        watch.await("Guard is armed")
        watch.await("Heartbeats arriving on time")

        guard.click("Enter PIN")
        guard.await("Trigger detected")
        watch.await(ALARM_TITLE)
        watch.await("Interaction detected on the armed device")

        guard.type("Disarm PIN", "0000")
        guard.click("Disarm")
        guard.await("Incorrect PIN")
        guard.type("Disarm PIN", "4826")
        guard.click("Disarm")
        guard.await("Set up the guard")
        watch.await("Waiting for the guard to arm")

        guard.type("Session PIN", "4826")
        guard.click("Arm in 3s")
        guard.await("This device is armed")
        watch.await("Guard is armed")
        watch.click("Disarm guard")
        guard.await("Set up the guard")
        watch.await("Waiting for the guard to arm")
        assertTrue(watch.shows("Connected and verified"))
    }

    @Test
    fun guardedScreenShowsActualCoverageOnEachArming() {
        var coverage = InputCoverage.WINDOW
        val sensors = object : Sensors by SimulatedSensors() {
            override val inputMonitor = InputActivityMonitor { ready ->
                ready(coverage)
                awaitCancellation()
            }
        }
        runTwoDeviceUITest(guardSensors = sensors) { guard, _, _, _ ->
            guard.chooseCountdown("3s")
            guard.click("Guard this device")
            guard.type("Session PIN", "4826")
            guard.click("Arm in 3s")
            guard.await("Gardavo window only")
            guard.click("Enter PIN")
            guard.type("Disarm PIN", "4826")
            guard.click("Disarm")
            guard.await("Set up the guard")

            coverage = InputCoverage.DESKTOP
            guard.type("Session PIN", "4826")
            guard.click("Arm in 3s")
            guard.await("Desktop, including pointer movement")
            assertFalse(guard.shows("Gardavo window only"))
        }
    }

    @Test
    fun watcherPairsThroughTheInternetRelayAndKeepsThePairingWhileTheRelayRestarts() {
        var relay = startRelay(port = 0)
        try {
            val port =
                runBlocking {
                    relay.engine
                        .resolvedConnectors()
                        .single()
                        .port
                }
            val unavailablePort = ServerSocket(0).use { it.localPort }
            runTwoDeviceUITest { guard, watch, _, watchController ->
                watch.click("Watch the other device")
                watch.await("Listening on")
                watch.click("Settings")
                watch.await(RelayEndpoint.DEFAULT.address)
                watch.type("Relay address", "ws://relay.example.org")
                watch.click("Done")
                watch.await("Use wss://")
                assertEquals(RelayEndpoint.DEFAULT, watchController.relayEndpoint.value)
                watch.type("Relay address", "ws://127.0.0.1:$unavailablePort")
                watch.click("Done")
                watch.await("Listening on")
                watch.click("Use Internet relay")
                watch.await("Relay unavailable. Retrying…")
                watch.await("Internet relay connection to ws://127.0.0.1:$unavailablePort failed")
                val unavailableCode = assertNotNull(watchController.pairingDetails.value)
                assertEquals(unavailablePort, unavailableCode.port)
                watch.click("Settings")
                watch.type("Relay address", "ws://127.0.0.1:$port")
                watch.click("Done")
                assertEquals(unavailableCode, watchController.pairingDetails.value)
                watch.click("Use new relay address")
                watch.await("Waiting for the guarded device via")
                val firstCode = assertNotNull(watchController.pairingDetails.value)
                assertEquals(RelayEndpoint.parse("ws://127.0.0.1:$port"), firstCode.relayEndpoint)
                watch.click("Use local network")
                watch.await("Listening on")
                assertTrue(watchController.pairingDetails.value?.relay == null)
                watch.click("Use Internet relay")
                watch.await("Waiting for the guarded device via")
                val invitation = assertNotNull(watchController.pairingDetails.value)
                assertTrue(firstCode != invitation)
                assertTrue(watch.showsQRCode())
                watch.click("Settings")
                watch.await("ws://127.0.0.1:$port")
                watch.type("Relay address", "")
                watch.click("Done")
                assertEquals(RelayEndpoint.DEFAULT, watchController.relayEndpoint.value)
                assertEquals(invitation, watchController.pairingDetails.value)
                guard.click("Enter a pairing code")
                guard.type(CODE_LABEL, invitation.toPairingCode())
                guard.click("Connect")
                guard.await("Watcher verified")
                guard.chooseCountdown("3s")
                guard.type("Session PIN", "4826")
                guard.click("Arm in 3s")
                watch.await("Guard is armed")
                watch.click("Disarm guard")
                guard.await("Set up the guard")
                watch.await("Waiting for the guard to arm")

                relay.stop(0, 500)
                watch.await("Relay unavailable. Retrying…")
                assertFalse(watch.shows("Restart listener"))
                assertFalse(watch.shows("Connected and verified"))
                relay = startRelay(port)
                watch.await("Connected and verified")
                guard.await("Watcher verified")
            }
        } finally {
            relay.stop(0, 500)
        }
    }

    @Test
    fun aSessionThatStartsWhileSettingsIsOpenClosesItSoTheAlarmShows() = runTwoDeviceUITest { guard, watch, _, watchController ->
        watch.click("Watch the other device")
        watch.await("Listening on")
        val code = assertNotNull(watchController.pairingDetails.value).toPairingCode()
        watch.click("Settings")
        watch.type("Relay address", "wss://relay example")
        watch.click("Done")
        watch.await("Enter a relay address")

        guard.click("Enter a pairing code")
        guard.type(CODE_LABEL, code)
        guard.click("Connect")
        guard.await("Watcher verified")
        guard.chooseCountdown("3s")
        guard.type("Session PIN", "4826")
        guard.click("Arm in 3s")
        guard.await("This device is armed")
        watch.await("Guard is armed")
        assertFalse(watch.shows("Relay address"))
        assertEquals(RelayEndpoint.DEFAULT, watchController.relayEndpoint.value)

        guard.click("Enter PIN")
        watch.await(ALARM_TITLE)
    }

    private fun startRelay(port: Int) =
        embeddedServer(CIO, host = "127.0.0.1", port = port, module = Application::gardavoRelay).start(wait = false)

    private fun startSilentListener(port: Int) = embeddedServer(CIO, host = PairingDetails.DEFAULT_HOST, port = port) {
        install(WebSockets)
        routing {
            webSocket(PairingDetails.WEBSOCKET_PATH) { awaitCancellation() }
        }
    }.start(wait = false)

    @Test
    fun malformedCodeWrongOrExpiredTokenAndUnreachableAddressKeepTheReaderOnTheCodeScreenWithRetry() {
        var now = 1_000L
        runTwoDeviceUITest(timeProvider = { now }) { guard, watch, guardController, _ ->
            guard.click("Guard this device")
            guard.await("Listening on")
            val pairing = assertNotNull(guardController.pairingDetails.value)
            watch.click("Enter a pairing code")
            watch.await("Pair with a code")

            watch.type(CODE_LABEL, "not-a-code")
            watch.click("Connect")
            watch.await("Code error:")
            assertTrue(watch.shows("Pair with a code"))

            val wrongToken = pairing.copy(token = PairingToken.generate())
            watch.type(CODE_LABEL, wrongToken.toPairingCode())
            watch.click("Connect")
            watch.await("Authentication failed")
            guard.await("Rejected a device")
            assertTrue(watch.shows("Pair with a code"))
            assertTrue(watch.shows("This device will watch the guarded device."))
            assertTrue(watch.shows("Retry"))

            val closedPort = ServerSocket(0).use { it.localPort }
            watch.type(CODE_LABEL, pairing.copy(port = closedPort).toPairingCode())
            watch.click("Connect")
            watch.await("Direct LAN connection to ${pairing.host}:$closedPort failed")
            assertTrue(watch.shows("on that device and scan its new code"))
            assertTrue(watch.shows("Pair with a code"))
            watch.click("Retry")
            watch.await("Direct LAN connection to ${pairing.host}:$closedPort failed")

            now += ListenerTrust.DEFAULT_PAIRING_TTL_MILLIS
            watch.type(CODE_LABEL, pairing.toPairingCode())
            watch.click("Connect")
            watch.await("Pairing code expired")
            guard.await("Rejected a device with an expired code")
            assertFalse(guard.showsQRCode())
            assertTrue(watch.shows("Pair with a code"))
            assertTrue(watch.shows("Retry"))

            guard.click("New code")
            guard.await("Listening on")
            assertTrue(guard.showsQRCode())
            val freshCode = assertNotNull(guardController.pairingDetails.value).toPairingCode()
            watch.type(CODE_LABEL, freshCode)
            watch.click("Connect")
            watch.await("Waiting for the guard to arm")
            watch.await("Connected and verified")
            watch.await("Guard: ThinkPad")
            guard.await("Watcher verified: Pixel 8")
        }
    }

    @Test
    fun watcherShowsTheCodeAndTheDeviceThatEntersItBecomesTheGuard() = runTwoDeviceUITest { guard, watch, _, watchController ->
        watch.click("Watch the other device")
        watch.await("Listening on")
        assertTrue(watch.showsQRCode())
        val code = assertNotNull(watchController.pairingDetails.value).toPairingCode()
        assertFalse(watch.shows(code))
        watch.click("Show code")
        watch.await(code)

        guard.click("Enter a pairing code")
        guard.type(CODE_LABEL, code)
        guard.click("Connect")
        guard.await("Set up the guard")
        guard.await("Watcher verified: Pixel 8")
        watch.await("Waiting for the guard to arm")
        watch.await("Connected and verified")
        watch.await("Guard: ThinkPad")
        assertFalse(watch.showsQRCode())

        guard.chooseCountdown("3s")
        guard.type("Session PIN", "4826")
        guard.click("Arm in 3s")
        guard.await("This device is armed")
        watch.await("Guard is armed")
        watch.click("Disarm guard")
        guard.await("Set up the guard")
        watch.await("Waiting for the guard to arm")

        guard.click("Change code")
        guard.await("Pair with a code")
        watch.await("Paired. Waiting for the guarded device to reconnect")
    }

    @Test
    fun watcherCodeExpiresOnItsOwnAndOnlyANewCodePairsTheGuard() {
        var now = 1_000L
        runTwoDeviceUITest(timeProvider = { now }) { guard, watch, _, watchController ->
            watch.click("Watch the other device")
            watch.await("Listening on")
            assertTrue(watch.showsQRCode())
            val expiredCode = assertNotNull(watchController.pairingDetails.value).toPairingCode()

            now += ListenerTrust.DEFAULT_PAIRING_TTL_MILLIS
            watch.await("This pairing code has expired")
            assertTrue(watch.shows("Pairing code expired"))
            assertFalse(watch.showsQRCode())

            guard.click("Enter a pairing code")
            guard.type(CODE_LABEL, expiredCode)
            guard.click("Connect")
            guard.await("Pairing code expired")
            watch.await("Rejected a device with an expired code")

            watch.click("New code")
            watch.await("Listening on")
            assertTrue(watch.showsQRCode())
            val freshCode = assertNotNull(watchController.pairingDetails.value).toPairingCode()
            guard.click("Change code")
            guard.await("Pair with a code")
            guard.type(CODE_LABEL, freshCode)
            guard.click("Connect")
            guard.await("Watcher verified: Pixel 8")
            watch.await("Guard: ThinkPad")
        }
    }

    @Test
    fun watcherShowsDisconnectedLinkThenLinkLostAlarmWhenTheGuardedDeviceVanishes() =
        runTwoDeviceUITest { guard, watch, guardController, _ ->
            pair(guard, watch, guardController)
            guard.chooseCountdown("3s")
            guard.type("Session PIN", "4826")
            guard.click("Arm in 3s")
            watch.await("Guard is armed")

            guardController.close()
            watch.await("Disconnected. Reconnecting")
            watch.await("Connection lost (missed heartbeats)", timeoutMillis = 20_000L)
            assertTrue(watch.shows(ALARM_TITLE))

            watch.click("Silence and request disarm")
            watch.await("Disarm not confirmed")
            assertTrue(watch.shows("Resend disarm request"))
        }

    @Test
    fun settingsPageChangesThemeTimingsTriggersAndLinkLossAndCanRestoreDefaults() =
        runTwoDeviceUITest { guard, watch, guardController, watchController ->
            guard.click("Settings")
            guard.clickIn(THEME_LABEL, "Dark")
            assertEquals(Appearance.DARK, guardController.appearance.value)
            assertTrue(guard.shows(THEME_LABEL, "Dark", selected = true))
            assertEquals(Appearance.SYSTEM, watchController.appearance.value)
            guard.clickIn(COUNTDOWN_LABEL, "3s")
            guard.clickIn(GRACE_LABEL, "15s")
            assertTrue(guard.shows(COUNTDOWN_LABEL, "3s", selected = true))
            guard.click("Movement")
            guard.type("Relay address", "wss://relay.example.org")
            guard.click("Done")
            assertEquals("wss://relay.example.org", guardController.relayEndpoint.value.address)
            assertEquals(
                GuardConfig(countdownMillis = 3_000L, graceMillis = 15_000L, triggers = GuardConfig.GUARD_TRIGGERS - TriggerReason.MOTION),
                guardController.config.value,
            )

            watch.click("Settings")
            watch.clickIn(LINK_LOSS_LABEL, "20s")
            watch.click("Done")
            assertEquals(20_000L, watchController.config.value.linkLossMillis)

            guard.click("Guard this device")
            guard.await("within 15s of a trigger")
            guard.type("Session PIN", "4826")
            guard.click("Arm in 3s")
            guard.await("This device is armed")
            assertTrue(guard.shows("Watching power, USB devices, headphones and input."))
            assertFalse(guard.shows("Settings"))

            guard.click("Enter PIN")
            guard.type("Disarm PIN", "4826")
            guard.click("Disarm")
            guard.await("Set up the guard")

            guard.click("Settings")
            guard.click("Restore defaults")
            assertTrue(guard.shows(COUNTDOWN_LABEL, "10s", selected = true))
            assertTrue(guard.shows(THEME_LABEL, "System", selected = true))
            guard.click("Done")
            guard.await("Arm in 10s")
            assertEquals(GuardConfig(), guardController.config.value)
            assertEquals(Appearance.SYSTEM, guardController.appearance.value)
            assertEquals(RelayEndpoint.DEFAULT, guardController.relayEndpoint.value)
        }

    @Test
    fun pairedDevicesReconnectAfterARestartSwapRolesAndCanBeForgotten() {
        val laptop = RestartableDevice("ThinkPad")
        val phone = RestartableDevice("Pixel 8")
        runDesktopComposeUiTest(WINDOW_WIDTH, WINDOW_HEIGHT) {
            var guardController by mutableStateOf(laptop.launch())
            var watchController by mutableStateOf(phone.launch())
            var demoOpened = false
            try {
                setContent {
                    Row(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.weight(1f).fillMaxHeight().testTag(GUARD_PANE)) {
                            App(controller = guardController)
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxHeight().testTag(WATCH_PANE)) {
                            App(controller = watchController, onOpenDemo = { demoOpened = true })
                        }
                    }
                }
                val guard = Pane(this, GUARD_PANE)
                val watch = Pane(this, WATCH_PANE)
                pair(guard, watch, guardController)

                guardController.close()
                watchController.close()
                guardController = laptop.launch()
                watchController = phone.launch()
                guard.await("Watcher verified: Pixel 8")
                watch.await("Connected and verified")
                watch.await("Guard: ThinkPad")
                assertFalse(guard.showsQRCode())

                guard.click(BACK_LABEL)
                guard.await("Paired device")
                guard.click("Watch the other device")
                watch.await("Watcher verified: ThinkPad")
                guard.await("Connected and verified")
                assertFalse(guard.showsQRCode())

                guardController.close()
                watch.click(BACK_LABEL)
                watch.await("ThinkPad chooses the roles")
                watch.click("Reconnect")
                assertNotNull(watchController.transport.value)
                watch.click("Try both roles on this computer")
                assertTrue(demoOpened)
                assertNull(watchController.transport.value)

                watch.click("Forget this device")
                watch.awaitGone(hasText("Paired device"))
                watch.await("Guard this device")
            } finally {
                watchController.close()
                guardController.close()
            }
        }
    }

    @Test
    fun aListenerThatForgetsItsPairedDeviceRefusesItUntilItReadsTheNewCode() {
        val laptop = RestartableDevice("ThinkPad")
        val phone = RestartableDevice("Pixel 8")
        runTwoDeviceUITest(launchGuard = laptop::launch, launchWatch = phone::launch) { guard, watch, guardController, _ ->
            pair(guard, watch, guardController)

            guard.click(BACK_LABEL)
            guard.click("Forget this device")
            guard.awaitGone(hasText("Paired device"))
            guard.click("Guard this device")
            guard.await("Refused a device that sent no code")
            assertTrue(guard.showsQRCode())
            assertFalse(guard.shows("tried to connect without a code"))

            watch.type(CODE_LABEL, assertNotNull(guardController.pairingDetails.value).toPairingCode())
            watch.click("Connect")
            watch.await("Connected and verified")
            guard.await("Watcher verified: Pixel 8")
        }
    }

    @Test
    fun aWatchingWatcherShowsWhyTheGuardRefusedItAndTakesTheOtherRoleOnceStopped() {
        val laptop = RestartableDevice("ThinkPad")
        val phone = RestartableDevice("Pixel 8")
        runTwoDeviceUITest(launchGuard = laptop::launch, launchWatch = phone::launch) { guard, watch, guardController, watchController ->
            pair(guard, watch, guardController)
            // An idle guard sends no heartbeats, so a long link-loss time keeps this manual watch from raising its alarm.
            assertTrue(watchController.updateSettings(watchController.config.value.copy(missedHeartbeatThreshold = 60)))
            watch.click("Start heartbeat timer")
            watch.await("Monitoring heartbeats manually")

            guard.click(BACK_LABEL)
            guard.click("Watch the other device")
            watch.await("The guard refused this device")
            watch.await("ThinkPad now holds this device's role")

            watch.click("Stop monitoring")
            watch.await("Watcher verified: ThinkPad")
            guard.await("Connected and verified")
        }
    }

    @Test
    fun aListenerThatAcceptsTheConnectionButNeverAnswersIsRetriedNotReportedAsRefusing() {
        val silentPort = ServerSocket(0).use { it.localPort }
        val silentListener = startSilentListener(silentPort)
        val listenerKey = DeviceIdentity.generate().publicKey
        val rememberedRoute = PeerRoute.Connect(PairingDetails.DEFAULT_HOST, silentPort)
        val phoneStore = InMemoryPeerStore(encodePeer(RememberedPeer(listenerKey, "Office PC", Role.WATCHER, rememberedRoute)))
        try {
            // The left pane reads a code that names the silent listener; the right one reconnects to it as its paired device.
            runTwoDeviceUITest(
                launchWatch = {
                    AppSessionController(
                        sensors = SimulatedSensors(),
                        alarmPlayer = SilentAlarmPlayer,
                        lanAddressProvider = { PairingDetails.DEFAULT_HOST },
                        peerStore = phoneStore,
                        deviceNameProvider = { "Pixel 8" },
                    )
                },
            ) { guard, watch, _, _ ->
                val code =
                    PairingDetails(
                        host = PairingDetails.DEFAULT_HOST,
                        port = silentPort,
                        listenerKey = listenerKey,
                        token = PairingToken.generate(),
                        listenerRole = Role.WATCHER,
                        listenerName = "Office PC",
                    ).toPairingCode()
                guard.click("Enter a pairing code")
                guard.type(CODE_LABEL, code)
                guard.click("Connect")

                guard.await("No answer from Office PC. Retrying")
                watch.await("No answer from Office PC. Retrying")
                assertTrue(guard.shows("Set up the guard"))
                assertFalse(guard.shows("Authentication failed"))
                assertFalse(guard.shows("refused"))
                assertFalse(watch.shows("refused"))
            }
        } finally {
            silentListener.stop(0, 500)
        }
    }

    /** One device across app restarts: the same identity, paired device, and listening port each launch. */
    private class RestartableDevice(
        private val name: String,
    ) {
        private val identityStore = InMemoryIdentityStore()
        private val peerStore = InMemoryPeerStore()
        private val port = ServerSocket(0).use { it.localPort }

        fun launch(): AppSessionController = AppSessionController(
            sensors = SimulatedSensors().apply { setPower(true) },
            alarmPlayer = SilentAlarmPlayer,
            lanAddressProvider = { PairingDetails.DEFAULT_HOST },
            identityStore = identityStore,
            peerStore = peerStore,
            requestedServerPort = port,
            deviceNameProvider = { name },
        )
    }

    private fun pair(
        guard: Pane,
        watch: Pane,
        guardController: AppSessionController,
    ) {
        guard.click("Guard this device")
        guard.await("Listening on")
        assertTrue(guard.showsQRCode())
        guard.click("Show code")
        val code = assertNotNull(guardController.pairingDetails.value).toPairingCode()
        guard.await(code)

        watch.click("Enter a pairing code")
        watch.type(CODE_LABEL, code)
        watch.click("Connect")
        watch.await("Waiting for the guard to arm")
        watch.await("Connected and verified")
        guard.await("Watcher verified")
        guard.awaitGone(hasContentDescription(PAIRING_QR_DESCRIPTION))
    }

    private fun runTwoDeviceUITest(
        timeProvider: TimeProvider = SystemTimeProvider,
        guardSensors: Sensors = SimulatedSensors().apply { setPower(true) },
        launchGuard: () -> AppSessionController = {
            AppSessionController(
                sensors = guardSensors,
                alarmPlayer = SilentAlarmPlayer,
                lanAddressProvider = { PairingDetails.DEFAULT_HOST },
                timeProvider = timeProvider,
                requestedServerPort = 0,
                deviceNameProvider = { "ThinkPad" },
            )
        },
        launchWatch: () -> AppSessionController = {
            AppSessionController(
                sensors = SimulatedSensors(),
                alarmPlayer = SilentAlarmPlayer,
                lanAddressProvider = { PairingDetails.DEFAULT_HOST },
                timeProvider = timeProvider,
                requestedServerPort = 0,
                deviceNameProvider = { "Pixel 8" },
            )
        },
        block: ComposeUiTest.(
            guard: Pane,
            watch: Pane,
            guardController: AppSessionController,
            watchController: AppSessionController,
        ) -> Unit,
    ) = runDesktopComposeUiTest(WINDOW_WIDTH, WINDOW_HEIGHT) {
        val guardController = launchGuard()
        val watchController = launchWatch()
        try {
            setContent {
                Row(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.weight(1f).fillMaxHeight().testTag(GUARD_PANE)) {
                        App(controller = guardController)
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxHeight().testTag(WATCH_PANE)) {
                        App(controller = watchController)
                    }
                }
            }
            block(Pane(this, GUARD_PANE), Pane(this, WATCH_PANE), guardController, watchController)
        } finally {
            watchController.close()
            guardController.close()
        }
    }

    private class Pane(
        private val test: ComposeUiTest,
        private val tag: String,
    ) {
        private fun inPane(matcher: SemanticsMatcher): SemanticsMatcher = matcher and hasAnyAncestor(hasTestTag(tag))

        private fun labelled(text: String, substring: Boolean = false): SemanticsMatcher =
            hasText(text, substring = substring) or hasContentDescription(text)

        fun shows(text: String): Boolean = test
            .onAllNodes(inPane(labelled(text, substring = true)))
            .fetchSemanticsNodes()
            .isNotEmpty()

        fun shows(
            rowLabel: String,
            text: String,
            selected: Boolean,
        ): Boolean {
            val choice = hasText(text) and hasAnyAncestor(hasTestTag(rowLabel))
            return test
                .onAllNodes(inPane(if (selected) choice and isSelected() else choice))
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        fun await(text: String, timeoutMillis: Long = DEFAULT_WAIT_MILLIS) {
            test.waitUntilAtLeastOneExists(inPane(labelled(text, substring = true)), timeoutMillis)
        }

        fun awaitGone(matcher: SemanticsMatcher) {
            test.waitUntilDoesNotExist(inPane(matcher), DEFAULT_WAIT_MILLIS)
        }

        fun showsQRCode(): Boolean = test
            .onAllNodes(inPane(hasContentDescription(PAIRING_QR_DESCRIPTION)))
            .fetchSemanticsNodes()
            .isNotEmpty()

        /** Clicks the control showing [text], or the icon-only button that [text] names. */
        fun click(text: String) {
            await(text)
            reveal(labelled(text))
            test.onNode(inPane(labelled(text))).performClick()
        }

        fun clickIn(rowLabel: String, text: String) {
            val matcher = hasText(text) and hasAnyAncestor(hasTestTag(rowLabel))
            test.waitUntilAtLeastOneExists(inPane(matcher), DEFAULT_WAIT_MILLIS)
            reveal(matcher)
            test.onNode(inPane(matcher)).performClick()
        }

        fun chooseCountdown(text: String) {
            click("Settings")
            clickIn(COUNTDOWN_LABEL, text)
            click("Done")
        }

        fun type(label: String, value: String) {
            await(label)
            reveal(hasText(label))
            test.onNode(inPane(hasText(label))).performTextReplacement(value)
        }

        private fun reveal(matcher: SemanticsMatcher) {
            val scrollable = inPane(matcher and hasAnyAncestor(hasScrollAction()))
            if (test.onAllNodes(scrollable).fetchSemanticsNodes().isNotEmpty()) {
                test.onNode(scrollable).performScrollTo()
            }
        }
    }

    private object SilentAlarmPlayer : AlarmPlayer {
        override fun start() = Unit

        override fun stop() = Unit
    }

    private companion object {
        const val GUARD_PANE = "guard-pane"
        const val WATCH_PANE = "watch-pane"
        const val WINDOW_WIDTH = 1_200
        const val WINDOW_HEIGHT = 1_000
        const val DEFAULT_WAIT_MILLIS = 10_000L
        const val THEME_LABEL = "Theme"
        const val COUNTDOWN_LABEL = "Countdown before arming"
        const val GRACE_LABEL = "Time to enter the PIN after a trigger"
        const val LINK_LOSS_LABEL = "Raise the alarm when the guard has been silent for"
    }
}
