package com.gardavo.session

import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedState
import com.gardavo.engine.Role
import com.gardavo.engine.WatcherState
import com.gardavo.platform.AlarmPlayer
import com.gardavo.platform.DefaultDeviceNameProvider
import com.gardavo.platform.DeviceNameProvider
import com.gardavo.platform.NoOpSessionKeepAlive
import com.gardavo.platform.SessionKeepAlive
import com.gardavo.platform.SystemTimeProvider
import com.gardavo.platform.TimeProvider
import com.gardavo.protocol.DEFAULT_DEVICE_NAME
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.protocol.IdentityStore
import com.gardavo.protocol.InMemoryIdentityStore
import com.gardavo.protocol.ListenerTrust
import com.gardavo.protocol.normalizeDeviceName
import com.gardavo.runtime.GuardRuntime
import com.gardavo.sensors.Sensors
import com.gardavo.transport.LanAddressProvider
import com.gardavo.transport.LoopbackLanAddressProvider
import com.gardavo.transport.PairingDetails
import com.gardavo.transport.RelayEndpoint
import com.gardavo.transport.RelayRoomKeys
import com.gardavo.transport.RelayRoute
import com.gardavo.transport.Transport
import com.gardavo.transport.WebSocketClientTransport
import com.gardavo.transport.WebSocketServerTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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
    private var deviceNameProvider: DeviceNameProvider = DefaultDeviceNameProvider,
    val pairingCodeTtlMillis: Long = ListenerTrust.DEFAULT_PAIRING_TTL_MILLIS,
) {
    private val controllerScope =
        CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))

    private val _selectedRole = MutableStateFlow<Role?>(null)
    private val _codeEntryOpen = MutableStateFlow(false)
    private val _linkSide = MutableStateFlow<LinkSide?>(null)
    private val _settingsOpen = MutableStateFlow(false)
    private val savedSettings = decodeSettings(runCatching { settingsStore.read() }.getOrNull())
    private val _config = MutableStateFlow(savedSettings.config)
    private val _appearance = MutableStateFlow(savedSettings.appearance)
    private val _settingsError = MutableStateFlow<String?>(null)
    private val _runtime = MutableStateFlow<GuardRuntime?>(null)
    private val _transport = MutableStateFlow<Transport?>(null)
    private val _pairingDetails = MutableStateFlow<PairingDetails?>(null)
    private val _pairingCodeOpen = MutableStateFlow(false)
    private val _pairingCodeExpired = MutableStateFlow(false)
    private val _peerName = MutableStateFlow<String?>(null)
    private val _setupError = MutableStateFlow<String?>(null)
    private val _serverReady = MutableStateFlow(false)
    private val _deviceFingerprint = MutableStateFlow<String?>(null)
    private val _identityError = MutableStateFlow<String?>(null)

    private var serverTransport: WebSocketServerTransport? = null
    private var clientTransport: WebSocketClientTransport? = null
    private val listenerLock = Any()
    private var listenerTrust: ListenerTrust? = null
    private var pairingWatch: Job? = null
    private var pairingExpiryJob: Job? = null
    private var peerNameWatch: Job? = null
    private var relayWatch: Job? = null

    /** Null on the home screen and while reading a code, before the code decides the role. */
    val selectedRole: StateFlow<Role?> = _selectedRole.asStateFlow()

    /** True while the screen that reads a pairing code is open and no role is chosen yet. */
    val codeEntryOpen: StateFlow<Boolean> = _codeEntryOpen.asStateFlow()

    /** Whether this device shows the pairing code or read it. Null when no session is set up. */
    val linkSide: StateFlow<LinkSide?> = _linkSide.asStateFlow()

    val settingsOpen: StateFlow<Boolean> = _settingsOpen.asStateFlow()

    val config: StateFlow<GuardConfig> = _config.asStateFlow()

    val appearance: StateFlow<Appearance> = _appearance.asStateFlow()

    /** Set when the latest settings could not be saved. They still apply until the app closes. */
    val settingsError: StateFlow<String?> = _settingsError.asStateFlow()

    /** Null until a role is chosen, either by showing a code or by reading one. */
    val runtime: StateFlow<GuardRuntime?> = _runtime.asStateFlow()

    val transport: StateFlow<Transport?> = _transport.asStateFlow()

    /** The code this device shows as listener, or the code it read as connector. */
    val pairingDetails: StateFlow<PairingDetails?> = _pairingDetails.asStateFlow()

    /** Listener only: true while the code on screen can still admit a device. It closes once one pairs or expires. */
    val pairingCodeOpen: StateFlow<Boolean> = _pairingCodeOpen.asStateFlow()

    /** Listener only: true after an unused code passes its deadline, until a new code or pairing replaces it. */
    val pairingCodeExpired: StateFlow<Boolean> = _pairingCodeExpired.asStateFlow()

    /** The paired device's authenticated name, or the name in the code while first connecting. */
    val peerName: StateFlow<String?> = _peerName.asStateFlow()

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

    // A desktop hostname lookup can block for seconds, so the name is read in the background, once per provider.
    @Volatile
    private var deviceNameLoad: Deferred<String> = loadDeviceName(deviceNameProvider)

    /** Screen input goes to the active runtime. The next session uses the latest host adapters. */
    val currentSensors: Sensors
        get() = _runtime.value?.sensors ?: sensors

    /** Rebinds host adapters after activity recreation while retaining the active session. */
    fun updateAdapters(
        sensors: Sensors,
        alarmPlayer: AlarmPlayer,
        keepAlive: SessionKeepAlive,
        lanAddressProvider: LanAddressProvider,
        deviceNameProvider: DeviceNameProvider = this.deviceNameProvider,
    ) {
        this.sensors = sensors
        this.alarmPlayer = alarmPlayer
        this.keepAlive = keepAlive
        this.lanAddressProvider = lanAddressProvider
        if (deviceNameProvider !== this.deviceNameProvider) {
            this.deviceNameProvider = deviceNameProvider
            deviceNameLoad = loadDeviceName(deviceNameProvider)
        }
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

    /** Shows a pairing code and waits for the watcher to read it. */
    fun startGuardedSession() = startListening(Role.GUARDED)

    /** Shows a pairing code and waits for the device to be guarded to read it. */
    fun startWatcherSession() = startListening(Role.WATCHER)

    /** Starts the listener again for the current role, for example after it failed to start. */
    fun restartListener() {
        val role = _selectedRole.value ?: return
        if (_runtime.value?.sessionActive?.value == true) return
        startListening(role, _pairingDetails.value?.relayEndpoint)
    }

    fun changeListenerNetwork(relay: RelayEndpoint?) {
        val role = _selectedRole.value ?: return
        val unpaired = listenerTrust?.let { it.pairingOpen.value || it.pairingExpired.value } == true
        if (_linkSide.value == LinkSide.LISTENER && unpaired &&
            _runtime.value?.sessionActive?.value != true
        ) {
            startListening(role, relay)
        }
    }

    /**
     * Replaces the code on screen while the runtime is idle. The device paired with the old code is forgotten
     * and disconnected.
     */
    fun regeneratePairingCode() {
        val trust = listenerTrust ?: return
        val role = _selectedRole.value ?: return
        val runtime = _runtime.value
        val busy =
            when (role) {
                Role.GUARDED -> runtime?.guardedState?.value != GuardedState.Idle
                Role.WATCHER -> runtime?.watcherState?.value != WatcherState.NotWatching
            }
        if (runtime != null && busy) {
            return
        }
        _pairingDetails.value?.relayEndpoint?.let {
            startListening(role, it)
            return
        }
        val server = serverTransport ?: return
        _setupError.value = null
        val port = server.listeningPort.takeIf { it > 0 } ?: PairingDetails.DEFAULT_PORT
        // The server signs the name it started with, so the new code must carry the same one.
        val listenerName = _pairingDetails.value?.listenerName ?: localDeviceName()
        trust.forgetPeer()
        val token = trust.openPairing(nowMillis = timeProvider.nowMillis(), ttlMillis = pairingCodeTtlMillis)
        _pairingCodeExpired.value = false
        _pairingCodeOpen.value = true
        _peerName.value = null
        _pairingDetails.value =
            PairingDetails.createForLan(
                lanAddressProvider = lanAddressProvider,
                port = port,
                listenerKey = deviceIdentity().publicKey,
                token = token,
                listenerRole = role,
                listenerName = listenerName,
            )
        schedulePairingExpiry(trust)
        controllerScope.launch {
            runCatching { server.disconnectPeer() }
        }
        replaceRuntime(role, server)
    }

    /** Opens the screen that reads a pairing code. The code, not the owner, decides this device's role. */
    fun openCodeEntry() {
        disposeActiveSessionResources()
        _setupError.value = null
        _selectedRole.value = null
        _codeEntryOpen.value = true
    }

    /**
     * Connects to the device that shows [code] and takes the role opposite to the one the code names. A code
     * that does not parse leaves everything as it was and sets [setupError].
     */
    fun connectWithCode(code: String): Result<PairingDetails> {
        val details =
            PairingDetails.parseCodeResult(code).getOrElse { error ->
                _setupError.value = error.message ?: "This is not a Gardavo pairing code."
                return Result.failure(error)
            }
        disposeActiveSessionResources()
        _setupError.value = null
        val role = details.connectorRole
        val client =
            WebSocketClientTransport.fromCode(
                details = details,
                identity = deviceIdentity(),
                scope = controllerScope,
                deviceName = localDeviceName(),
                timeProvider = timeProvider,
            )
        clientTransport = client
        _pairingDetails.value = details
        _transport.value = client
        _peerName.value = details.listenerName
        watchPeerName(client)
        _linkSide.value = LinkSide.CONNECTOR
        replaceRuntime(role, client)
        _selectedRole.value = role
        _codeEntryOpen.value = false
        client.connect()
        return Result.success(details)
    }

    fun retryConnection() {
        _setupError.value = null
        clientTransport?.retry()
    }

    /** Drops the connection made from a code and goes back to reading one. */
    fun changeCode() = openCodeEntry()

    fun leaveSession() {
        disposeActiveSessionResources()
        _setupError.value = null
        _selectedRole.value = null
        _codeEntryOpen.value = false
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

    private fun localDeviceName(): String = runBlocking { deviceNameLoad.await() }

    private fun loadDeviceName(provider: DeviceNameProvider): Deferred<String> =
        controllerScope.async(Dispatchers.Default) {
            normalizeDeviceName(runCatching { provider.deviceName() }.getOrDefault(DEFAULT_DEVICE_NAME))
        }

    private fun startListening(
        role: Role,
        relay: RelayEndpoint? = null,
    ) {
        disposeActiveSessionResources()
        _setupError.value = null
        val identity = deviceIdentity()
        val localName = localDeviceName()
        val trust = ListenerTrust()
        val token = trust.openPairing(nowMillis = timeProvider.nowMillis(), ttlMillis = pairingCodeTtlMillis)
        val details: PairingDetails
        val transport: Transport
        if (relay == null) {
            details =
                PairingDetails.createForLan(
                    lanAddressProvider = lanAddressProvider,
                    port = requestedServerPort.takeIf { it > 0 } ?: PairingDetails.DEFAULT_PORT,
                    listenerKey = identity.publicKey,
                    token = token,
                    listenerRole = role,
                    listenerName = localName,
                )
            val server =
                WebSocketServerTransport(
                    identity = identity,
                    role = role,
                    trust = trust,
                    bindHost = "0.0.0.0",
                    requestedPort = requestedServerPort,
                    deviceName = localName,
                    timeProvider = timeProvider,
                )
            serverTransport = server
            transport = server
        } else {
            val keys = RelayRoomKeys()
            details =
                PairingDetails(
                    host = relay.host,
                    port = relay.port,
                    listenerKey = identity.publicKey,
                    token = token,
                    listenerRole = role,
                    relay = RelayRoute(relay.tls, keys.joinTicket),
                    listenerName = localName,
                )
            val client =
                WebSocketClientTransport.relayListener(
                    endpoint = relay,
                    ownerTicket = keys.ownerTicket,
                    identity = identity,
                    role = role,
                    trust = trust,
                    scope = controllerScope,
                    deviceName = localName,
                    timeProvider = timeProvider,
                )
            clientTransport = client
            transport = client
        }
        synchronized(listenerLock) { listenerTrust = trust }
        _pairingCodeExpired.value = false
        _pairingCodeOpen.value = true
        pairingWatch =
            controllerScope.launch {
                launch {
                    trust.pairingOpen.collect { open -> updateListener(trust) { _pairingCodeOpen.value = open } }
                }
                launch {
                    trust.pairingExpired.collect { expired -> updateListener(trust) { _pairingCodeExpired.value = expired } }
                }
            }
        schedulePairingExpiry(trust)
        watchPeerName(transport)
        _transport.value = transport
        _pairingDetails.value = details
        _linkSide.value = LinkSide.LISTENER
        replaceRuntime(role, transport)
        _selectedRole.value = role
        _codeEntryOpen.value = false

        if (transport is WebSocketClientTransport) {
            relayWatch =
                controllerScope.launch {
                    transport.relayRegistered.collect { registered -> updateListener(trust) { _serverReady.value = registered } }
                }
            transport.connect()
        } else if (transport is WebSocketServerTransport) {
            startLanServer(transport, trust)
        }
    }

    // A coroutine delay stops while the device sleeps and the deadline is wall-clock time, so the clock is re-read
    // in short steps instead of waiting out the whole lifetime once.
    private fun schedulePairingExpiry(trust: ListenerTrust) {
        pairingExpiryJob?.cancel()
        pairingExpiryJob =
            controllerScope.launch {
                while (trust.pairingOpen.value && !trust.expireIfDue(timeProvider.nowMillis())) {
                    delay(PAIRING_EXPIRY_CHECK_MILLIS)
                }
            }
    }

    private fun watchPeerName(transport: Transport) {
        peerNameWatch?.cancel()
        peerNameWatch =
            controllerScope.launch {
                transport.peerName.collect { name -> _peerName.value = name }
            }
    }

    // A completed bind or registration from the previous network must never publish over its replacement.
    private inline fun updateListener(
        trust: ListenerTrust,
        update: () -> Unit,
    ): Boolean =
        synchronized(listenerLock) {
            if (listenerTrust !== trust) return false
            update()
            true
        }

    private fun startLanServer(
        server: WebSocketServerTransport,
        trust: ListenerTrust,
    ) {
        controllerScope.launch {
            runCatching { server.start() }
                .onSuccess { boundPort ->
                    val currentListener =
                        updateListener(trust) {
                            val current = _pairingDetails.value
                            if (current != null && current.port != boundPort) {
                                _pairingDetails.value = current.copy(port = boundPort)
                            }
                            _serverReady.value = true
                        }
                    if (!currentListener) server.close()
                }.onFailure { error ->
                    updateListener(trust) {
                        _setupError.value = error.message ?: "Unable to start local pairing listener."
                    }
                }
        }
    }

    private fun replaceRuntime(
        role: Role,
        transport: Transport,
    ) {
        _runtime.value?.close()
        _runtime.value =
            GuardRuntime(
                role = role,
                config = _config.value,
                sensors = sensors,
                transport = transport,
                alarmPlayer = alarmPlayer,
                timeProvider = timeProvider,
                keepAlive = keepAlive,
                scope = controllerScope,
            )
    }

    private fun disposeActiveSessionResources() {
        synchronized(listenerLock) { listenerTrust = null }
        alarmPlayer.stop()
        _runtime.value?.close()
        _runtime.value = null
        clientTransport?.close()
        clientTransport = null
        serverTransport?.close()
        serverTransport = null
        relayWatch?.cancel()
        relayWatch = null
        pairingExpiryJob?.cancel()
        pairingExpiryJob = null
        pairingWatch?.cancel()
        pairingWatch = null
        peerNameWatch?.cancel()
        peerNameWatch = null
        _pairingCodeOpen.value = false
        _pairingCodeExpired.value = false
        _peerName.value = null
        _linkSide.value = null
        _transport.value = null
        _pairingDetails.value = null
        _serverReady.value = false
    }

    private companion object {
        const val PAIRING_EXPIRY_CHECK_MILLIS = 1_000L
    }
}
