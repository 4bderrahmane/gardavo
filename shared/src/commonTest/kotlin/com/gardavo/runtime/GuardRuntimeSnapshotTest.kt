package com.gardavo.runtime

import com.gardavo.engine.DeviceSnapshot
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedEvent
import com.gardavo.engine.GuardedState
import com.gardavo.engine.Role
import com.gardavo.engine.WatcherState
import com.gardavo.platform.SessionKeepAlive
import com.gardavo.platform.TimeProvider
import com.gardavo.sensors.SensorEvent
import com.gardavo.sensors.Sensors
import com.gardavo.sensors.SimulatedSensors
import com.gardavo.transport.inMemoryTransportPair
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class GuardRuntimeSnapshotTest {
    @Test
    fun failedBaselineRetriesAndFailedPeriodicReadLeavesHeartbeatsRunningWhileCloseReleasesResources() = runTest {
        val config =
            GuardConfig(
                countdownMillis = 1_000L,
                graceMillis = 500L,
                heartbeatMillis = 400L,
                missedHeartbeatThreshold = 3,
            )
        val (guardedTransport, watcherTransport) = inMemoryTransportPair()
        val delegateSensors = SimulatedSensors().apply { setPower(true) }
        var shouldThrowSnapshot = true
        val flakySensors =
            object : Sensors {
                override val events: Flow<SensorEvent> = delegateSensors.events

                override suspend fun snapshot(): DeviceSnapshot {
                    if (shouldThrowSnapshot) {
                        throw IllegalStateException("Transient sensor failure")
                    }
                    return delegateSensors.snapshot()
                }
            }
        val guardedAlarm = RecordingAlarmPlayer()
        val watcherAlarm = RecordingAlarmPlayer()
        val keepAlive = RecordingKeepAlive()
        val clock = TimeProvider { testScheduler.currentTime }

        val guarded =
            GuardRuntime(
                role = Role.GUARDED,
                config = config,
                sensors = flakySensors,
                transport = guardedTransport,
                alarmPlayer = guardedAlarm,
                timeProvider = clock,
                keepAlive = keepAlive,
                scope = backgroundScope,
                tickIntervalMillis = 100L,
            )
        val watcher =
            GuardRuntime(
                role = Role.WATCHER,
                config = config,
                sensors = SimulatedSensors(),
                transport = watcherTransport,
                alarmPlayer = watcherAlarm,
                timeProvider = clock,
                scope = backgroundScope,
                tickIntervalMillis = 100L,
            )

        guarded.requestArm(pin = "1357")
        runCurrent()
        assertTrue(keepAlive.active)

        // Fail the initial baseline at the countdown deadline.
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(GuardedState.Arming(endsAt = 1_000L, snapshotRequested = false), guarded.guardedState.value)

        shouldThrowSnapshot = false
        advanceTimeBy(100L)
        runCurrent()
        assertIs<GuardedState.Armed>(guarded.guardedState.value)
        assertEquals(WatcherState.Watching(lastHeartbeatAt = 1_100L), watcher.watcherState.value)

        // Later sensor failures must leave heartbeat delivery running.
        shouldThrowSnapshot = true
        advanceTimeBy(2_000L)
        runCurrent()
        assertIs<GuardedState.Armed>(guarded.guardedState.value)
        assertIs<WatcherState.Watching>(watcher.watcherState.value)
        assertFalse(watcherAlarm.playing)

        // Closing an alarming runtime must release both audio and power locks.
        delegateSensors.emit(SensorEvent.InputDetected)
        runCurrent()
        advanceTimeBy(500L)
        runCurrent()
        assertTrue(guardedAlarm.playing)

        guarded.close()
        assertFalse(guardedAlarm.playing)
        assertFalse(guarded.armedScreenVisible.value)
        assertFalse(guarded.sessionActive.value)
        assertFalse(guarded.hasPinConfigured())
        assertFalse(keepAlive.active)
    }

    @Test
    fun cancellationDuringSnapshotPropagatesInsteadOfDispatchingSnapshotFailed() = runTest {
        val cancellingSensors =
            object : Sensors {
                override val events: Flow<SensorEvent> = emptyFlow()

                override suspend fun snapshot(): DeviceSnapshot = throw CancellationException("Cancelled snapshot")
            }
        val (guardedTransport, _) = inMemoryTransportPair()
        val clock = TimeProvider { testScheduler.currentTime }
        val guarded =
            GuardRuntime(
                role = Role.GUARDED,
                config = GuardConfig(countdownMillis = 100L),
                sensors = cancellingSensors,
                transport = guardedTransport,
                alarmPlayer = RecordingAlarmPlayer(),
                timeProvider = clock,
                scope = backgroundScope,
            )

        guarded.setPin("1234")
        guarded.dispatchGuarded(GuardedEvent.ArmRequested)
        advanceTimeBy(100L)
        assertFailsWith<CancellationException> {
            guarded.dispatchGuarded(GuardedEvent.Tick)
        }
        assertEquals(GuardedState.Arming(endsAt = 100L, snapshotRequested = true), guarded.guardedState.value)
    }

    private class RecordingKeepAlive : SessionKeepAlive {
        var active: Boolean = false
            private set

        override fun acquire() {
            active = true
        }

        override fun release() {
            active = false
        }
    }
}
