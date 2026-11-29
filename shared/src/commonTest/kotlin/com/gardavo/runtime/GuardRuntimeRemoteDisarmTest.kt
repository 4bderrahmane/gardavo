package com.gardavo.runtime

import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedState
import com.gardavo.engine.Role
import com.gardavo.engine.TriggerReason
import com.gardavo.engine.WatcherState
import com.gardavo.platform.TimeProvider
import com.gardavo.protocol.Message
import com.gardavo.sensors.SensorEvent
import com.gardavo.sensors.SimulatedSensors
import com.gardavo.transport.Transport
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
class GuardRuntimeRemoteDisarmTest {
    @Test
    fun lostRemoteDisarmRemainsUnconfirmedUntilResolvedAndCannotDisarmNewlyArmedSession() = runTest {
        val config =
            GuardConfig(
                countdownMillis = 500L,
                graceMillis = 300L,
                heartbeatMillis = 400L,
                missedHeartbeatThreshold = 3,
            )
        val link = inMemoryTransportPair()
        val sensors = SimulatedSensors().apply { setPower(true) }
        val guardedAlarm = RecordingAlarmPlayer()
        val watcherAlarm = RecordingAlarmPlayer()
        val clock = TimeProvider { testScheduler.currentTime }

        val guarded =
            GuardRuntime(
                role = Role.GUARDED,
                config = config,
                sensors = sensors,
                transport = link.first,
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
                transport = link.second,
                alarmPlayer = watcherAlarm,
                timeProvider = clock,
                scope = backgroundScope,
                tickIntervalMillis = 100L,
            )

        guarded.requestArm(pin = "1111")
        runCurrent()
        advanceTimeBy(500L)
        runCurrent()
        sensors.emit(SensorEvent.MotionDetected)
        runCurrent()
        advanceTimeBy(300L)
        runCurrent()
        assertEquals(GuardedState.Alarm(TriggerReason.MOTION), guarded.guardedState.value)
        assertEquals(WatcherState.Alarm(TriggerReason.MOTION), watcher.watcherState.value)

        // Local silence precedes confirmation from the disconnected guard.
        link.cutLink()
        watcher.requestDisarm()
        runCurrent()
        assertFalse(watcherAlarm.playing)
        assertEquals(WatcherState.NotWatching, watcher.watcherState.value)
        assertTrue(watcher.remoteDisarmPending.value)
        assertEquals(GuardedState.Alarm(TriggerReason.MOTION), guarded.guardedState.value)

        // Reconnecting reports the guarded alarm state back to the watcher so the owner can disarm.
        link.restoreLink()
        runCurrent()
        assertFalse(watcher.remoteDisarmPending.value)
        assertEquals(WatcherState.Alarm(TriggerReason.MOTION), watcher.watcherState.value)

        watcher.requestDisarm()
        runCurrent()
        assertFalse(watcher.remoteDisarmPending.value)
        assertEquals(WatcherState.NotWatching, watcher.watcherState.value)
        assertEquals(GuardedState.Idle, guarded.guardedState.value)

        guarded.requestArm(pin = "2222")
        runCurrent()
        advanceTimeBy(500L)
        runCurrent()
        assertIs<GuardedState.Armed>(guarded.guardedState.value)
        assertIs<WatcherState.Watching>(watcher.watcherState.value)

        link.cutLink()
        watcher.requestDisarm()
        runCurrent()
        assertTrue(watcher.remoteDisarmPending.value)

        guarded.submitPin("2222")
        runCurrent()
        assertEquals(GuardedState.Idle, guarded.guardedState.value)

        guarded.requestArm(pin = "3333")
        runCurrent()
        advanceTimeBy(500L)
        runCurrent()
        assertIs<GuardedState.Armed>(guarded.guardedState.value)

        link.restoreLink()
        runCurrent()
        assertIs<GuardedState.Armed>(guarded.guardedState.value)
        assertIs<WatcherState.Watching>(watcher.watcherState.value)
        assertFalse(watcher.remoteDisarmPending.value)

        // A guard that stayed idle can confirm the ended session on reconnect.
        link.cutLink()
        watcher.requestDisarm()
        runCurrent()
        assertTrue(watcher.remoteDisarmPending.value)

        guarded.submitPin("3333")
        runCurrent()
        assertEquals(GuardedState.Idle, guarded.guardedState.value)

        link.restoreLink()
        runCurrent()
        assertEquals(GuardedState.Idle, guarded.guardedState.value)
        assertEquals(WatcherState.NotWatching, watcher.watcherState.value)
        assertFalse(watcher.remoteDisarmPending.value)
    }

