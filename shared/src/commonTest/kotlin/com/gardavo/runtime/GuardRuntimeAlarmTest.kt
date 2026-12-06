package com.gardavo.runtime

import com.gardavo.engine.DeviceSnapshot
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedState
import com.gardavo.engine.Role
import com.gardavo.engine.TriggerReason
import com.gardavo.engine.WatcherState
import com.gardavo.platform.TimeProvider
import com.gardavo.protocol.Message
import com.gardavo.sensors.SensorEvent
import com.gardavo.sensors.SimulatedSensors
import com.gardavo.transport.inMemoryTransportPair
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
class GuardRuntimeAlarmTest {
    @Test
    fun armTriggerAndCorrectPinDisarmsAndStopsSessionJobs() = runTest {
        val config =
            GuardConfig(
                countdownMillis = 1_000L,
                graceMillis = 500L,
                heartbeatMillis = 400L,
                missedHeartbeatThreshold = 3,
            )
        val (guardedTransport, watcherTransport) = inMemoryTransportPair()
        val sensors = SimulatedSensors().apply { setPower(true) }
        val guardedAlarm = RecordingAlarmPlayer()
        val watcherAlarm = RecordingAlarmPlayer()
        val clock = TimeProvider { testScheduler.currentTime }

        val guarded =
            GuardRuntime(
                role = Role.GUARDED,
                config = config,
                sensors = sensors,
                transport = guardedTransport,
                alarmPlayer = guardedAlarm,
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
                alarmPlayer = watcherAlarm,
                timeProvider = clock,
                scope = backgroundScope,
                tickIntervalMillis = 100L,
            )

        assertFailsWith<IllegalStateException> {
            guarded.requestArm()
        }

        guarded.requestArm(pin = "4826")
        runCurrent()
        assertIs<GuardedState.Arming>(guarded.guardedState.value)
        assertTrue(guarded.sessionActive.value)

        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(
            GuardedState.Armed(
                snapshot = DeviceSnapshot(onExternalPower = true, attachedDevices = emptySet()),
                lastHeartbeatAt = 1_000L,
            ),
            guarded.guardedState.value,
        )
        assertTrue(guarded.armedScreenVisible.value)
        assertIs<WatcherState.Watching>(watcher.watcherState.value)
        assertTrue(watcher.sessionActive.value)

        sensors.emit(SensorEvent.MotionDetected)
        runCurrent()
        assertIs<GuardedState.Suspicious>(guarded.guardedState.value)
        assertEquals(WatcherState.Alarm(TriggerReason.MOTION), watcher.watcherState.value)
        assertTrue(watcherAlarm.playing)
        assertFalse(guardedAlarm.playing)

        guarded.submitPin("0000")
        runCurrent()
        assertIs<GuardedState.Suspicious>(guarded.guardedState.value)

        guarded.submitPin("4826")
        runCurrent()
        assertEquals(GuardedState.Idle, guarded.guardedState.value)
        assertFalse(guarded.armedScreenVisible.value)
        assertFalse(guardedAlarm.playing)
        assertEquals(WatcherState.NotWatching, watcher.watcherState.value)
        assertFalse(watcherAlarm.playing)
        assertFalse(guarded.sessionActive.value)
        assertFalse(watcher.sessionActive.value)

        advanceTimeBy(10_000L)
        sensors.emit(SensorEvent.InputDetected)
        runCurrent()
        assertEquals(GuardedState.Idle, guarded.guardedState.value)
        assertEquals(WatcherState.NotWatching, watcher.watcherState.value)
    }

    @Test
    fun armTriggerAndGraceExpirySoundsAlarmOnBothSidesUntilRemoteDisarm() = runTest {
        val config =
            GuardConfig(
                countdownMillis = 1_000L,
                graceMillis = 500L,
                heartbeatMillis = 400L,
                missedHeartbeatThreshold = 3,
            )
        val (guardedTransport, watcherTransport) = inMemoryTransportPair()
        val sensors = SimulatedSensors().apply { setPower(true) }
        val guardedAlarm = RecordingAlarmPlayer()
        val watcherAlarm = RecordingAlarmPlayer()
        val clock = TimeProvider { testScheduler.currentTime }

        val guarded =
            GuardRuntime(
                role = Role.GUARDED,
                config = config,
                sensors = sensors,
                transport = guardedTransport,
                alarmPlayer = guardedAlarm,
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
                alarmPlayer = watcherAlarm,
                timeProvider = clock,
                scope = backgroundScope,
                tickIntervalMillis = 100L,
            )

        guarded.setPin("9173")
        guarded.requestArm()
        runCurrent()

        advanceTimeBy(1_000L)
        runCurrent()
        assertIs<GuardedState.Armed>(guarded.guardedState.value)
        assertIs<WatcherState.Watching>(watcher.watcherState.value)

        sensors.setPower(false)
        advanceTimeBy(100L)
        runCurrent()
        assertEquals(
            GuardedState.Suspicious(reason = TriggerReason.POWER_CHANGED, deadline = 1_600L),
            guarded.guardedState.value,
        )
        assertEquals(WatcherState.Alarm(TriggerReason.POWER_CHANGED), watcher.watcherState.value)
        assertTrue(watcherAlarm.playing)
        assertFalse(guardedAlarm.playing)

        advanceTimeBy(500L)
        runCurrent()
        assertEquals(GuardedState.Alarm(TriggerReason.POWER_CHANGED), guarded.guardedState.value)
        assertTrue(guardedAlarm.playing)
        assertTrue(watcherAlarm.playing)

        watcher.requestDisarm()
        runCurrent()
        assertEquals(WatcherState.NotWatching, watcher.watcherState.value)
        assertEquals(GuardedState.Idle, guarded.guardedState.value)
        assertFalse(watcherAlarm.playing)
        assertFalse(guardedAlarm.playing)
        assertFalse(guarded.armedScreenVisible.value)
        assertFalse(guarded.sessionActive.value)
        assertFalse(watcher.sessionActive.value)
    }

