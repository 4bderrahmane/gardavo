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
import com.gardavo.platform.NoOpScreenLocker
import com.gardavo.platform.NoOpSessionKeepAlive
import com.gardavo.platform.NotificationSink
import com.gardavo.platform.ScreenLocker
import com.gardavo.platform.SessionKeepAlive
import com.gardavo.platform.SystemTimeProvider
import com.gardavo.platform.TimeProvider
import com.gardavo.protocol.Message
import com.gardavo.sensors.InputCoverage
import com.gardavo.sensors.SensorEvent
import com.gardavo.sensors.Sensors
import com.gardavo.transport.Transport
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

internal data class WatchedSession(
    val id: Long,
    val armed: Boolean,
)

/** Serializes events for one session and executes reducer effects in order. */
@OptIn(ExperimentalAtomicApi::class)
class GuardRuntime(
    val role: Role,
    config: GuardConfig,
    internal val sensors: Sensors,
    transport: Transport,
    private val alarmPlayer: AlarmPlayer,
    private val timeProvider: TimeProvider = SystemTimeProvider,
    private val notificationSink: NotificationSink = NotificationSink {},
    private val keepAlive: SessionKeepAlive = NoOpSessionKeepAlive,
    private val screenLocker: ScreenLocker = NoOpScreenLocker,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val tickIntervalMillis: Long? = null,
) {

    private val runtimeScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    private val eventMutex = Mutex()

    // Guard the idle check and the command it authorizes together. Acquire this lock before the PIN vault's
    // lock.
    private val idleCommandLock = SynchronizedObject()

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
    private var inputJob: Job? = null
    private val activeInputCoverage = MutableStateFlow<InputCoverage?>(null)

    internal val inputCoverage: StateFlow<InputCoverage?> = activeInputCoverage.asStateFlow()

    // Keep the last ID while idle so a reconnect can confirm which session ended.
    private var guardedSessionId: Long? = null

    private val observedSession = MutableStateFlow<WatchedSession?>(null)

    /** Remains available while a remote disarm awaits confirmation. */
    internal val watchedSession: StateFlow<WatchedSession?> = observedSession.asStateFlow()

    /** Settings used by the reducers. They change only while the runtime is idle. */
    val config: StateFlow<GuardConfig> = _config.asStateFlow()

    val guardedState: StateFlow<GuardedState> = _guardedState.asStateFlow()

    val watcherState: StateFlow<WatcherState> = _watcherState.asStateFlow()

    val armedScreenVisible: StateFlow<Boolean> = _armedScreenVisible.asStateFlow()

    val lastNotification: StateFlow<String?> = _lastNotification.asStateFlow()

    val sessionActive: StateFlow<Boolean> = _sessionActive.asStateFlow()

    val peerVerified: StateFlow<Boolean> = peer.peerVerified

    val peerAuthFailed: StateFlow<Boolean> = peer.peerAuthFailed

    /** True until the guard confirms or reports its current session. */
    val remoteDisarmPending: StateFlow<Boolean> = _remoteDisarmPending.asStateFlow()

    val audioAvailable: StateFlow<Boolean> = _audioAvailable.asStateFlow()

    /** Latest runtime clock reading for screen deadlines, in epoch milliseconds. */
    val currentTimeMillis: StateFlow<Long> = _currentTimeMillis.asStateFlow()

    val hasPinConfigured: Boolean
        get() = pinVault.isConfigured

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

            Message.Heartbeat -> sendGuardedStateLocked()

            is Message.Arming, is Message.Arm, is Message.Trigger -> {}
        }
    }

    private suspend fun receiveGuardedMessageLocked(message: Message) {
        when (message) {
            Message.Heartbeat -> processWatcherEventLocked(WatcherEvent.HeartbeatReceived)

            is Message.Arming -> observeSessionLocked(message.sessionId, armed = false)

            is Message.Arm -> {
                observeSessionLocked(message.sessionId, armed = true)
                processWatcherEventLocked(WatcherEvent.ArmReceived)
            }

            is Message.Trigger -> {
                observeSessionLocked(message.sessionId, armed = true)
                // A watcher that missed the arm announcement learns from the trigger that the guard armed.
                if (_watcherState.value == WatcherState.NotWatching) {
                    processWatcherEventLocked(WatcherEvent.ArmReceived)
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

    private suspend fun observeSessionLocked(sessionId: Long, armed: Boolean) {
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
     * Replaces the settings for the next session in place, preserving the pairing. Returns false unless this
     * runtime is idle: a guard with no session or arm request pending, or a watcher that is not watching.
     */
    fun updateConfig(config: GuardConfig): Boolean {
        require(config.countdownMillis > 0L) { "Countdown duration must be positive." }
        require(config.graceMillis > 0L) { "Grace duration must be positive." }
        require(config.heartbeatMillis > 0L) { "Heartbeat interval must be positive." }
        require(config.missedHeartbeatThreshold > 0) { "Missed heartbeat threshold must be positive." }
        synchronized(idleCommandLock) {
            val idle =
                when (role) {
                    Role.GUARDED -> _guardedState.value == GuardedState.Idle && !armInFlight.load()
                    Role.WATCHER -> _watcherState.value == WatcherState.NotWatching
                }
            if (idle) _config.value = config
            return idle
        }
    }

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

    fun submitPin(candidate: String) {
        if (role != Role.GUARDED) return
        runtimeScope.launch {
            eventMutex.withLock {
                val correct = if (_guardedState.value == GuardedState.Idle) null else pinVault.matches(candidate)
                if (correct != null) processGuardedEventLocked(GuardedEvent.PinEntered(correct = correct))
            }
        }
    }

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

    fun dismissNotification() {
        _lastNotification.value = null
    }

    internal suspend fun dispatchGuarded(event: GuardedEvent) {
        if (role != Role.GUARDED) return
        eventMutex.withLock {
            processGuardedEventLocked(event)
        }
    }

    internal suspend fun dispatchWatcher(event: WatcherEvent) {
        if (role != Role.WATCHER) return
        eventMutex.withLock {
            processWatcherEventLocked(event)
        }
    }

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
            if (previous !is GuardedState.Armed && transition.state is GuardedState.Armed) {
                startInputMonitor()
            } else if (previous is GuardedState.Armed && transition.state !is GuardedState.Armed) {
                inputJob?.cancel()
                inputJob = null
                activeInputCoverage.value = null
            }
            _guardedState.value = transition.state
            val sessionEnded = previous != GuardedState.Idle && transition.state == GuardedState.Idle
            if (previous == GuardedState.Idle && transition.state != GuardedState.Idle) {
                guardedSessionId = nextSessionId(now)
                pinVault.beginSession()
            } else if (sessionEnded) {
                pinVault.endSession()
            }
            executeEffects(transition.effects)
            updateAlarmNotification(
                previousAlarm = previous.alarmReason,
                currentAlarm = transition.state.alarmReason,
                sessionEnded = sessionEnded,
            )
            updateSessionLifecycle()
        }
    }

    // Use wall-clock time as the ID and advance past the previous ID if the clock repeats or moves backwards
    // during this runtime.
    private fun nextSessionId(now: Long): Long = maxOf(now, (guardedSessionId ?: 0L) + 1L)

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

                Effect.PublishGuardedState -> sendGuardedStateLocked()

                Effect.SendHeartbeat -> peer.send(Message.Heartbeat)

                Effect.RequestRemoteDisarm -> observedSession.value?.id?.let { peer.send(Message.Disarm(it)) }

                Effect.StartSiren -> {
                    alarmPlayer.start()
                    _audioAvailable.value = alarmPlayer.audioAvailable
                }

                Effect.StopSiren -> alarmPlayer.stop()

                Effect.ShowArmedScreen -> _armedScreenVisible.value = true

                Effect.HideArmedScreen -> _armedScreenVisible.value = false

                Effect.LockScreen -> screenLocker.lockScreen()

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

    private fun updateAlarmNotification(
        previousAlarm: TriggerReason?,
        currentAlarm: TriggerReason?,
        sessionEnded: Boolean,
    ) {
        if (currentAlarm != null && previousAlarm == null) {
            val text = "Alarm triggered: ${currentAlarm.description}"
            _lastNotification.value = text
            notificationSink.notify(text)
        } else if (sessionEnded) {
            _lastNotification.value = null
        }
    }

    // A failed read returns null. A cancellation still propagates.
    private suspend fun takeSnapshotOrNull(): DeviceSnapshot? = try {
        sensors.snapshot()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }

    // Hold the event mutex until the watch is installed. Even an immediate interaction then reaches
    // the reducer after Armed, and cancellation prevents an old watch from triggering a later session.
    private suspend fun startInputMonitor() {
        val monitor = sensors.inputMonitor ?: return
        if (TriggerReason.INPUT !in _config.value.triggers) return
        val ready = CompletableDeferred<InputCoverage>()
        inputJob = runtimeScope.launch {
            val reason =
                try {
                    monitor.watch { ready.complete(it) }
                    TriggerReason.INPUT
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    TriggerReason.INPUT_MONITOR_LOST
                }
            if (!ready.isCompleted) return@launch
            eventMutex.withLock {
                ensureActive()
                // The watch has already closed. Leaving Armed must not cancel this coroutine during the peer send.
                inputJob = null
                processGuardedEventLocked(GuardedEvent.TriggerDetected(reason))
            }
        }.also { job ->
            job.invokeOnCompletion { ready.complete(InputCoverage.SCREEN_CONTROLS) }
        }
        activeInputCoverage.value = ready.await()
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

                        Role.WATCHER -> dispatchWatcher(WatcherEvent.Tick)
                    }
                }
            }
        }
    }

    private companion object {
        private const val MAX_DEFAULT_TICK_MILLIS = 200L
        private const val MIN_DEFAULT_TICK_MILLIS = 10L

        fun defaultTickIntervalMillis(config: GuardConfig): Long = minOf(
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
