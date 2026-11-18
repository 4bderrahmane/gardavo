package com.gardavo.runtime

import com.gardavo.engine.DeviceSnapshot
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedEvent
import com.gardavo.engine.GuardedState
import com.gardavo.engine.Role
import com.gardavo.engine.TriggerReason
import com.gardavo.engine.WatcherState
import com.gardavo.platform.AlarmPlayer
import com.gardavo.platform.SessionKeepAlive
import com.gardavo.platform.SystemTimeProvider
import com.gardavo.platform.TimeProvider
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.protocol.ListenerTrust
import com.gardavo.protocol.Message
import com.gardavo.protocol.PeerExpectation
import com.gardavo.protocol.SecureConnection
import com.gardavo.protocol.decodeSealedFrame
import com.gardavo.protocol.encodeMessage
import com.gardavo.sensors.SensorEvent
import com.gardavo.sensors.Sensors
import com.gardavo.sensors.SimulatedSensors
import com.gardavo.transport.SecureInMemoryTransport
import com.gardavo.transport.TaggedFrame
import com.gardavo.transport.Transport
import com.gardavo.transport.inMemoryTransportPair
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** End-to-end runtime tests using virtual time, in-memory transport, and simulated sensors. */
@OptIn(ExperimentalCoroutinesApi::class)
class GuardRuntimeTest {
    /** The default clock uses the Unix epoch expected by the reducers. */
    @Test
    fun systemTimeProviderReturnsPositiveEpochMilliseconds() {
        assertTrue(SystemTimeProvider.nowMillis() > 0L)
    }