    @Test
    fun linkLossRaisesLinkLostAlarmOnWatcher() = runTest {
        val config =
            GuardConfig(
                countdownMillis = 600L,
                graceMillis = 500L,
                heartbeatMillis = 400L,
                missedHeartbeatThreshold = 3,
            )
        val link = inMemoryTransportPair()
        val (guardedTransport, watcherTransport) = link
        val sensors = SimulatedSensors().apply { setPower(true) }
        val guardedAlarm = RecordingAlarmPlayer()
        val watcherAlarm = RecordingAlarmPlayer()
        val clock = TimeProvider { testScheduler.currentTime }

        val guarded =
            GuardRuntime(
                role = Role.GUARDED,
                config = config,
                sensors = sensors,
                transport = guardedTransport,
                alarmPlayer = guardedAlarm,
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
                alarmPlayer = watcherAlarm,
                timeProvider = clock,
                scope = backgroundScope,
                tickIntervalMillis = 100L,
            )

        guarded.requestArm(pin = "1111")
        runCurrent()

        advanceTimeBy(600L)
        runCurrent()
        assertIs<GuardedState.Armed>(guarded.guardedState.value)
        assertIs<WatcherState.Watching>(watcher.watcherState.value)

        advanceTimeBy(800L)
        runCurrent()
        assertEquals(WatcherState.Watching(lastHeartbeatAt = 1_400L), watcher.watcherState.value)
        assertFalse(watcherAlarm.playing)

        link.cutLink()
        assertFalse(watcherTransport.connected.value)
        advanceTimeBy(1_200L)
        runCurrent()
        assertEquals(WatcherState.Alarm(TriggerReason.LINK_LOST), watcher.watcherState.value)
        assertTrue(watcherAlarm.playing)
    }

    @Test
    fun triggerReportRaisesTheAlarmOnAWatcherThatMissedTheArmAnnouncement() = runTest {
        val (guardedTransport, watcherTransport) = inMemoryTransportPair()
        val watcherAlarm = RecordingAlarmPlayer()
        val watcher =
            GuardRuntime(
                role = Role.WATCHER,
                config = GuardConfig(),
                sensors = SimulatedSensors(),
                transport = watcherTransport,
                alarmPlayer = watcherAlarm,
                timeProvider = { testScheduler.currentTime },
                scope = backgroundScope,
            )
        runCurrent()
        assertEquals(WatcherState.NotWatching, watcher.watcherState.value)

        guardedTransport.send(Message.Trigger(7L, TriggerReason.POWER_CHANGED))
        runCurrent()

        assertEquals(WatcherState.Alarm(TriggerReason.POWER_CHANGED), watcher.watcherState.value)
        assertEquals(WatchedSession(id = 7L, armed = true), watcher.watchedSession.value)
        assertTrue(watcherAlarm.playing)
    }

    @Test
    fun aGuardWithItsSirenOffStaysQuietWhileTheWatcherSoundsTheAlarm() = runTest {
        val config = GuardConfig(countdownMillis = 500L, graceMillis = 300L, sirenEnabled = false)
        val (guardedTransport, watcherTransport) = inMemoryTransportPair()
        val sensors = SimulatedSensors().apply { setPower(true) }
        val guardedAlarm = RecordingAlarmPlayer()
        val watcherAlarm = RecordingAlarmPlayer()
        val clock = TimeProvider { testScheduler.currentTime }
        val guarded =
            GuardRuntime(
                role = Role.GUARDED,
                config = config,
                sensors = sensors,
                transport = guardedTransport,
                alarmPlayer = guardedAlarm,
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
                alarmPlayer = watcherAlarm,
                timeProvider = clock,
                scope = backgroundScope,
                tickIntervalMillis = 100L,
            )

        guarded.requestArm(pin = "1111")
        advanceTimeBy(600L)
        runCurrent()
        assertIs<WatcherState.Watching>(watcher.watcherState.value)

        sensors.emit(SensorEvent.MotionDetected)
        advanceTimeBy(400L)
        runCurrent()
        assertEquals(GuardedState.Alarm(TriggerReason.MOTION), guarded.guardedState.value)
        assertFalse(guardedAlarm.playing)
        assertEquals(WatcherState.Alarm(TriggerReason.MOTION), watcher.watcherState.value)
        assertTrue(watcherAlarm.playing)
    }
}
