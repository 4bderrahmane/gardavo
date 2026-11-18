package com.gardavo.session

import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedState
import com.gardavo.engine.Role
import com.gardavo.platform.AlarmPlayer
import com.gardavo.platform.NoOpSessionKeepAlive
import com.gardavo.platform.SessionKeepAlive
import com.gardavo.platform.SystemTimeProvider
import com.gardavo.platform.TimeProvider
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.protocol.IdentityStore
import com.gardavo.protocol.InMemoryIdentityStore
import com.gardavo.protocol.ListenerTrust
import com.gardavo.runtime.GuardRuntime
import com.gardavo.sensors.Sensors
import com.gardavo.transport.LanAddressProvider
import com.gardavo.transport.LoopbackLanAddressProvider
import com.gardavo.transport.PairingDetails
import com.gardavo.transport.Transport
import com.gardavo.transport.WebSocketClientTransport
import com.gardavo.transport.WebSocketServerTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** Owns navigation, pairing, and the transport and [GuardRuntime] for the active role. */
class AppSessionController(
    private var sensors: Sensors,
    private var alarmPlayer: AlarmPlayer,
    private var keepAlive: SessionKeepAlive = NoOpSessionKeepAlive,
    private var lanAddressProvider: LanAddressProvider = LoopbackLanAddressProvider,
    private val identityStore: IdentityStore = InMemoryIdentityStore(),
    private val timeProvider: TimeProvider = SystemTimeProvider,
    private val requestedServerPort: Int = PairingDetails.DEFAULT_PORT,
    parentScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val controllerScope =
        CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))

    private val _selectedRole = MutableStateFlow<Role?>(null)
    private val _config = MutableStateFlow(GuardConfig())
    private val _runtime = MutableStateFlow<GuardRuntime?>(null)
    private val _transport = MutableStateFlow<Transport?>(null)
    private val _pairingDetails = MutableStateFlow<PairingDetails?>(null)
    private val _setupError = MutableStateFlow<String?>(null)
    private val _serverReady = MutableStateFlow(false)
    private val _deviceFingerprint = MutableStateFlow<String?>(null)
    private val _identityError = MutableStateFlow<String?>(null)

    private var serverTransport: WebSocketServerTransport? = null
    private var clientTransport: WebSocketClientTransport? = null
    private var listenerTrust: ListenerTrust? = null

    /** Null on the home screen. */
    val selectedRole: StateFlow<Role?> = _selectedRole.asStateFlow()

    /** Timings applied when a guard runtime starts. */
    val config: StateFlow<GuardConfig> = _config.asStateFlow()

    /** Null until the guarded runtime starts or a watcher supplies a valid ticket. */
    val runtime: StateFlow<GuardRuntime?> = _runtime.asStateFlow()

    /** Link used by the current role. */
    val transport: StateFlow<Transport?> = _transport.asStateFlow()

    /** Ticket issued by the guard or accepted by the watcher. */
    val pairingDetails: StateFlow<PairingDetails?> = _pairingDetails.asStateFlow()

    /** Latest ticket or listener setup error. */
    val setupError: StateFlow<String?> = _setupError.asStateFlow()

    /** True once the listener has bound its port. */
    val serverReady: StateFlow<Boolean> = _serverReady.asStateFlow()

    /** Null until the device identity is available. */
    val deviceFingerprint: StateFlow<String?> = _deviceFingerprint.asStateFlow()

    /** Error from loading or saving the device identity. */
    val identityError: StateFlow<String?> = _identityError.asStateFlow()

    // If storage fails, this run can still use a temporary identity. Its fingerprint is not
    // published, because it would change on the next launch.
    private val identityLoad =
        controllerScope.async {
            runCatching { DeviceIdentity.loadOrCreate(identityStore) }
                .onSuccess { _deviceFingerprint.value = it.publicKey.fingerprint }
                .getOrElse {
                    _identityError.value = "This device's identity key could not be saved."
                    DeviceIdentity.generate()
                }
        }

    /** Screen input goes to the active runtime. The next session uses the latest host adapters. */
    val currentSensors: Sensors
        get() = _runtime.value?.sensors ?: sensors

    /** Rebinds host adapters after activity recreation while retaining the active session. */
    fun updateAdapters(
        sensors: Sensors,
        alarmPlayer: AlarmPlayer,
        keepAlive: SessionKeepAlive,
        lanAddressProvider: LanAddressProvider,
    ) {
        this.sensors = sensors
        this.alarmPlayer = alarmPlayer
        this.keepAlive = keepAlive
        this.lanAddressProvider = lanAddressProvider
    }

    /** Updates an idle runtime in place so the paired peer stays verified. */
    fun updateTimings(
        countdownMillis: Long = _config.value.countdownMillis,
        graceMillis: Long = _config.value.graceMillis,
    ) {
        require(countdownMillis > 0L) { "Countdown duration must be positive." }
        require(graceMillis > 0L) { "Grace duration must be positive." }
        val activeRuntime = _runtime.value
        if (activeRuntime != null &&
            activeRuntime.role == Role.GUARDED &&
            !activeRuntime.updateTimings(countdownMillis, graceMillis)
        ) {
            return
        }
        _config.value =
            _config.value.copy(
                countdownMillis = countdownMillis,
                graceMillis = graceMillis,
            )
    }

    /** Enters the guarded role, starts the WebSocket listener, and prepares a fresh pairing ticket. */
    fun startGuardedSession() {
        disposeActiveSessionResources()
        _setupError.value = null
        _serverReady.value = false
        val identity = deviceIdentity()
        val trust = ListenerTrust()
        val server =
            WebSocketServerTransport(
                identity = identity,
                role = Role.GUARDED,
                trust = trust,
                bindHost = "0.0.0.0",
                requestedPort = requestedServerPort,
            )
        val initialPort = if (requestedServerPort > 0) requestedServerPort else PairingDetails.DEFAULT_PORT
        val initialPairing =
            PairingDetails.createForLan(
                lanAddressProvider = lanAddressProvider,
                port = initialPort,
                listenerKey = identity.publicKey,
                token = trust.openPairing(),
            )
        serverTransport = server
        listenerTrust = trust
        _transport.value = server
        _pairingDetails.value = initialPairing
        replaceGuardedRuntime(server)
        _selectedRole.value = Role.GUARDED

        controllerScope.launch {
            runCatching { server.start() }
                .onSuccess { boundPort ->
                    if (serverTransport === server) {
                        val current = _pairingDetails.value
                        if (current != null && current.port != boundPort) {
                            _pairingDetails.value = current.copy(port = boundPort)
                        }
                        _serverReady.value = true
                    }
                }.onFailure { error ->
                    if (serverTransport === server) {
                        _setupError.value = error.message ?: "Unable to start local pairing listener."
                    }
                }
        }
    }

    /** Replaces the idle guard's ticket, forgets its paired watcher, and disconnects existing sockets. */
    fun regenerateGuardedTicket() {
        val server = serverTransport ?: return
        val trust = listenerTrust ?: return
        val activeRuntime = _runtime.value
        if (activeRuntime != null && activeRuntime.guardedState.value != GuardedState.Idle) {
            return
        }
        _setupError.value = null
        val port = server.listeningPort.takeIf { it > 0 } ?: PairingDetails.DEFAULT_PORT
        trust.forgetPeer()
        _pairingDetails.value =
            PairingDetails.createForLan(
                lanAddressProvider = lanAddressProvider,
                port = port,
                listenerKey = deviceIdentity().publicKey,
                token = trust.openPairing(),
            )
        controllerScope.launch {
            runCatching { server.disconnectPeer() }
        }
        replaceGuardedRuntime(server)
    }

    /** Enters the watcher setup screen where the owner can paste or enter a pairing ticket. */
    fun startWatcherSession() {
        disposeActiveSessionResources()
        _setupError.value = null
        _selectedRole.value = Role.WATCHER
    }

    /** Connects the watcher runtime to the peer identified by [ticket]. */
    fun connectWatcherTicket(ticket: String): Result<PairingDetails> {
        val parsedResult = PairingDetails.parseTicketResult(ticket)
        val details =
            parsedResult.getOrElse { error ->
                _setupError.value = error.message ?: "Invalid pairing ticket."
                return Result.failure(error)
            }
        disposeActiveSessionResources()
        _setupError.value = null
        val client =
            WebSocketClientTransport(
                host = details.host,
                port = details.port,
                identity = deviceIdentity(),
                expectation = details.toExpectation(),
                role = Role.WATCHER,
                autoReconnect = true,
                scope = controllerScope,
            )
        val watcherRuntime =
            GuardRuntime(
                role = Role.WATCHER,
                config = _config.value,
                sensors = sensors,
                transport = client,
                alarmPlayer = alarmPlayer,
                timeProvider = timeProvider,
                keepAlive = keepAlive,
                scope = controllerScope,
            )
        clientTransport = client
        _pairingDetails.value = details
        _transport.value = client
        _runtime.value = watcherRuntime
        _selectedRole.value = Role.WATCHER
        client.connect()
        return Result.success(details)
    }

    /** Retries the watcher's WebSocket connection using the currently configured ticket. */
    fun retryWatcherConnection() {
        _setupError.value = null
        clientTransport?.retry()
    }

    /** Clears the current watcher connection so the owner can edit or replace the ticket. */
    fun editWatcherTicket() {
        disposeActiveSessionResources()
        _setupError.value = null
        _selectedRole.value = Role.WATCHER
    }

    /** Disposes the active runtime, transport, and audio, returning to the home screen. */
    fun leaveSession() {
        disposeActiveSessionResources()
        _setupError.value = null
        _selectedRole.value = null
    }

    /** Permanently closes the controller and cancels its background scope. */
    fun close() {
        leaveSession()
        controllerScope.cancel()
    }

    // Startup begins loading the identity. A session started immediately may still need to wait.
    private fun deviceIdentity(): DeviceIdentity = runBlocking { identityLoad.await() }

    private fun replaceGuardedRuntime(server: WebSocketServerTransport) {
        _runtime.value?.close()
        _runtime.value =
            GuardRuntime(
                role = Role.GUARDED,
                config = _config.value,
                sensors = sensors,
                transport = server,
                alarmPlayer = alarmPlayer,
                timeProvider = timeProvider,
                keepAlive = keepAlive,
                scope = controllerScope,
            )
    }

    private fun disposeActiveSessionResources() {
        alarmPlayer.stop()
        _runtime.value?.close()
        _runtime.value = null
        clientTransport?.close()
        clientTransport = null
        serverTransport?.close()
        serverTransport = null
        listenerTrust = null
        _transport.value = null
        _pairingDetails.value = null
        _serverReady.value = false
    }
}