    /** PIN disarm stops monitoring and silences both roles. */
    @Test
    fun armTriggerAndCorrectPinDisarmsAndStopsSessionJobs() =
        runTest {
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

    /** Checks local grace expiry and remote disarm with independent alarm players. */
    @Test
    fun armTriggerAndGraceExpirySoundsAlarmOnBothSidesUntilRemoteDisarm() =
        runTest {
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

    /** Advances virtual time past the heartbeat deadline after traffic stops. */
    @Test
    fun linkLossRaisesLinkLostAlarmOnWatcher() =
        runTest {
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

    /** A relay records real encrypted frames and delivers selected frames to the watcher a second time. */
    @Test
    fun replayedTamperedAndReflectedFramesAreDroppedWithoutReachingReducer() =
        runTest {
            val link = RelayedSecureLink(backgroundScope)
            val watcherAlarm = RecordingAlarmPlayer()
            val watcher =
                GuardRuntime(
                    role = Role.WATCHER,
                    config = GuardConfig(),
                    sensors = SimulatedSensors(),
                    transport = link.watcherEnd,
                    alarmPlayer = watcherAlarm,
                    timeProvider = { testScheduler.currentTime },
                    scope = backgroundScope,
                )
            runCurrent()
            assertTrue(watcher.peerVerified.value)
            watcher.startWatching()
            runCurrent()

            // Record a heartbeat the watcher accepted.
            advanceTimeBy(500L)
            link.guardEnd.send(Message.Heartbeat)
            runCurrent()
            assertEquals(WatcherState.Watching(lastHeartbeatAt = 500L), watcher.watcherState.value)
            val heartbeatFrame = link.framesFromGuard.last()
            assertFalse("Heartbeat" in heartbeatFrame)

            // A replay must leave the original heartbeat timestamp intact.
            advanceTimeBy(500L)
            link.injectToWatcher(heartbeatFrame)
            runCurrent()
            assertEquals(WatcherState.Watching(lastHeartbeatAt = 500L), watcher.watcherState.value)

            // Hold back the original trigger so only the altered frame reaches the watcher.
            link.holdGuardFrames = true
            link.guardEnd.send(Message.Trigger(1L, TriggerReason.INPUT))
            runCurrent()
            val triggerFrame = link.framesFromGuard.last()
            assertFalse("Trigger" in triggerFrame || "INPUT" in triggerFrame)
            val box = decodeSealedFrame(triggerFrame).ciphertextAndTag
            val altered = triggerFrame.replace(box, (if (box.first() == '0') '1' else '0') + box.drop(1))
            link.injectToWatcher(altered)
            runCurrent()
            assertEquals(WatcherState.Watching(lastHeartbeatAt = 500L), watcher.watcherState.value)
            assertFalse(watcherAlarm.playing)

            // The watcher's own frame sent back to it, and a plain message, are ignored too.
            link.injectToWatcher(link.framesFromWatcher.last())
            link.injectToWatcher(encodeMessage(Message.Trigger(1L, TriggerReason.INPUT)))
            runCurrent()
            assertEquals(WatcherState.Watching(lastHeartbeatAt = 500L), watcher.watcherState.value)
            assertFalse(watcherAlarm.playing)

            // The original trigger is a positive control for the link.
            link.injectToWatcher(triggerFrame)
            runCurrent()
            assertEquals(WatcherState.Alarm(TriggerReason.INPUT), watcher.watcherState.value)
            assertTrue(watcherAlarm.playing)
        }

    /** Snapshot failures before and after arming exercise different recovery paths. */
    @Test
    fun failedBaselineRetriesAndFailedPeriodicReadLeavesHeartbeatsRunningWhileCloseReleasesResources() =
        runTest {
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

            // Sensor recovers on the next tick and arms the device.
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

    /** Cancellation of a sensor read ends the operation without scheduling a retry. */
    @Test
    fun cancellationDuringSnapshotPropagatesInsteadOfDispatchingSnapshotFailed() =
        runTest {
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

    /** Competing PIN and arm commands straddle the countdown deadline. */
    @Test
    fun secondArmRequestOrSetPinCannotChangeActivePinAndLateCancelLeavesGuardArmed() =
        runTest {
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

            // Cancel while the countdown is still active.
            guarded.requestArm(pin = "1111")
            runCurrent()
            assertIs<GuardedState.Arming>(guarded.guardedState.value)
            guarded.cancelArming()
            runCurrent()
            assertEquals(GuardedState.Idle, guarded.guardedState.value)

            // Start a new arming countdown and attempt to overwrite the PIN immediately and while arming.
            guarded.requestArm(pin = "2468")
            guarded.requestArm(pin = "9999")
            assertFalse(guarded.setPin("9999"))
            runCurrent()
            assertIs<GuardedState.Arming>(guarded.guardedState.value)
            assertFalse(guarded.setPin("9999"))
            guarded.requestArm(pin = "9999")
            runCurrent()

            // The clock advances even when the countdown state is unchanged.
            advanceTimeBy(300L)
            runCurrent()
            assertIs<GuardedState.Arming>(guarded.guardedState.value)
            assertEquals(300L, guarded.currentTimeMillis.value)

            // Advance past countdown deadline so a late cancel cannot disarm the guard.
            advanceTimeBy(700L)
            guarded.cancelArming()
            runCurrent()
            assertIs<GuardedState.Armed>(guarded.guardedState.value)

            guarded.cancelArming()
            runCurrent()
            assertIs<GuardedState.Armed>(guarded.guardedState.value)

            // Only the PIN from the accepted arm request can disarm this session.
            guarded.submitPin("9999")
            runCurrent()
            assertIs<GuardedState.Armed>(guarded.guardedState.value)

            guarded.submitPin("2468")
            runCurrent()
            assertEquals(GuardedState.Idle, guarded.guardedState.value)
        }

    /** Waits through the standard countdown while the paired watcher is still idle. */
    @Test
    fun peerReadinessFollowsTheSecuredLinkAndDefaultCountdownCausesNoLinkLossAlarm() =
        runTest {
            val config = GuardConfig()
            val clock = TimeProvider { testScheduler.currentTime }
            val link = inMemoryTransportPair()
            val watcherAlarm = RecordingAlarmPlayer()
            val guarded =
                GuardRuntime(
                    role = Role.GUARDED,
                    config = config,
                    sensors = SimulatedSensors().apply { setPower(true) },
                    transport = link.first,
                    alarmPlayer = RecordingAlarmPlayer(),
                    timeProvider = clock,
                    scope = backgroundScope,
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
                )
            runCurrent()
            assertTrue(guarded.peerVerified.value)
            assertTrue(watcher.peerVerified.value)

            // Heartbeats are not overdue while the watcher is idle during the countdown.
            guarded.requestArm(pin = "4321")
            runCurrent()
            advanceTimeBy(9_800L)
            runCurrent()
            assertIs<GuardedState.Arming>(guarded.guardedState.value)
            assertEquals(WatcherState.NotWatching, watcher.watcherState.value)
            assertFalse(watcherAlarm.playing)

            // The arm announcement starts the watcher's heartbeat clock.
            advanceTimeBy(200L)
            runCurrent()
            assertIs<GuardedState.Armed>(guarded.guardedState.value)
            assertIs<WatcherState.Watching>(watcher.watcherState.value)

            // Three missed 2-second heartbeats raise LINK_LOST, and reconnecting does not clear it.
            link.cutLink()
            runCurrent()
            assertFalse(guarded.peerVerified.value)
            assertFalse(watcher.peerVerified.value)
            advanceTimeBy(6_000L)
            runCurrent()
            assertEquals(WatcherState.Alarm(TriggerReason.LINK_LOST), watcher.watcherState.value)
            assertTrue(watcherAlarm.playing)

            link.restoreLink()
            runCurrent()
            assertTrue(guarded.peerVerified.value)
            assertTrue(watcher.peerVerified.value)
            assertEquals(WatcherState.Alarm(TriggerReason.LINK_LOST), watcher.watcherState.value)
            assertTrue(watcherAlarm.playing)
        }

    /** Drops a request and resynchronizes both roles across disarm and re-arming. */
    @Test
    fun lostRemoteDisarmRemainsUnconfirmedUntilResolvedAndCannotDisarmNewlyArmedSession() =
        runTest {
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

            // Start another guard session before the watcher can reconnect.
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

            // The old request must leave the new session armed.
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

    /** Delivers a previously unsent, valid watcher request after the guard has armed again. */
    @Test
    fun disarmInFlightCannotEndALaterSessionOnTheSamePairing() =
        runTest {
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

            fun runtime(
                role: Role,
                transport: Transport,
            ) = GuardRuntime(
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

    /** Drops only the disarm confirmation, then checks recovery and reuse of the authenticated pairing. */
    @Test
    fun lostDisarmConfirmationIsResolvedOnReconnectAndTheNextSessionCanDisarm() =
        runTest {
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

            fun runtime(
                role: Role,
                transport: Transport,
            ) = GuardRuntime(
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

    /** Changes idle timings on an existing pairing, then verifies that an active run keeps its config. */
    @Test
    fun timingUpdateWhileIdleKeepsCountersAndVerifiedPeerAndIsRefusedDuringSession() =
        runTest {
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

            // An idle timing change retains the authenticated peer.
            assertTrue(guarded.updateTimings(countdownMillis = 300L, graceMillis = 700L))
            assertEquals(config.copy(countdownMillis = 300L, graceMillis = 700L), guarded.config.value)
            assertTrue(guarded.peerVerified.value)

            guarded.requestArm(pin = "4826")
            runCurrent()
            assertEquals(GuardedState.Arming(endsAt = 300L), guarded.guardedState.value)
            assertFalse(guarded.updateTimings(countdownMillis = 5_000L, graceMillis = 5_000L))

            // The watcher accepts the Arm announcement that follows the timing change.
            advanceTimeBy(300L)
            runCurrent()
            assertIs<GuardedState.Armed>(guarded.guardedState.value)
            assertIs<WatcherState.Watching>(watcher.watcherState.value)

            sensors.emit(SensorEvent.MotionDetected)
            runCurrent()
            assertEquals(
                GuardedState.Suspicious(reason = TriggerReason.MOTION, deadline = 1_000L),
                guarded.guardedState.value,
            )
            assertFalse(guarded.updateTimings(countdownMillis = 5_000L, graceMillis = 5_000L))
            assertEquals(config.copy(countdownMillis = 300L, graceMillis = 700L), guarded.config.value)

            assertFailsWith<IllegalStateException> {
                watcher.updateTimings(countdownMillis = 300L, graceMillis = 700L)
            }
        }

    /** A restored connection clears the previous handshake timeout. */
    @Test
    fun silentPeerIsReportedAfterHandshakeTimeoutAndClearedOnceAConnectionIsSecured() =
        runTest {
            val config = GuardConfig()
            val link = RelayedSecureLink(backgroundScope, handshakeTimeoutMillis = 1_000L, startWatcherEnd = false)
            val clock = TimeProvider { testScheduler.currentTime }
            val guarded =
                GuardRuntime(
                    role = Role.GUARDED,
                    config = config,
                    sensors = SimulatedSensors(),
                    transport = link.guardEnd,
                    alarmPlayer = RecordingAlarmPlayer(),
                    timeProvider = clock,
                    scope = backgroundScope,
                )

            // The link is open but nothing on the other end starts the key exchange.
            runCurrent()
            assertFalse(guarded.peerVerified.value)
            assertFalse(guarded.peerAuthFailed.value)
            advanceTimeBy(999L)
            runCurrent()
            assertFalse(guarded.peerAuthFailed.value)
            advanceTimeBy(1L)
            runCurrent()
            assertTrue(guarded.peerAuthFailed.value)

            // Start the peer on a new connection to clear the earlier failure.
            link.startWatcherEnd()
            val watcher =
                GuardRuntime(
                    role = Role.WATCHER,
                    config = config,
                    sensors = SimulatedSensors(),
                    transport = link.watcherEnd,
                    alarmPlayer = RecordingAlarmPlayer(),
                    timeProvider = clock,
                    scope = backgroundScope,
                )
            link.reconnect()
            runCurrent()
            assertTrue(guarded.peerVerified.value)
            assertFalse(guarded.peerAuthFailed.value)
            assertTrue(watcher.peerVerified.value)
            advanceTimeBy(5_000L)
            runCurrent()
            assertFalse(guarded.peerAuthFailed.value)
            assertFalse(watcher.peerAuthFailed.value)

            // A dropped link forgets the verification, and a restored one earns it again.
            link.cut()
            runCurrent()
            assertFalse(guarded.peerVerified.value)
            assertFalse(watcher.peerVerified.value)
            link.reconnect()
            runCurrent()
            assertTrue(guarded.peerVerified.value)
            assertTrue(watcher.peerVerified.value)
            advanceTimeBy(5_000L)
            runCurrent()
            assertFalse(guarded.peerAuthFailed.value)
            assertFalse(watcher.peerAuthFailed.value)
        }

    /** A closed transport channel leaves later session ticks running. */
    @Test
    fun sendThatFailsWithAChannelCancellationDoesNotStopTheSessionTicker() =
        runTest {
            val closingTransport =
                object : Transport {
                    override val incoming: Flow<Message> = emptyFlow()
                    override val connected: StateFlow<Boolean> = MutableStateFlow(true)
                    override val secured: StateFlow<Boolean> = MutableStateFlow(true)

                    override suspend fun send(message: Message): Unit = throw CancellationException("Channel was cancelled")
                }
            val sensors = SimulatedSensors().apply { setPower(true) }
            val alarm = RecordingAlarmPlayer()
            val guarded =
                GuardRuntime(
                    role = Role.GUARDED,
                    config = GuardConfig(countdownMillis = 300L, graceMillis = 500L, heartbeatMillis = 200L),
                    sensors = sensors,
                    transport = closingTransport,
                    alarmPlayer = alarm,
                    timeProvider = { testScheduler.currentTime },
                    scope = backgroundScope,
                    tickIntervalMillis = 100L,
                )

            guarded.requestArm(pin = "4826")
            runCurrent()
            advanceTimeBy(300L)
            runCurrent()
            assertIs<GuardedState.Armed>(guarded.guardedState.value)

            // Heartbeats, the trigger report, and the grace deadline all still run.
            advanceTimeBy(400L)
            runCurrent()
            assertIs<GuardedState.Armed>(guarded.guardedState.value)
            sensors.emit(SensorEvent.MotionDetected)
            runCurrent()
            assertIs<GuardedState.Suspicious>(guarded.guardedState.value)
            advanceTimeBy(500L)
            runCurrent()
            assertEquals(GuardedState.Alarm(TriggerReason.MOTION), guarded.guardedState.value)
            assertTrue(alarm.playing)

            guarded.submitPin("4826")
            runCurrent()
            assertEquals(GuardedState.Idle, guarded.guardedState.value)
            assertFalse(alarm.playing)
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

    private class RecordingAlarmPlayer : AlarmPlayer {
        var playing: Boolean = false
            private set

        override fun start() {
            playing = true
        }

        override fun stop() {
            playing = false
        }
    }
}

/** Two secure endpoints with a relay that can record, delay, and inject frames. */
private class RelayedSecureLink(
    private val scope: CoroutineScope,
    handshakeTimeoutMillis: Long = 5_000L,
    startWatcherEnd: Boolean = true,
) {
    private val laptop = DeviceIdentity.generate()
    private val phone = DeviceIdentity.generate()
    private val trust = ListenerTrust(knownPeer = phone.publicKey)
    private val linkOpen = MutableStateFlow(true)
    private val generation = MutableStateFlow(0)
    private val toGuard = Channel<TaggedFrame>(Channel.UNLIMITED)
    private val fromGuard = Channel<TaggedFrame>(Channel.UNLIMITED)
    private val toWatcher = Channel<TaggedFrame>(Channel.UNLIMITED)
    private val fromWatcher = Channel<TaggedFrame>(Channel.UNLIMITED)

    val framesFromGuard = mutableListOf<String>()
    val framesFromWatcher = mutableListOf<String>()
    var holdGuardFrames = false

    val guardEnd =
        SecureInMemoryTransport(toGuard, fromGuard, linkOpen, generation, handshakeTimeoutMillis) {
            SecureConnection.listener(laptop, Role.GUARDED, trust)
        }
    val watcherEnd =
        SecureInMemoryTransport(toWatcher, fromWatcher, linkOpen, generation, handshakeTimeoutMillis) {
            SecureConnection.connector(phone, PeerExpectation.KnownPeer(laptop.publicKey))
        }

    init {
        scope.launch {
            for (frame in fromGuard) {
                framesFromGuard += frame.text
                if (!holdGuardFrames) toWatcher.send(frame)
            }
        }
        scope.launch {
            for (frame in fromWatcher) {
                framesFromWatcher += frame.text
                toGuard.send(frame)
            }
        }
        guardEnd.start(scope)
        if (startWatcherEnd) watcherEnd.start(scope)
    }

    fun startWatcherEnd() = watcherEnd.start(scope)

    suspend fun injectToWatcher(frame: String) = toWatcher.send(TaggedFrame(generation.value, frame))

    fun cut() {
        linkOpen.value = false
    }

    fun reconnect() {
        linkOpen.value = false
        generation.value += 1
        linkOpen.value = true
    }
}