    @Test
    fun disarmInFlightCannotEndALaterSessionOnTheSamePairing() = runTest {
        val link = inMemoryTransportPair()
        val config = GuardConfig(countdownMillis = 200L)
        val pin =
            kotlin.random.Random
                .nextInt(1000, 10_000)
                .toString()
        val delayedRequests = mutableListOf<Message>()
        val watcherTransport =
            object : Transport by link.second {
                override suspend fun send(message: Message) {
                    if (message is Message.Disarm && delayedRequests.size < 2) {
                        delayedRequests += message
                    } else {
                        link.second.send(message)
                    }
                }
            }

        fun runtime(role: Role, transport: Transport) = GuardRuntime(
            role = role,
            config = config,
            sensors = SimulatedSensors(),
            transport = transport,
            alarmPlayer = RecordingAlarmPlayer(),
            timeProvider = TimeProvider { testScheduler.currentTime },
            scope = backgroundScope,
        )

        val guarded = runtime(Role.GUARDED, link.first)
        val watcher = runtime(Role.WATCHER, watcherTransport)
        try {
            guarded.requestArm(pin)
            runCurrent()
            advanceTimeBy(config.countdownMillis)
            runCurrent()
            watcher.requestDisarm()
            runCurrent()
            assertTrue(watcher.remoteDisarmPending.value)
            watcher.requestDisarm()
            runCurrent()
            assertEquals(2, delayedRequests.size)
            val (request, retry) = delayedRequests
            val oldSessionId = assertIs<Message.Disarm>(request).sessionId
            assertEquals(request, retry)

            guarded.submitPin(pin)
            runCurrent()
            guarded.requestArm()
            runCurrent()
            link.second.send(request)
            runCurrent()
            assertIs<GuardedState.Arming>(guarded.guardedState.value)

            advanceTimeBy(config.countdownMillis)
            runCurrent()
            watcher.requestDisarm(oldSessionId)
            link.second.send(retry)
            runCurrent()
            assertIs<GuardedState.Armed>(guarded.guardedState.value)
            assertIs<WatcherState.Watching>(watcher.watcherState.value)

            watcher.requestDisarm()
            runCurrent()
            assertEquals(GuardedState.Idle, guarded.guardedState.value)
            assertEquals(WatcherState.NotWatching, watcher.watcherState.value)
            assertFalse(watcher.remoteDisarmPending.value)
        } finally {
            watcher.close()
            guarded.close()
        }
    }

    @Test
    fun lostDisarmConfirmationIsResolvedOnReconnectAndTheNextSessionCanDisarm() = runTest {
        val link = inMemoryTransportPair()
        var droppedConfirmation = false
        val guardTransport =
            object : Transport by link.first {
                override suspend fun send(message: Message) {
                    if (message is Message.Disarm && !droppedConfirmation) {
                        droppedConfirmation = true
                    } else {
                        link.first.send(message)
                    }
                }
            }
        val config = GuardConfig(countdownMillis = 200L)
        val clock = TimeProvider { testScheduler.currentTime }

        fun runtime(role: Role, transport: Transport) = GuardRuntime(
            role = role,
            config = config,
            sensors = SimulatedSensors(),
            transport = transport,
            alarmPlayer = RecordingAlarmPlayer(),
            timeProvider = clock,
            scope = backgroundScope,
        )

        val guarded = runtime(Role.GUARDED, guardTransport)
        val watcher = runtime(Role.WATCHER, link.second)
        val pin =
            kotlin.random.Random
                .nextInt(1000, 10_000)
                .toString()

        fun arm() {
            guarded.requestArm(pin)
            runCurrent()
            advanceTimeBy(config.countdownMillis)
            runCurrent()
            assertIs<GuardedState.Armed>(guarded.guardedState.value)
            assertIs<WatcherState.Watching>(watcher.watcherState.value)
        }

        try {
            arm()
            watcher.requestDisarm()
            runCurrent()
            assertTrue(droppedConfirmation)
            assertEquals(GuardedState.Idle, guarded.guardedState.value)
            assertEquals(WatcherState.NotWatching, watcher.watcherState.value)
            assertTrue(watcher.remoteDisarmPending.value)

            link.cutLink()
            runCurrent()
            link.restoreLink()
            runCurrent()
            assertTrue(watcher.peerVerified.value)
            assertFalse(watcher.remoteDisarmPending.value)
            assertEquals(WatcherState.NotWatching, watcher.watcherState.value)

            arm()
            watcher.requestDisarm()
            runCurrent()
            assertEquals(GuardedState.Idle, guarded.guardedState.value)
            assertFalse(watcher.remoteDisarmPending.value)
        } finally {
            watcher.close()
            guarded.close()
        }
    }
}
