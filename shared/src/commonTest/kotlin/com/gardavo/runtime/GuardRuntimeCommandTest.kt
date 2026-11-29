package com.gardavo.runtime

import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedState
import com.gardavo.engine.Role
import com.gardavo.engine.TriggerReason
import com.gardavo.engine.WatcherState
import com.gardavo.platform.TimeProvider
import com.gardavo.sensors.SensorEvent
import com.gardavo.sensors.SimulatedSensors
import com.gardavo.transport.inMemoryTransportPair
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class GuardRuntimeCommandTest {
    @Test
    fun secondArmRequestOrSetPinCannotChangeActivePinAndLateCancelLeavesGuardArmed() = runTest {
        val config = GuardConfig(countdownMillis = 1_000L, graceMillis = 500L)
        val (guardedTransport, _) = inMemoryTransportPair()
        val sensors = SimulatedSensors().apply { setPower(true) }
        val clock = TimeProvider { testScheduler.currentTime }
        val guarded =
            GuardRuntime(
                role = Role.GUARDED,
                config = config,
                sensors = sensors,
                transport = guardedTransport,
                alarmPlayer = RecordingAlarmPlayer(),
                timeProvider = clock,
                scope = backgroundScope,
                tickIntervalMillis = 100L,
            )

        guarded.requestArm(pin = "1111")
        runCurrent()
        assertIs<GuardedState.Arming>(guarded.guardedState.value)
        guarded.cancelArming()
        runCurrent()
        assertEquals(GuardedState.Idle, guarded.guardedState.value)

        guarded.requestArm(pin = "2468")
        guarded.requestArm(pin = "9999")
        assertFalse(guarded.setPin("9999"))
        runCurrent()
        assertIs<GuardedState.Arming>(guarded.guardedState.value)
        assertFalse(guarded.setPin("9999"))
        guarded.requestArm(pin = "9999")
        runCurrent()

        advanceTimeBy(300L)
        runCurrent()
        assertIs<GuardedState.Arming>(guarded.guardedState.value)
        assertEquals(300L, guarded.currentTimeMillis.value)

        // Cancel at the exact countdown deadline.
        advanceTimeBy(700L)
        guarded.cancelArming()
        runCurrent()
        assertIs<GuardedState.Armed>(guarded.guardedState.value)

        guarded.cancelArming()
        runCurrent()
        assertIs<GuardedState.Armed>(guarded.guardedState.value)

        guarded.submitPin("9999")
        runCurrent()
        assertIs<GuardedState.Armed>(guarded.guardedState.value)

        guarded.submitPin("2468")
        runCurrent()
        assertEquals(GuardedState.Idle, guarded.guardedState.value)
    }

    @Test
    fun configUpdateWhileIdleKeepsCountersAndVerifiedPeerAndIsRefusedDuringSession() = runTest {
        val config = GuardConfig(countdownMillis = 1_000L, graceMillis = 500L, heartbeatMillis = 400L)
        val (guardedTransport, watcherTransport) = inMemoryTransportPair()
        val sensors = SimulatedSensors().apply { setPower(true) }
        val clock = TimeProvider { testScheduler.currentTime }
        val guarded =
            GuardRuntime(
                role = Role.GUARDED,
                config = config,
                sensors = sensors,
                transport = guardedTransport,
                alarmPlayer = RecordingAlarmPlayer(),
                timeProvider = clock,
                scope = backgroundScope,
                tickIntervalMillis = 100L,
            )
        val watcher =
            GuardRuntime(
                role = Role.WATCHER,
                config = config,
                sensors = SimulatedSensors(),
                transport = watcherTransport,
                alarmPlayer = RecordingAlarmPlayer(),
                timeProvider = clock,
                scope = backgroundScope,
                tickIntervalMillis = 100L,
            )
        runCurrent()
        assertTrue(guarded.peerVerified.value)
        assertTrue(watcher.peerVerified.value)

        // An idle change retains the authenticated peer. Movement is switched off for this session.
        val updated =
            config.copy(
                countdownMillis = 300L,
                graceMillis = 700L,
                triggers = GuardConfig.GUARD_TRIGGERS - TriggerReason.MOTION,
            )
        assertTrue(guarded.updateConfig(updated))
        assertEquals(updated, guarded.config.value)
        assertTrue(guarded.peerVerified.value)
        assertTrue(watcher.updateConfig(config.copy(missedHeartbeatThreshold = 5)))
        assertEquals(5, watcher.config.value.missedHeartbeatThreshold)

        guarded.requestArm(pin = "4826")
        runCurrent()
        assertEquals(GuardedState.Arming(endsAt = 300L), guarded.guardedState.value)
        assertFalse(guarded.updateConfig(config))

        // The watcher accepts the Arm announcement that follows the change, then refuses changes too.
        advanceTimeBy(300L)
        runCurrent()
        assertIs<GuardedState.Armed>(guarded.guardedState.value)
        assertIs<WatcherState.Watching>(watcher.watcherState.value)
        assertFalse(watcher.updateConfig(config))
        assertEquals(5, watcher.config.value.missedHeartbeatThreshold)

        sensors.emit(SensorEvent.MotionDetected)
        runCurrent()
        assertIs<GuardedState.Armed>(guarded.guardedState.value)
        sensors.reportInput()
        runCurrent()
        assertEquals(
            GuardedState.Suspicious(reason = TriggerReason.INPUT, deadline = 1_000L),
            guarded.guardedState.value,
        )
        assertFalse(guarded.updateConfig(config))
        assertEquals(updated, guarded.config.value)
    }
}
