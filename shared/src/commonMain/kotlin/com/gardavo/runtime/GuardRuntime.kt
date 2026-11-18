package com.gardavo.runtime

import com.gardavo.engine.DeviceSnapshot
import com.gardavo.engine.Effect
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedEvent
import com.gardavo.engine.GuardedState
import com.gardavo.engine.Role
import com.gardavo.engine.TriggerReason
import com.gardavo.engine.WatcherEvent
import com.gardavo.engine.WatcherState
import com.gardavo.engine.reduceGuarded
import com.gardavo.engine.reduceWatcher
import com.gardavo.platform.AlarmPlayer
import com.gardavo.platform.NoOpSessionKeepAlive
import com.gardavo.platform.NotificationSink
import com.gardavo.platform.SessionKeepAlive
import com.gardavo.platform.SystemTimeProvider
import com.gardavo.platform.TimeProvider
import com.gardavo.protocol.Message
import com.gardavo.sensors.SensorEvent
import com.gardavo.sensors.Sensors
import com.gardavo.transport.Transport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/** Guard session last announced to the watcher, including its countdown. */
internal data class WatchedSession(
    val id: Long,
    val armed: Boolean,
)

/** Serializes events for one session and executes reducer effects in order. */
@OptIn(ExperimentalAtomicApi::class)
class GuardRuntime(
    /** This device's role for the session. */
    val role: Role,
    config: GuardConfig,
    /** Sensor adapter shared with the armed screen for input reporting. */
    internal val sensors: Sensors,
    transport: Transport,
    private val alarmPlayer: AlarmPlayer,
    private val timeProvider: TimeProvider = SystemTimeProvider,
    private val notificationSink: NotificationSink = NotificationSink {},
    private val keepAlive: SessionKeepAlive = NoOpSessionKeepAlive,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val tickIntervalMillis: Long? = null,
) {
    private val runtimeScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    private val eventMutex = Mutex()

    // Guard the idle check and the command it authorizes together. Acquire this lock before the PIN vault's
    // lock.
    private val idleCommandLock = Any()

    private val pendingGuardedEvents = ArrayDeque<GuardedEvent>()
    private val pendingWatcherEvents = ArrayDeque<WatcherEvent>()
    private val armInFlight = AtomicBoolean(false)
    private val pinVault = PinVault()
    private val peer = PeerChannel(transport)

    private val _config = MutableStateFlow(config)
    private val _guardedState = MutableStateFlow<GuardedState>(GuardedState.Idle)
    private val _watcherState = MutableStateFlow<WatcherState>(WatcherState.NotWatching)
    private val _armedScreenVisible = MutableStateFlow(false)
    private val _lastNotification = MutableStateFlow<String?>(null)
    private val _sessionActive = MutableStateFlow(false)
    private val _remoteDisarmPending = MutableStateFlow(false)
    private val _audioAvailable = MutableStateFlow(alarmPlayer.audioAvailable)
    private val _currentTimeMillis = MutableStateFlow(timeProvider.nowMillis())

    private var sessionJob: Job? = null

    // Keep the last ID while idle so a reconnect can confirm which session ended.
    private var guardedSessionId: Long? = null

    // Use wall-clock time as the ID and advance past the previous ID if the clock repeats or moves backwards
    // during this runtime.
    private fun nextSessionId(now: Long): Long = maxOf(now, (guardedSessionId ?: 0L) + 1L)

    private val observedSession = MutableStateFlow<WatchedSession?>(null)

    /** Remains available while a remote disarm awaits confirmation. */
    internal val watchedSession: StateFlow<WatchedSession?> = observedSession.asStateFlow()

    /** Timings used by the reducers. Only an idle guard can change them. */
    val config: StateFlow<GuardConfig> = _config.asStateFlow()

    /** Latest state published by the guarded reducer. */
    val guardedState: StateFlow<GuardedState> = _guardedState.asStateFlow()

    /** Latest state published by the watcher reducer. */
    val watcherState: StateFlow<WatcherState> = _watcherState.asStateFlow()

    /** Visibility requested by the guarded reducer's screen effects. */
    val armedScreenVisible: StateFlow<Boolean> = _armedScreenVisible.asStateFlow()

    /** Latest in-app notice, or null after dismissal. */
    val lastNotification: StateFlow<String?> = _lastNotification.asStateFlow()

    /** True while this runtime owns an active session. */
    val sessionActive: StateFlow<Boolean> = _sessionActive.asStateFlow()

    /** True once the peer authenticates on this connection. */
    val peerVerified: StateFlow<Boolean> = peer.peerVerified

    /** True after a handshake refusal or timeout. */
    val peerAuthFailed: StateFlow<Boolean> = peer.peerAuthFailed

    /** True until the guard confirms or reports its current session. */
    val remoteDisarmPending: StateFlow<Boolean> = _remoteDisarmPending.asStateFlow()

    /** Audio availability reported by the local alarm player. */
    val audioAvailable: StateFlow<Boolean> = _audioAvailable.asStateFlow()

    /** Latest runtime clock reading for screen deadlines, in epoch milliseconds. */
    val currentTimeMillis: StateFlow<Long> = _currentTimeMillis.asStateFlow()

    init {
        peer.start(
            scope = runtimeScope,
            onLinkUp = {
                eventMutex.withLock {
                    sendConnectionSyncLocked()
                }
            },
            onPayload = { message ->
                eventMutex.withLock {
                    when (role) {
                        Role.GUARDED -> receiveWatcherMessageLocked(message)
                        Role.WATCHER -> receiveGuardedMessageLocked(message)
                    }
                }
            },
        )
    }

    private suspend fun receiveWatcherMessageLocked(message: Message) {
        when (message) {
            is Message.Disarm -> {
                if (message.sessionId == guardedSessionId && _guardedState.value != GuardedState.Idle) {
                    processGuardedEventLocked(GuardedEvent.DisarmReceived)
                } else {
                    sendGuardedStateLocked()
                }
            }

            Message.Heartbeat -> {
                sendGuardedStateLocked()
            }

            is Message.Arming, is Message.Arm, is Message.Trigger -> {}
        }
    }

    private suspend fun receiveGuardedMessageLocked(message: Message) {
        when (message) {
            Message.Heartbeat -> {
                processWatcherEventLocked(WatcherEvent.HeartbeatReceived)
            }

            is Message.Arming -> {
                observeSessionLocked(message.sessionId, armed = false)
            }

            is Message.Arm -> {
                observeSessionLocked(message.sessionId, armed = true)
                processWatcherEventLocked(WatcherEvent.ArmReceived)
            }

            is Message.Trigger -> {
                observeSessionLocked(message.sessionId, armed = true)
                if (_watcherState.value == WatcherState.NotWatching) {
                    processWatcherEventLocked(WatcherEvent.WatchStarted)
                }
                processWatcherEventLocked(WatcherEvent.TriggerReceived(message.reason))
            }

            is Message.Disarm -> {
                val watched = observedSession.value?.id
                if (watched == null || message.sessionId >= watched) {
                    observedSession.value = null
                    _remoteDisarmPending.value = false
                    processWatcherEventLocked(WatcherEvent.DisarmReceived)
                }
            }
        }
    }

    private suspend fun observeSessionLocked(
        sessionId: Long,
        armed: Boolean,
    ) {
        val previous = observedSession.value?.id
        if (previous != null && previous != sessionId) {
            // Seeing a later countdown also settles a session that ended while the link was down.
            processWatcherEventLocked(WatcherEvent.DisarmReceived)
        }
        observedSession.value = WatchedSession(sessionId, armed)
        _remoteDisarmPending.value = false
    }

    /** Stores a digest for the next session. Returns false if the guard is arming or already active. */
    fun setPin(pin: String): Boolean {
        check(role == Role.GUARDED) { "Only a guarded runtime can configure a PIN." }
        require(pin.isNotBlank()) { "PIN must not be blank." }
        synchronized(idleCommandLock) {
            if (_guardedState.value != GuardedState.Idle || armInFlight.load()) {
                return false
            }
            pinVault.configure(pin)
            return true
        }
    }

    /**
     * Changes the next session's timings in place, preserving the pairing. Returns false unless the guard is
     * idle with no arm request pending.
     */
    fun updateTimings(
        countdownMillis: Long,
        graceMillis: Long,
    ): Boolean {
        check(role == Role.GUARDED) { "Only a guarded runtime can change its timings." }
        require(countdownMillis > 0L) { "Countdown duration must be positive." }
        require(graceMillis > 0L) { "Grace duration must be positive." }
        synchronized(idleCommandLock) {
            if (_guardedState.value != GuardedState.Idle || armInFlight.load()) {
                return false
            }
            _config.value = _config.value.copy(countdownMillis = countdownMillis, graceMillis = graceMillis)
            return true
        }
    }

    /** Returns `true` if the owner has configured a PIN for this guarded runtime. */
    fun hasPinConfigured(): Boolean = pinVault.isConfigured

    /** Arms an idle guard with [pin]. A second request cannot replace the PIN already in use. */
    fun requestArm(pin: String) {
        check(role == Role.GUARDED) { "Only a guarded runtime can arm." }
        require(pin.isNotBlank()) { "PIN must not be blank." }
        synchronized(idleCommandLock) {
            if (_guardedState.value != GuardedState.Idle || !armInFlight.compareAndSet(false, true)) {
                return
            }
            pinVault.stage(pin)
        }
        runtimeScope.launch {
            eventMutex.withLock {
                try {
                    if (_guardedState.value == GuardedState.Idle) {
                        if (pinVault.activateStaged()) {
                            processGuardedEventLocked(GuardedEvent.ArmRequested)
                        }
                    } else {
                        pinVault.discardStaged()
                    }
                } finally {
                    armInFlight.store(false)
                }
            }
        }
    }

    /** Starts the arming countdown on a guarded device after a PIN has been set via [setPin]. */
    fun requestArm() {
        check(role == Role.GUARDED) { "Only a guarded runtime can arm." }
        synchronized(idleCommandLock) {
            check(pinVault.isConfigured) { "A PIN must be set before arming." }
            if (_guardedState.value != GuardedState.Idle || !armInFlight.compareAndSet(false, true)) {
                return
            }
        }
        runtimeScope.launch {
            eventMutex.withLock {
                try {
                    if (_guardedState.value == GuardedState.Idle && pinVault.activateConfigured()) {
                        processGuardedEventLocked(GuardedEvent.ArmRequested)
                    }
                } finally {
                    armInFlight.store(false)
                }
            }
        }
    }

    /** Cancels only if the guard is still counting down when the command runs. */
    fun cancelArming() {
        if (role != Role.GUARDED) return
        runtimeScope.launch {
            eventMutex.withLock {
                val current = _guardedState.value
                if (current is GuardedState.Arming && !current.snapshotRequested) {
                    processGuardedEventLocked(GuardedEvent.PinEntered(correct = true))
                }
            }
        }
    }

    /** Verifies [candidate] against the session's PIN and feeds the result to the guarded reducer. */
    fun submitPin(candidate: String) {
        if (role != Role.GUARDED) return
        runtimeScope.launch {
            eventMutex.withLock {
                if (_guardedState.value == GuardedState.Idle) {
                    return@withLock
                }
                val correct = pinVault.matches(candidate) ?: return@withLock
                processGuardedEventLocked(GuardedEvent.PinEntered(correct = correct))
            }
        }
    }

    /** Starts watching the guarded peer on a watcher device. */
    fun startWatching() {
        check(role == Role.WATCHER) { "Only a watcher runtime can start watching." }
        runtimeScope.launch {
            dispatchWatcher(WatcherEvent.WatchStarted)
        }
    }

    /**
     * Silences the watcher and requests disarm for the session shown on screen. Without an announced session,
     * it stops local monitoring only.
     */
    fun requestDisarm() = requestDisarm(observedSession.value?.id)

    /** Preserves the session ID shown at the time of the click. */
    internal fun requestDisarm(sessionId: Long?) {
        check(role == Role.WATCHER) { "Only a watcher runtime can request remote disarm." }
        runtimeScope.launch {
            eventMutex.withLock {
                if (sessionId != observedSession.value?.id) return@withLock
                if (_watcherState.value != WatcherState.NotWatching) {
                    _remoteDisarmPending.value = sessionId != null
                    processWatcherEventLocked(WatcherEvent.DisarmRequested)
                } else if (_remoteDisarmPending.value && sessionId != null) {
                    peer.send(Message.Disarm(sessionId))
                }
            }
        }
    }

    /** Clears the in-app notification. */
    fun dismissNotification() {
        _lastNotification.value = null
    }

    /** Serializes a guarded event with pending runtime work. */
    internal suspend fun dispatchGuarded(event: GuardedEvent) {
        if (role != Role.GUARDED) return
        eventMutex.withLock {
            processGuardedEventLocked(event)
        }
    }

    /** Serializes a watcher event with pending runtime work. */
    internal suspend fun dispatchWatcher(event: WatcherEvent) {
        if (role != Role.WATCHER) return
        eventMutex.withLock {
            processWatcherEventLocked(event)
        }
    }

    /** Stops the runtime, silences audio, and cancels all background collectors and session jobs. */
    fun close() {
        sessionJob?.cancel()
        sessionJob = null
        alarmPlayer.stop()
        _armedScreenVisible.value = false
        if (_sessionActive.value) {
            _sessionActive.value = false
            keepAlive.release()
        }
        pinVault.clear()
        runtimeScope.cancel()
    }

    private suspend fun processGuardedEventLocked(initialEvent: GuardedEvent) {
        pendingGuardedEvents.addLast(initialEvent)
        while (pendingGuardedEvents.isNotEmpty()) {
            val next = pendingGuardedEvents.removeFirst()
            val now = timeProvider.nowMillis()
            _currentTimeMillis.value = now
            val previous = _guardedState.value
            val transition = reduceGuarded(previous, next, now, _config.value)
            _guardedState.value = transition.state
            val sessionEnded = previous != GuardedState.Idle && transition.state == GuardedState.Idle
            if (previous == GuardedState.Idle && transition.state != GuardedState.Idle) {
                guardedSessionId = nextSessionId(now)
                pinVault.beginSession()
            } else if (sessionEnded) {
                pinVault.endSession()
            }
            executeEffects(transition.effects)
            updateAlarmNotification(previous.alarmReason, transition.state.alarmReason, sessionEnded)
            updateSessionLifecycle()
        }
    }

    private suspend fun processWatcherEventLocked(initialEvent: WatcherEvent) {
        pendingWatcherEvents.addLast(initialEvent)
        while (pendingWatcherEvents.isNotEmpty()) {
            val next = pendingWatcherEvents.removeFirst()
            val now = timeProvider.nowMillis()
            _currentTimeMillis.value = now
            val previous = _watcherState.value
            val transition = reduceWatcher(previous, next, now, _config.value)
            _watcherState.value = transition.state
            executeEffects(transition.effects)
            updateAlarmNotification(
                previousAlarm = previous.alarmReason,
                currentAlarm = transition.state.alarmReason,
                sessionEnded = previous != WatcherState.NotWatching && transition.state == WatcherState.NotWatching,
            )
            updateSessionLifecycle()
        }
    }

    private suspend fun executeEffects(effects: List<Effect>) {
        for (effect in effects) {
            when (effect) {
                Effect.RequestSnapshot -> {
                    val snapshot = takeSnapshotOrNull()
                    pendingGuardedEvents.addLast(
                        if (snapshot != null) GuardedEvent.SnapshotTaken(snapshot) else GuardedEvent.SnapshotFailed,
                    )
                }

                Effect.PublishGuardedState -> {
                    sendGuardedStateLocked()
                }

                Effect.SendHeartbeat -> {
                    peer.send(Message.Heartbeat)
                }

                Effect.RequestRemoteDisarm -> {
                    observedSession.value?.id?.let { peer.send(Message.Disarm(it)) }
                }

                Effect.StartSiren -> {
                    alarmPlayer.start()
                    _audioAvailable.value = alarmPlayer.audioAvailable
                }

                Effect.StopSiren -> {
                    alarmPlayer.stop()
                }

                Effect.ShowArmedScreen -> {
                    _armedScreenVisible.value = true
                }

                Effect.HideArmedScreen -> {
                    _armedScreenVisible.value = false
                }

                is Effect.Notify -> {
                    _lastNotification.value = effect.text
                    notificationSink.notify(effect.text)
                }
            }
        }
    }

    private suspend fun sendConnectionSyncLocked() {
        when (role) {
            Role.WATCHER -> peer.send(Message.Heartbeat)
            Role.GUARDED -> sendGuardedStateLocked()
        }
    }

    private suspend fun sendGuardedStateLocked() {
        val id = guardedSessionId
        if (id == null) {
            peer.send(Message.Heartbeat)
            return
        }
        val message =
            when (val state = _guardedState.value) {
                GuardedState.Idle -> Message.Disarm(id)
                is GuardedState.Arming -> Message.Arming(id)
                is GuardedState.Armed -> Message.Arm(id)
                is GuardedState.Suspicious -> Message.Trigger(id, state.reason)
                is GuardedState.Alarm -> Message.Trigger(id, state.reason)
            }
        peer.send(message)
    }

    private fun updateSessionLifecycle() {
        val shouldBeActive =
            when (role) {
                Role.GUARDED -> _guardedState.value != GuardedState.Idle
                Role.WATCHER -> _watcherState.value != WatcherState.NotWatching
            }
        if (shouldBeActive && sessionJob == null) {
            _sessionActive.value = true
            keepAlive.acquire()
            sessionJob = startSessionJob()
        } else if (!shouldBeActive && sessionJob != null) {
            sessionJob?.cancel()
            sessionJob = null
            _sessionActive.value = false
            keepAlive.release()
            pendingGuardedEvents.clear()
            pendingWatcherEvents.clear()
        }
    }

    // Announces an alarm as either role enters it, and clears the banner when the session ends.
    private fun updateAlarmNotification(
        previousAlarm: TriggerReason?,
        currentAlarm: TriggerReason?,
        sessionEnded: Boolean,
    ) {
        when {
            currentAlarm != null && previousAlarm == null -> {
                val text = "Alarm triggered: ${currentAlarm.description()}"
                _lastNotification.value = text
                notificationSink.notify(text)
            }

            sessionEnded -> {
                _lastNotification.value = null
            }
        }
    }

    // A failed read returns null. A cancellation still propagates.
    private suspend fun takeSnapshotOrNull(): DeviceSnapshot? =
        try {
            sensors.snapshot()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }

    private fun startSessionJob(): Job {
        val tickMillis = tickIntervalMillis ?: defaultTickIntervalMillis(_config.value)
        return runtimeScope.launch {
            if (role == Role.GUARDED) {
                launch {
                    sensors.events.collect { sensorEvent ->
                        val reason =
                            when (sensorEvent) {
                                SensorEvent.InputDetected -> TriggerReason.INPUT
                                SensorEvent.MotionDetected -> TriggerReason.MOTION
                            }
                        dispatchGuarded(GuardedEvent.TriggerDetected(reason))
                    }
                }
            }
            launch {
                while (isActive) {
                    delay(tickMillis)
                    when (role) {
                        Role.GUARDED -> {
                            val wasArmed = _guardedState.value is GuardedState.Armed
                            dispatchGuarded(GuardedEvent.Tick)
                            if (wasArmed && _guardedState.value is GuardedState.Armed) {
                                val snapshot = takeSnapshotOrNull()
                                if (snapshot != null && _guardedState.value is GuardedState.Armed) {
                                    dispatchGuarded(GuardedEvent.SnapshotTaken(snapshot))
                                }
                            }
                        }

                        Role.WATCHER -> {
                            dispatchWatcher(WatcherEvent.Tick)
                        }
                    }
                }
            }
        }
    }

    private companion object {
        private const val MAX_DEFAULT_TICK_MILLIS = 200L
        private const val MIN_DEFAULT_TICK_MILLIS = 10L

        fun defaultTickIntervalMillis(config: GuardConfig): Long =
            minOf(
                MAX_DEFAULT_TICK_MILLIS,
                config.countdownMillis,
                config.graceMillis,
                config.heartbeatMillis,
            ).coerceAtLeast(MIN_DEFAULT_TICK_MILLIS)
    }
}

private val GuardedState.alarmReason: TriggerReason?
    get() = (this as? GuardedState.Alarm)?.reason

private val WatcherState.alarmReason: TriggerReason?
    get() = (this as? WatcherState.Alarm)?.reason
