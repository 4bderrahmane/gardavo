package com.gardavo.session

import com.gardavo.engine.GuardedState
import com.gardavo.engine.Role
import com.gardavo.engine.TriggerReason
import com.gardavo.engine.WatcherState
import com.gardavo.platform.AlarmPlayer
import com.gardavo.platform.NoOpSessionKeepAlive
import com.gardavo.protocol.IdentityStore
import com.gardavo.protocol.InMemoryIdentityStore
import com.gardavo.sensors.SimulatedSensors
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Session navigation, pairing, adapter retention, and teardown. */
class AppSessionControllerTest {
    /** Both roles release their transports when the controllers leave the session. */
    @Test
    fun guardedAndWatcherControllersPairRunSessionAndCleanUpOnExit() {
        runBlocking {
            val guardedAlarm = RecordingUiAlarmPlayer()
            val watcherAlarm = RecordingUiAlarmPlayer()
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

                guardedController.updateTimings(countdownMillis = 3_000L, graceMillis = 4_000L)
                assertEquals(3_000L, guardedController.config.value.countdownMillis)
                assertEquals(4_000L, guardedController.config.value.graceMillis)

                val firstTicket = assertNotNull(guardedController.pairingDetails.value).toPairingTicket()
                guardedController.regenerateGuardedTicket()
                val secondTicket = assertNotNull(guardedController.pairingDetails.value).toPairingTicket()
                assertNotEquals(firstTicket, secondTicket)

                watcherController.startWatcherSession()
                assertEquals(Role.WATCHER, watcherController.selectedRole.value)
                assertTrue(watcherController.connectWatcherTicket("invalid-ticket").isFailure)
                assertNotNull(watcherController.setupError.value)

                assertTrue(watcherController.connectWatcherTicket(secondTicket).isSuccess)
                assertNull(watcherController.setupError.value)

                val guardedRuntime = assertNotNull(guardedController.runtime.value)
                val watcherRuntime = assertNotNull(watcherController.runtime.value)
                withTimeout(5_000L) {
                    guardedRuntime.peerVerified.first { it }
                    watcherRuntime.peerVerified.first { it }
                }

                // Leaving the session disposes the runtime, transport, and audio.
                watcherController.leaveSession()
                assertNull(watcherController.selectedRole.value)
                assertNull(watcherController.runtime.value)
                assertNull(watcherController.transport.value)

                guardedController.leaveSession()
                assertNull(guardedController.selectedRole.value)
                assertNull(guardedController.runtime.value)
                assertNull(guardedController.transport.value)
                assertTrue(guardedAlarm.stopCount > 0)
            } finally {
                watcherController.close()
                guardedController.close()
            }
        }
    }

    /** Changing timings preserves the peer connection and its next arm announcement. */
    @Test
    fun timingChangeAfterPairingKeepsVerifiedRuntimeAndWatcherStillSeesGuardArm() {
        runBlocking {
            val guardedController =
                AppSessionController(
                    sensors = SimulatedSensors().apply { setPower(true) },
                    alarmPlayer = RecordingUiAlarmPlayer(),
                    lanAddressProvider = { "127.0.0.1" },
                    requestedServerPort = 0,
                )
            val watcherController =
                AppSessionController(
                    sensors = SimulatedSensors(),
                    alarmPlayer = RecordingUiAlarmPlayer(),
                    lanAddressProvider = { "127.0.0.1" },
                )

            try {
                guardedController.startGuardedSession()
                withTimeout(5_000L) {
                    guardedController.serverReady.first { it }
                }
                val ticket = assertNotNull(guardedController.pairingDetails.value).toPairingTicket()
                watcherController.startWatcherSession()
                assertTrue(watcherController.connectWatcherTicket(ticket).isSuccess)

                val guardedRuntime = assertNotNull(guardedController.runtime.value)
                val watcherRuntime = assertNotNull(watcherController.runtime.value)
                withTimeout(5_000L) {
                    guardedRuntime.peerVerified.first { it }
                    watcherRuntime.peerVerified.first { it }
                }

                // A timing change should preserve the live pairing and runtime.
                guardedController.updateTimings(countdownMillis = 300L, graceMillis = 8_000L)
                assertSame(guardedRuntime, guardedController.runtime.value)
                assertEquals(300L, guardedRuntime.config.value.countdownMillis)
                assertEquals(8_000L, guardedController.config.value.graceMillis)
                assertTrue(guardedRuntime.peerVerified.value)

                guardedRuntime.requestArm(pin = "4826")
                withTimeout(5_000L) {
                    guardedRuntime.guardedState.first { it is GuardedState.Armed }
                    watcherRuntime.watcherState.first { it is WatcherState.Watching }
                }

                // A running session keeps the timings it started with.
                guardedController.updateTimings(countdownMillis = 5_000L, graceMillis = 4_000L)
                assertEquals(300L, guardedController.config.value.countdownMillis)
                assertEquals(8_000L, guardedRuntime.config.value.graceMillis)
            } finally {
                watcherController.close()
                guardedController.close()
            }
        }
    }

    /** An armed screen must report input to its retained runtime even when the host supplies new adapters. */
    @Test
    fun appSessionStorePreservesActiveSessionAcrossReattachment() =
        runBlocking {
            AppSessionStore.clear()

            fun attach(sensors: SimulatedSensors) =
                AppSessionStore.getOrCreate(
                    sensors = sensors,
                    alarmPlayer = RecordingUiAlarmPlayer(),
                    keepAlive = NoOpSessionKeepAlive,
                    lanAddressProvider = { "127.0.0.1" },
                )

            try {
                val controller = attach(SimulatedSensors())
                controller.updateTimings(countdownMillis = 100L, graceMillis = 5_000L)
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

    /** The same store restores a device ID across launches. A separate store gets a new ID. */
    @Test
    fun controllerPublishesTheStoredDeviceFingerprintAndReportsAStoreThatCannotSave() =
        runBlocking {
            fun launch(store: IdentityStore) =
                AppSessionController(
                    sensors = SimulatedSensors(),
                    alarmPlayer = RecordingUiAlarmPlayer(),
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
                controllers.forEach { it.close() }
            }
        }

    private object UnwritableIdentityStore : IdentityStore {
        override fun read(): ByteArray? = null

        override fun write(encodedIdentity: ByteArray): Unit = throw IllegalStateException("Storage is read-only.")

        override fun clear() = Unit
    }

    private class RecordingUiAlarmPlayer : AlarmPlayer {
        var stopCount: Int = 0
            private set

        override fun start() = Unit

        override fun stop() {
            stopCount++
        }
    }
}
