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

class AppSessionController(
    private var sensors: Sensors,
    private var alarmPlayer: AlarmPlayer,
    private var keepAlive: SessionKeepAlive = NoOpSessionKeepAlive,
    private var lanAddressProvider: LanAddressProvider = LoopbackLanAddressProvider,
    private val identityStore: IdentityStore = InMemoryIdentityStore(),
    private val settingsStore: SettingsStore = InMemorySettingsStore(),
    private val timeProvider: TimeProvider = SystemTimeProvider,
    private val requestedServerPort: Int = PairingDetails.DEFAULT_PORT,
    parentScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val controllerScope =
        CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))

    private val _selectedRole = MutableStateFlow<Role?>(null)
    private val _settingsOpen = MutableStateFlow(false)
    private val savedSettings = decodeSettings(runCatching { settingsStore.read() }.getOrNull())
    private val _config = MutableStateFlow(savedSettings.config)
    private val _appearance = MutableStateFlow(savedSettings.appearance)
    private val _settingsError = MutableStateFlow<String?>(null)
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

    val settingsOpen: StateFlow<Boolean> = _settingsOpen.asStateFlow()

    val config: StateFlow<GuardConfig> = _config.asStateFlow()

    val appearance: StateFlow<Appearance> = _appearance.asStateFlow()

    /** Set when the latest settings could not be saved. They still apply until the app closes. */
    val settingsError: StateFlow<String?> = _settingsError.asStateFlow()

    /** Null until the guarded runtime starts or a watcher supplies a valid ticket. */
    val runtime: StateFlow<GuardRuntime?> = _runtime.asStateFlow()

    val transport: StateFlow<Transport?> = _transport.asStateFlow()

    val pairingDetails: StateFlow<PairingDetails?> = _pairingDetails.asStateFlow()

    val setupError: StateFlow<String?> = _setupError.asStateFlow()

    val serverReady: StateFlow<Boolean> = _serverReady.asStateFlow()

    val deviceFingerprint: StateFlow<String?> = _deviceFingerprint.asStateFlow()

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

    /** Opens the settings page over the current screen. Ignored while a session is running. */
    fun openSettings() {
        if (_runtime.value?.sessionActive?.value != true) {
            _settingsOpen.value = true
        }
    }

    fun closeSettings() {
        _settingsOpen.value = false
    }

    /**
     * Saves [settings] and applies them to an idle runtime in place, so a paired peer stays verified. Returns
     * false, and changes nothing, while a session is running.
     */
    fun updateSettings(settings: GuardConfig): Boolean {
        require(isUsableSettings(settings)) { "Settings need positive timings, and input must stay on." }
        val activeRuntime = _runtime.value
        if (activeRuntime != null && !activeRuntime.updateConfig(settings)) {
            return false
        }
        _config.value = settings
        saveSettings()
        return true
    }

    /** Switches every screen to [appearance] at once and saves the choice. Allowed at any time. */
    fun updateAppearance(appearance: Appearance) {
        _appearance.value = appearance
        saveSettings()
    }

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

    fun startWatcherSession() {
        disposeActiveSessionResources()
        _setupError.value = null
        _selectedRole.value = Role.WATCHER
    }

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

    fun retryWatcherConnection() {
        _setupError.value = null
        clientTransport?.retry()
    }

    fun editWatcherTicket() {
        disposeActiveSessionResources()
        _setupError.value = null
        _selectedRole.value = Role.WATCHER
    }

    fun leaveSession() {
        disposeActiveSessionResources()
        _setupError.value = null
        _selectedRole.value = null
    }

    fun close() {
        leaveSession()
        controllerScope.cancel()
    }

    private fun saveSettings() {
        val settings = StoredSettings(config = _config.value, appearance = _appearance.value)
        _settingsError.value =
            runCatching { settingsStore.write(encodeSettings(settings)) }
                .exceptionOrNull()
                ?.let { "These settings could not be saved. They apply until the app closes." }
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
