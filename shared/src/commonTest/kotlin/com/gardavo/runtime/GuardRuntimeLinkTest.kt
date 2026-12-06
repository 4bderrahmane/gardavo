package com.gardavo.runtime

import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedState
import com.gardavo.engine.Role
import com.gardavo.engine.TriggerReason
import com.gardavo.engine.WatcherState
import com.gardavo.platform.TimeProvider
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.protocol.ListenerTrust
import com.gardavo.protocol.Message
import com.gardavo.protocol.PeerExpectation
import com.gardavo.protocol.SecureConnection
import com.gardavo.protocol.decodeSealedFrame
import com.gardavo.protocol.encodeMessage
import com.gardavo.sensors.SensorEvent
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
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class GuardRuntimeLinkTest {
    @Test
    fun replayedTamperedAndReflectedFramesAreDroppedWithoutReachingReducer() = runTest {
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
        link.guardEnd.send(Message.Arm(1L))
        runCurrent()

        advanceTimeBy(500L)
        link.guardEnd.send(Message.Heartbeat)
        runCurrent()
        assertEquals(WatcherState.Watching(lastHeartbeatAt = 500L), watcher.watcherState.value)
        val heartbeatFrame = link.framesFromGuard.last()
        assertFalse("Heartbeat" in heartbeatFrame)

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

    @Test
    fun peerReadinessFollowsTheSecuredLinkAndDefaultCountdownCausesNoLinkLossAlarm() = runTest {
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

    @Test
    fun silentPeerIsReportedAfterHandshakeTimeoutAndClearedOnceAConnectionIsSecured() = runTest {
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

    @Test
    fun sendThatFailsWithAChannelCancellationDoesNotStopTheSessionTicker() = runTest {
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
}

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
