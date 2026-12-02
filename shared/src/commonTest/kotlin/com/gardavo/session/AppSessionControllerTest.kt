package com.gardavo.session

import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedState
import com.gardavo.engine.Role
import com.gardavo.engine.TriggerReason
import com.gardavo.engine.WatcherState
import com.gardavo.platform.AlarmPlayer
import com.gardavo.platform.NoOpSessionKeepAlive
import com.gardavo.platform.RecordingKeepAlive
import com.gardavo.protocol.HandshakeFailure
import com.gardavo.protocol.IdentityStore
import com.gardavo.protocol.InMemoryIdentityStore
import com.gardavo.protocol.ListenerTrust
import com.gardavo.sensors.SimulatedSensors
import com.gardavo.transport.RelayEndpoint
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AppSessionControllerTest {
    @Test
    fun guardShowsACodeAndTheDeviceThatReadsItBecomesTheWatcher() {
        runBlocking {
            val guardedAlarm = RecordingUIAlarmPlayer()
            val watcherAlarm = RecordingUIAlarmPlayer()
            val guardedController =
                AppSessionController(
                    sensors = SimulatedSensors().apply { setPower(true) },
                    alarmPlayer = guardedAlarm,
                    lanAddressProvider = { "127.0.0.1" },
                    requestedServerPort = 0,
                )
            val watcherController =
                AppSessionController(
                    sensors = SimulatedSensors(),
                    alarmPlayer = watcherAlarm,
                    lanAddressProvider = { "127.0.0.1" },
                )

            try {
                assertNull(guardedController.selectedRole.value)
                guardedController.startGuardedSession()
                assertEquals(Role.GUARDED, guardedController.selectedRole.value)
                withTimeout(5_000L) {
                    guardedController.serverReady.first { it }
                }

                assertTrue(
                    guardedController.updateSettings(
                        guardedController.config.value.copy(countdownMillis = 3_000L, graceMillis = 4_000L),
                    ),
                )
                assertEquals(3_000L, guardedController.config.value.countdownMillis)
                assertEquals(4_000L, guardedController.config.value.graceMillis)

                assertEquals(LinkSide.LISTENER, guardedController.linkSide.value)
                assertTrue(guardedController.pairingCodeOpen.value)
                val firstCode = assertNotNull(guardedController.pairingDetails.value)
                assertEquals(Role.GUARDED, firstCode.listenerRole)
                guardedController.regeneratePairingCode()
                val secondCode = assertNotNull(guardedController.pairingDetails.value).toPairingCode()
                assertNotEquals(firstCode.toPairingCode(), secondCode)

                watcherController.openCodeEntry()
                assertTrue(watcherController.codeEntryOpen.value)
                assertNull(watcherController.selectedRole.value)
                assertTrue(watcherController.connectWithCode("invalid-code").isFailure)
                assertNotNull(watcherController.setupError.value)
                assertNull(watcherController.selectedRole.value)
                assertNull(watcherController.runtime.value)
                assertTrue(watcherController.connectWithCode(firstCode.toPairingCode()).isSuccess)
                val refusedRuntime = assertNotNull(watcherController.runtime.value)
                withTimeout(5_000L) {
                    refusedRuntime.peerAuthFailed.first { it }
                }

                assertTrue(watcherController.connectWithCode(secondCode).isSuccess)
                assertNull(watcherController.setupError.value)
                assertEquals(Role.WATCHER, watcherController.selectedRole.value)
                assertEquals(LinkSide.CONNECTOR, watcherController.linkSide.value)
                assertFalse(watcherController.codeEntryOpen.value)

                val guardedRuntime = assertNotNull(guardedController.runtime.value)
                val watcherRuntime = assertNotNull(watcherController.runtime.value)
                withTimeout(5_000L) {
                    guardedRuntime.peerVerified.first { it }
                    watcherRuntime.peerVerified.first { it }
                    guardedController.pairingCodeOpen.first { !it }
                }

                watcherController.leaveSession()
                assertNull(watcherController.selectedRole.value)
                assertNull(watcherController.runtime.value)
                assertNull(watcherController.transport.value)

                guardedController.leaveSession()
                assertNull(guardedController.selectedRole.value)
                assertNull(guardedController.runtime.value)
                assertNull(guardedController.transport.value)
                assertNull(guardedController.linkSide.value)
                assertTrue(guardedAlarm.stopCount > 0)
            } finally {
                watcherController.close()
                guardedController.close()
            }
        }
    }

    @Test
    fun watcherShowsACodeAndTheDeviceThatReadsItBecomesTheGuard() {
        runBlocking {
            val watcherController =
                AppSessionController(
                    sensors = SimulatedSensors(),
                    alarmPlayer = RecordingUIAlarmPlayer(),
                    lanAddressProvider = { "127.0.0.1" },
                    requestedServerPort = 0,
                )
            val guardedController =
                AppSessionController(
                    sensors = SimulatedSensors().apply { setPower(true) },
                    alarmPlayer = RecordingUIAlarmPlayer(),
                    lanAddressProvider = { "127.0.0.1" },
                )

            try {
                watcherController.startWatcherSession()
                assertEquals(Role.WATCHER, watcherController.selectedRole.value)
                assertEquals(LinkSide.LISTENER, watcherController.linkSide.value)
                withTimeout(5_000L) {
                    watcherController.serverReady.first { it }
                }
                val pairing = assertNotNull(watcherController.pairingDetails.value)
                assertEquals(Role.WATCHER, pairing.listenerRole)

                assertTrue(guardedController.updateSettings(guardedController.config.value.copy(countdownMillis = 100L)))
                guardedController.openCodeEntry()
                assertTrue(guardedController.connectWithCode(pairing.toPairingCode()).isSuccess)
                assertEquals(Role.GUARDED, guardedController.selectedRole.value)
                assertEquals(LinkSide.CONNECTOR, guardedController.linkSide.value)

                val watcherRuntime = assertNotNull(watcherController.runtime.value)
                val guardedRuntime = assertNotNull(guardedController.runtime.value)
                assertEquals(Role.WATCHER, watcherRuntime.role)
                assertEquals(Role.GUARDED, guardedRuntime.role)
                withTimeout(5_000L) {
                    watcherRuntime.peerVerified.first { it }
                    guardedRuntime.peerVerified.first { it }
                    watcherController.pairingCodeOpen.first { !it }
                }

                guardedRuntime.requestArm(pin = "4826")
                withTimeout(5_000L) {
                    guardedRuntime.guardedState.first { it is GuardedState.Armed }
                    watcherRuntime.watcherState.first { it is WatcherState.Watching }
                }

                // A new code would forget the guard mid-session, so the watcher refuses it.
                watcherController.regeneratePairingCode()
                assertEquals(pairing, watcherController.pairingDetails.value)
                assertFalse(watcherController.pairingCodeOpen.value)

                watcherRuntime.requestDisarm()
                withTimeout(5_000L) {
                    guardedRuntime.guardedState.first { it == GuardedState.Idle }
                    watcherRuntime.watcherState.first { it == WatcherState.NotWatching }
                }
                watcherController.regeneratePairingCode()
                assertNotEquals(pairing, watcherController.pairingDetails.value)
                assertTrue(watcherController.pairingCodeOpen.value)

                guardedController.changeCode()
                assertTrue(guardedController.codeEntryOpen.value)
                assertNull(guardedController.selectedRole.value)
                assertNull(guardedController.runtime.value)
            } finally {
                guardedController.close()
                watcherController.close()
            }
        }
    }

    @Test
    fun settingsChangeAfterPairingKeepsVerifiedRuntimeAndWatcherStillSeesGuardArm() {
        runBlocking {
            val guardedController =
                AppSessionController(
                    sensors = SimulatedSensors().apply { setPower(true) },
                    alarmPlayer = RecordingUIAlarmPlayer(),
                    lanAddressProvider = { "127.0.0.1" },
                    requestedServerPort = 0,
                )
            val watcherController =
                AppSessionController(
                    sensors = SimulatedSensors(),
                    alarmPlayer = RecordingUIAlarmPlayer(),
                    lanAddressProvider = { "127.0.0.1" },
                )

            try {
                guardedController.startGuardedSession()
                withTimeout(5_000L) {
                    guardedController.serverReady.first { it }
                }
                val code = assertNotNull(guardedController.pairingDetails.value).toPairingCode()
                assertTrue(watcherController.connectWithCode(code).isSuccess)

                val guardedRuntime = assertNotNull(guardedController.runtime.value)
                val watcherRuntime = assertNotNull(watcherController.runtime.value)
                withTimeout(5_000L) {
                    guardedRuntime.peerVerified.first { it }
                    watcherRuntime.peerVerified.first { it }
                }

                guardedController.openSettings()
                assertTrue(guardedController.settingsOpen.value)
                val idleSettings = guardedController.config.value.copy(countdownMillis = 300L, graceMillis = 8_000L)
                assertTrue(guardedController.updateSettings(idleSettings))
                guardedController.closeSettings()
                assertFalse(guardedController.settingsOpen.value)
                assertSame(guardedRuntime, guardedController.runtime.value)
                assertEquals(idleSettings, guardedRuntime.config.value)
                assertEquals(8_000L, guardedController.config.value.graceMillis)
                assertTrue(guardedRuntime.peerVerified.value)

                watcherController.openSettings()
                assertTrue(watcherController.settingsOpen.value)
                guardedRuntime.requestArm(pin = "4826")
                withTimeout(5_000L) {
                    guardedRuntime.guardedState.first { it is GuardedState.Armed }
                    watcherRuntime.watcherState.first { it is WatcherState.Watching }
                    watcherController.settingsOpen.first { !it }
                }
                watcherController.openSettings()
                assertFalse(watcherController.settingsOpen.value)

                assertFalse(guardedController.updateSettings(GuardConfig(countdownMillis = 5_000L)))
                assertEquals(idleSettings, guardedController.config.value)
                assertEquals(idleSettings, guardedRuntime.config.value)
                guardedController.openSettings()
                assertFalse(guardedController.settingsOpen.value)
            } finally {
                watcherController.close()
                guardedController.close()
            }
        }
    }

    @Test
    fun appSessionStorePreservesActiveSessionAcrossReattachment() = runBlocking {
        AppSessionStore.clear()

        fun attach(sensors: SimulatedSensors) = AppSessionStore.getOrCreate(
            sensors = sensors,
            alarmPlayer = RecordingUIAlarmPlayer(),
            keepAlive = NoOpSessionKeepAlive,
            lanAddressProvider = { "127.0.0.1" },
        )

        try {
            val controller = attach(SimulatedSensors())
            assertTrue(controller.updateSettings(GuardConfig(countdownMillis = 100L)))
            controller.startGuardedSession()
            val runtime = assertNotNull(controller.runtime.value)
            val pin =
                kotlin.random.Random
                    .nextInt(1000, 10_000)
                    .toString()
            withTimeout(5_000L) {
                controller.serverReady.first { it }
                runtime.requestArm(pin)
                runtime.guardedState.first { it is GuardedState.Armed }

                val replacement = SimulatedSensors()
                val reattached = attach(replacement)
                assertSame(controller, reattached)
                assertSame(runtime, reattached.runtime.value)
                reattached.currentSensors.reportInput()
                val triggered = runtime.guardedState.first { it is GuardedState.Suspicious } as GuardedState.Suspicious
                assertEquals(TriggerReason.INPUT, triggered.reason)

                runtime.submitPin(pin)
                runtime.guardedState.first { it is GuardedState.Idle }
                reattached.leaveSession()
                assertNull(reattached.runtime.value)
                assertNull(reattached.transport.value)
                assertNull(reattached.selectedRole.value)
                assertSame(replacement, reattached.currentSensors)
            }
        } finally {
            AppSessionStore.clear()
        }
    }

    @Test
    fun roleScreenHoldsTheLinkFromOpeningUntilTheOwnerLeavesIt() = runBlocking {
        val listenerKeepAlive = RecordingKeepAlive()
        val connectorKeepAlive = RecordingKeepAlive()
        val listener =
            AppSessionController(
                sensors = SimulatedSensors(),
                alarmPlayer = RecordingUIAlarmPlayer(),
                keepAlive = listenerKeepAlive,
                lanAddressProvider = { "127.0.0.1" },
                requestedServerPort = 0,
            )
        val connector =
            AppSessionController(
                sensors = SimulatedSensors(),
                alarmPlayer = RecordingUIAlarmPlayer(),
                keepAlive = connectorKeepAlive,
                lanAddressProvider = { "127.0.0.1" },
            )
        try {
            listener.startGuardedSession()
            assertTrue(listenerKeepAlive.linkHeld)
            assertFalse(listenerKeepAlive.active)
            withTimeout(5_000L) {
                listener.serverReady.first { it }
            }

            connector.openCodeEntry()
            assertFalse(connectorKeepAlive.linkHeld)
            val code = assertNotNull(listener.pairingDetails.value).toPairingCode()
            assertTrue(connector.connectWithCode(code).isSuccess)
            assertTrue(connectorKeepAlive.linkHeld)

            connector.changeCode()
            assertFalse(connectorKeepAlive.linkHeld)
            listener.leaveSession()
            assertFalse(listenerKeepAlive.linkHeld)
        } finally {
            connector.close()
            listener.close()
        }
    }

    @Test
    fun settingsAreLoadedAtStartupSavedOnEachChangeAndReportedWhenTheyCannotBeSaved() {
        fun launch(store: SettingsStore) = AppSessionController(
            sensors = SimulatedSensors(),
            alarmPlayer = RecordingUIAlarmPlayer(),
            settingsStore = store,
        )

        val store = InMemorySettingsStore()
        val relay = RelayEndpoint.parse("wss://relay.example.org:8443")
        val changed =
            GuardConfig(
                countdownMillis = 3_000L,
                graceMillis = 30_000L,
                missedHeartbeatThreshold = 10,
                triggers = setOf(TriggerReason.INPUT, TriggerReason.MOTION),
            )
        val controllers = mutableListOf<AppSessionController>()
        try {
            val firstLaunch = launch(store).also { controllers += it }
            assertEquals(GuardConfig(), firstLaunch.config.value)
            assertEquals(Appearance.SYSTEM, firstLaunch.appearance.value)
            assertEquals(RelayEndpoint.DEFAULT, firstLaunch.relayEndpoint.value)
            assertTrue(firstLaunch.updateRelayEndpoint(relay))
            assertTrue(firstLaunch.updateSettings(changed))
            firstLaunch.updateAppearance(Appearance.DARK)
            assertEquals(changed, firstLaunch.config.value)
            assertEquals(Appearance.DARK, firstLaunch.appearance.value)
            assertNull(firstLaunch.settingsError.value)

            // Input cannot be switched off, so the invalid change leaves the saved settings alone.
            assertFailsWith<IllegalArgumentException> {
                firstLaunch.updateSettings(changed.copy(triggers = setOf(TriggerReason.MOTION)))
            }
            assertEquals(changed, firstLaunch.config.value)

            val secondLaunch = launch(store).also { controllers += it }
            assertEquals(changed, secondLaunch.config.value)
            assertEquals(Appearance.DARK, secondLaunch.appearance.value)
            assertEquals(relay, secondLaunch.relayEndpoint.value)
            assertTrue(secondLaunch.updateRelayEndpoint(RelayEndpoint.DEFAULT))
            assertEquals(RelayEndpoint.DEFAULT, decodeSettings(store.read()).relayEndpoint)

            val readOnlyDevice = launch(UnwritableSettingsStore).also { controllers += it }
            readOnlyDevice.updateAppearance(Appearance.LIGHT)
            assertEquals(Appearance.LIGHT, readOnlyDevice.appearance.value)
            assertNotNull(readOnlyDevice.settingsError.value)
            assertTrue(readOnlyDevice.updateSettings(changed))
            assertEquals(changed, readOnlyDevice.config.value)
            assertFalse(readOnlyDevice.updateRelayEndpoint(relay))
            assertEquals(relay, readOnlyDevice.relayEndpoint.value)
            assertNotNull(readOnlyDevice.settingsError.value)
        } finally {
            for (controller in controllers) controller.close()
        }
    }

    @Test
    fun controllerPublishesTheStoredDeviceFingerprintAndReportsAStoreThatCannotSave() = runBlocking {
        fun launch(store: IdentityStore) = AppSessionController(
            sensors = SimulatedSensors(),
            alarmPlayer = RecordingUIAlarmPlayer(),
            identityStore = store,
        )

        val controllers = mutableListOf<AppSessionController>()
        try {
            withTimeout(5_000L) {
                val laptopStore = InMemoryIdentityStore()
                val firstLaunch = launch(laptopStore).also { controllers += it }
                val fingerprint = firstLaunch.deviceFingerprint.filterNotNull().first()
                assertNull(firstLaunch.identityError.value)

                // The relaunch starts only after the first launch has saved its identity.
                val secondLaunch = launch(laptopStore).also { controllers += it }
                assertEquals(fingerprint, secondLaunch.deviceFingerprint.filterNotNull().first())

                val otherDevice = launch(InMemoryIdentityStore()).also { controllers += it }
                assertNotEquals(fingerprint, otherDevice.deviceFingerprint.filterNotNull().first())

                val brokenDevice = launch(UnwritableIdentityStore).also { controllers += it }
                assertNotNull(brokenDevice.identityError.filterNotNull().first())
                assertNull(brokenDevice.deviceFingerprint.value)
            }
        } finally {
            for (controller in controllers) controller.close()
        }
    }

    @Test
    fun expiredCodeIsRefusedAndRegeneratingPairsAndExchangesDeviceNames() {
        runBlocking {
            var now = 10_000L
            val guardedController =
                AppSessionController(
                    sensors = SimulatedSensors().apply { setPower(true) },
                    alarmPlayer = RecordingUIAlarmPlayer(),
                    lanAddressProvider = { "127.0.0.1" },
                    timeProvider = { now },
                    requestedServerPort = 0,
                    deviceNameProvider = { "ThinkPad" },
                )
            val watcherController =
                AppSessionController(
                    sensors = SimulatedSensors(),
                    alarmPlayer = RecordingUIAlarmPlayer(),
                    lanAddressProvider = { "127.0.0.1" },
                    timeProvider = { now },
                    deviceNameProvider = { "Pixel 8" },
                )

            try {
                guardedController.startGuardedSession()
                withTimeout(5_000L) {
                    guardedController.serverReady.first { it }
                }
                val expiredDetails = assertNotNull(guardedController.pairingDetails.value)
                assertEquals("ThinkPad", expiredDetails.listenerName)

                now += ListenerTrust.DEFAULT_PAIRING_TTL_MILLIS
                assertTrue(watcherController.connectWithCode(expiredDetails.toPairingCode()).isSuccess)
                assertEquals("ThinkPad", watcherController.peerName.value)
                val refusedRuntime = assertNotNull(watcherController.runtime.value)
                withTimeout(5_000L) {
                    refusedRuntime.peerAuthFailed.first { it }
                    guardedController.pairingCodeExpired.first { it }
                }
                assertEquals(
                    HandshakeFailure.EXPIRED_TOKEN,
                    watcherController.transport.value
                        ?.securityFailure
                        ?.value,
                )
                assertFalse(guardedController.pairingCodeOpen.value)

                guardedController.regeneratePairingCode()
                assertFalse(guardedController.pairingCodeExpired.value)
                assertTrue(guardedController.pairingCodeOpen.value)
                val freshCode = assertNotNull(guardedController.pairingDetails.value).toPairingCode()
                assertTrue(watcherController.connectWithCode(freshCode).isSuccess)

                val guardedRuntime = assertNotNull(guardedController.runtime.value)
                val watcherRuntime = assertNotNull(watcherController.runtime.value)
                withTimeout(5_000L) {
                    guardedRuntime.peerVerified.first { it }
                    watcherRuntime.peerVerified.first { it }
                    guardedController.peerName.first { it == "Pixel 8" }
                    watcherController.peerName.first { it == "ThinkPad" }
                }
            } finally {
                watcherController.close()
                guardedController.close()
            }
        }
    }

    @Test
    fun shownCodeExpiresOnItsOwnOnceTheClockPassesItsDeadline() {
        runBlocking {
            var now = 10_000L
            val controller =
                AppSessionController(
                    sensors = SimulatedSensors().apply { setPower(true) },
                    alarmPlayer = RecordingUIAlarmPlayer(),
                    lanAddressProvider = { "127.0.0.1" },
                    timeProvider = { now },
                    requestedServerPort = 0,
                )

            try {
                controller.startGuardedSession()
                withTimeout(5_000L) {
                    controller.serverReady.first { it }
                }
                assertTrue(controller.pairingCodeOpen.value)
                assertFalse(controller.pairingCodeExpired.value)

                now += ListenerTrust.DEFAULT_PAIRING_TTL_MILLIS
                withTimeout(5_000L) {
                    controller.pairingCodeExpired.first { it }
                    controller.pairingCodeOpen.first { !it }
                }
            } finally {
                controller.close()
            }
        }
    }

    @Test
    fun deviceNameIsReadOnceAndANewCodeKeepsTheNameTheListenerSigns() {
        runBlocking {
            var lookups = 0
            val guardedSensors = SimulatedSensors().apply { setPower(true) }
            val guardedAlarm = RecordingUIAlarmPlayer()
            val guardedController =
                AppSessionController(
                    sensors = guardedSensors,
                    alarmPlayer = guardedAlarm,
                    lanAddressProvider = { "127.0.0.1" },
                    requestedServerPort = 0,
                    deviceNameProvider = {
                        lookups++
                        "ThinkPad"
                    },
                )
            val watcherController =
                AppSessionController(
                    sensors = SimulatedSensors(),
                    alarmPlayer = RecordingUIAlarmPlayer(),
                    lanAddressProvider = { "127.0.0.1" },
                    deviceNameProvider = { "Pixel 8" },
                )

            try {
                guardedController.startGuardedSession()
                withTimeout(5_000L) {
                    guardedController.serverReady.first { it }
                }
                guardedController.updateAdapters(
                    sensors = guardedSensors,
                    alarmPlayer = guardedAlarm,
                    keepAlive = NoOpSessionKeepAlive,
                    lanAddressProvider = { "127.0.0.1" },
                    deviceNameProvider = { "Renamed" },
                )
                guardedController.regeneratePairingCode()
                val details = assertNotNull(guardedController.pairingDetails.value)
                assertEquals("ThinkPad", details.listenerName)

                assertTrue(watcherController.connectWithCode(details.toPairingCode()).isSuccess)
                val watcherRuntime = assertNotNull(watcherController.runtime.value)
                withTimeout(5_000L) {
                    watcherRuntime.peerVerified.first { it }
                    watcherController.peerName.first { it == "ThinkPad" }
                }
                assertEquals(1, lookups)

                guardedController.startGuardedSession()
                assertEquals("Renamed", guardedController.pairingDetails.value?.listenerName)
            } finally {
                watcherController.close()
                guardedController.close()
            }
        }
    }

    private object UnwritableIdentityStore : IdentityStore {
        override fun read(): ByteArray? = null

        override fun write(encodedIdentity: ByteArray): Unit = throw IllegalStateException("Storage is read-only.")

        override fun clear() = Unit
    }

    private object UnwritableSettingsStore : SettingsStore {
        override fun read(): String? = null

        override fun write(encodedSettings: String): Unit = throw IllegalStateException("Storage is read-only.")
    }

    private class RecordingUIAlarmPlayer : AlarmPlayer {
        var stopCount: Int = 0
            private set

        override fun start() = Unit

        override fun stop() {
            stopCount++
        }
    }
}
