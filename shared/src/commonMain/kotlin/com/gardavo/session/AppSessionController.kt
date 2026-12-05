package com.gardavo.session

import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedState
import com.gardavo.engine.Role
import com.gardavo.engine.WatcherState
import com.gardavo.platform.AlarmPlayer
import com.gardavo.platform.DefaultDeviceNameProvider
import com.gardavo.platform.DeviceNameProvider
import com.gardavo.platform.NoOpScreenLocker
import com.gardavo.platform.NoOpSessionKeepAlive
import com.gardavo.platform.ScreenLocker
import com.gardavo.platform.SessionKeepAlive
import com.gardavo.platform.SystemTimeProvider
import com.gardavo.platform.TimeProvider
import com.gardavo.protocol.DEFAULT_DEVICE_NAME
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.protocol.HandshakeFailure
import com.gardavo.protocol.IdentityStore
import com.gardavo.protocol.InMemoryIdentityStore
import com.gardavo.protocol.ListenerTrust
import com.gardavo.protocol.PairingToken
import com.gardavo.protocol.normalizeDeviceName
import com.gardavo.runtime.GuardRuntime
import com.gardavo.sensors.Sensors
import com.gardavo.transport.AuthenticatedPeer
import com.gardavo.transport.LanAddressProvider
import com.gardavo.transport.LoopbackLanAddressProvider
import com.gardavo.transport.PairingDetails
import com.gardavo.transport.RelayEndpoint
import com.gardavo.transport.RelayRoomKeys
import com.gardavo.transport.RelayRoute
import com.gardavo.transport.Transport
import com.gardavo.transport.WebSocketClientTransport
import com.gardavo.transport.WebSocketServerTransport
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.Volatile

class AppSessionController(
    private var sensors: Sensors,
    private var alarmPlayer: AlarmPlayer,
    private var keepAlive: SessionKeepAlive = NoOpSessionKeepAlive,
    private var screenLocker: ScreenLocker = NoOpScreenLocker,
    private var lanAddressProvider: LanAddressProvider = LoopbackLanAddressProvider,
    private val identityStore: IdentityStore = InMemoryIdentityStore(),
    private val settingsStore: SettingsStore = InMemorySettingsStore(),
    private val peerStore: PeerStore = InMemoryPeerStore(),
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
    private val _relayEndpoint = MutableStateFlow(savedSettings.relayEndpoint)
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

    // Written under linkLock. Screens read it on the main thread.
    @Volatile
    private var rememberedPeer: RememberedPeer? = decodePeer(runCatching { peerStore.read() }.getOrNull())
    private val _pairedDevice = MutableStateFlow(rememberedPeer?.device)
    private val _peerStoreError = MutableStateFlow<String?>(null)

    private var serverTransport: WebSocketServerTransport? = null
    private var clientTransport: WebSocketClientTransport? = null

    // Guards the session that background jobs update, so a job from a session that has ended changes nothing.
    private val linkLock = SynchronizedObject()
    private var listenerTrust: ListenerTrust? = null
    private var activeLink: Transport? = null
    private var pairingWatch: Job? = null
    private var pairingExpiryJob: Job? = null
    private var peerNameWatch: Job? = null
    private var relayWatch: Job? = null
    private var peerMemoryWatch: Job? = null
    private var roleWatch: Job? = null
    private var roleAssignment: Job? = null
    private var restoreAttempted = false

    /** Null on the home screen and while reading a code, before the code decides the role. */
    val selectedRole: StateFlow<Role?> = _selectedRole.asStateFlow()

    /** True while the screen that reads a pairing code is open and no role is chosen yet. */
    val codeEntryOpen: StateFlow<Boolean> = _codeEntryOpen.asStateFlow()

    /** Whether this device shows the pairing code or read it. Null when no session is set up. */
    val linkSide: StateFlow<LinkSide?> = _linkSide.asStateFlow()

    val settingsOpen: StateFlow<Boolean> = _settingsOpen.asStateFlow()

    val config: StateFlow<GuardConfig> = _config.asStateFlow()

    val appearance: StateFlow<Appearance> = _appearance.asStateFlow()

    /** The relay this device uses when it next creates a relay invitation. */
    val relayEndpoint: StateFlow<RelayEndpoint> = _relayEndpoint.asStateFlow()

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

    val pairedDevice: StateFlow<PairedDevice?> = _pairedDevice.asStateFlow()

    /** Set when the paired device could not be saved or deleted. The pairing then lasts until the app closes. */
    val peerStoreError: StateFlow<String?> = _peerStoreError.asStateFlow()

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

    // The other device can pair and arm while Settings is open, and Settings would cover the alarm.
    init {
        controllerScope.launch {
            _runtime.collectLatest { runtime ->
                runtime?.sessionActive?.collect { active -> if (active) closeSettings() }
            }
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
        screenLocker: ScreenLocker = this.screenLocker,
        lanAddressProvider: LanAddressProvider,
        deviceNameProvider: DeviceNameProvider = this.deviceNameProvider,
    ) {
        this.sensors = sensors
        this.alarmPlayer = alarmPlayer
        this.keepAlive = keepAlive
        this.screenLocker = screenLocker
        this.lanAddressProvider = lanAddressProvider
        if (deviceNameProvider !== this.deviceNameProvider) {
            this.deviceNameProvider = deviceNameProvider
            deviceNameLoad = loadDeviceName(deviceNameProvider)
        }
    }

    /** Opens the settings page over the current screen. Ignored while a session is running. */
    fun openSettings() {
        // Opened before the check, so a session that starts in between still closes it.
        _settingsOpen.value = true
        if (_runtime.value?.sessionActive?.value == true) closeSettings()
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

    fun updateRelayEndpoint(endpoint: RelayEndpoint): Boolean {
        _relayEndpoint.value = endpoint
        return saveSettings()
    }

    /**
     * Waits for the watcher: the paired device when this device listens for one, or else whichever device reads the
     * pairing code shown.
     */
    fun startGuardedSession() = startSession(Role.GUARDED)

    /**
     * Waits for the device to be guarded: the paired device when this device listens for one, or else whichever device
     * reads the pairing code shown.
     */
    fun startWatcherSession() = startSession(Role.WATCHER)

    /** Starts the listener again for the current role, for example after it failed to start. */
    fun restartListener() {
        val role = _selectedRole.value ?: return
        if (_runtime.value?.sessionActive?.value == true) return
        val paired = restorablePeer()?.takeIf { it.route.side == LinkSide.LISTENER }
        if (paired != null) {
            startSession(role)
        } else {
            startListening(role, _pairingDetails.value?.relayEndpoint)
        }
    }

    /**
     * Reconnects to the paired device once, when the app starts on the home screen. A device that listened for it
     * listens again with its last role; a device that connected to it connects again and takes the role opposite the
     * listener's. Does nothing once the owner has started something else.
     */
    suspend fun restoreRememberedPeer() {
        identityLoad.await()
        deviceNameLoad.await()
        if (restoreAttempted) return
        restoreAttempted = true
        if (_selectedRole.value == null && !_codeEntryOpen.value && _linkSide.value == null) {
            reconnectToPairedDevice()
        }
    }

    fun reconnectToPairedDevice() {
        val peer = restorablePeer() ?: return
        when (peer.route) {
            is PeerRoute.Listen, is PeerRoute.ListenViaRelay -> startSession(peer.role)
            is PeerRoute.Connect, is PeerRoute.ConnectViaRelay -> connectToKnownListener(peer)
        }
    }

    /**
     * Deletes the paired device on this side and ends any link with it, so it needs a new code to pair again. Returns
     * false, and changes nothing, while a session is running.
     */
    fun forgetPairedDevice(): Boolean {
        if (_runtime.value?.sessionActive?.value == true) return false
        disposeActiveSessionResources()
        synchronized(linkLock) { forgetRememberedPeerLocked() }
        _setupError.value = null
        _selectedRole.value = null
        _codeEntryOpen.value = false
        return true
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
     * Replaces the code on screen while the runtime is idle. The device paired with the old code is forgotten, here
     * and in the peer store, and disconnected.
     */
    fun regeneratePairingCode() {
        val trust = listenerTrust ?: return
        val role = _selectedRole.value ?: return
        if (!runtimeIdle()) return
        synchronized(linkLock) {
            if (trust.knownPeer != null && trust.knownPeer == rememberedPeer?.key) forgetRememberedPeerLocked()
        }
        if (_pairingDetails.value?.relay != null) {
            startListening(role, _relayEndpoint.value)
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
        rememberAuthenticatedPeers(client) { PeerRoute.toListenerOf(details) }
        followRoleSwitches(client)
        _linkSide.value = LinkSide.CONNECTOR
        replaceRuntime(role, client)
        _selectedRole.value = role
        _codeEntryOpen.value = false
        synchronized(linkLock) { activeLink = client }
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

    private fun saveSettings(): Boolean {
        val settings = StoredSettings(config = _config.value, appearance = _appearance.value, relayEndpoint = _relayEndpoint.value)
        val result = runCatching { settingsStore.write(encodeSettings(settings)) }
        _settingsError.value = result.exceptionOrNull()?.let { "These settings could not be saved. They apply until the app closes." }
        return result.isSuccess
    }

    // Startup begins loading the identity. A session started immediately may still need to wait.
    private fun deviceIdentity(): DeviceIdentity = runBlocking { identityLoad.await() }

    private fun localDeviceName(): String = runBlocking { deviceNameLoad.await() }

    private fun loadDeviceName(provider: DeviceNameProvider): Deferred<String> = controllerScope.async(Dispatchers.Default) {
        normalizeDeviceName(runCatching { provider.deviceName() }.getOrDefault(DEFAULT_DEVICE_NAME))
    }

    private fun startSession(role: Role) {
        val paired = restorablePeer()
        when (val route = paired?.route) {
            is PeerRoute.Listen -> startListening(role, relay = null, paired = paired)
            is PeerRoute.ListenViaRelay -> startListening(role, relay = route.relay, paired = paired)
            is PeerRoute.Connect, is PeerRoute.ConnectViaRelay, null -> startListening(role)
        }
    }

    /**
     * Listens on the LAN, or through [relay]. With [paired], only that device is admitted and no token is opened, so
     * no code is shown; otherwise the first device to use the new code pairs.
     */
    private fun startListening(
        role: Role,
        relay: RelayEndpoint? = null,
        paired: RememberedPeer? = null,
    ) {
        disposeActiveSessionResources()
        _setupError.value = null
        val identity = deviceIdentity()
        val localName = localDeviceName()
        val trust = ListenerTrust(knownPeer = paired?.key, knownPeerName = paired?.name)
        // The screens take the address, port, and name from the details. Without an open token they draw no code, and
        // the token they carry is one the trust never accepts.
        val token =
            if (paired == null) {
                trust.openPairing(nowMillis = timeProvider.nowMillis(), ttlMillis = pairingCodeTtlMillis)
            } else {
                PairingToken.generate()
            }
        val details: PairingDetails
        val transport: Transport
        if (relay == null) {
            val port = (paired?.route as? PeerRoute.Listen)?.port ?: requestedServerPort.takeIf { it > 0 } ?: PairingDetails.DEFAULT_PORT
            details =
                PairingDetails.createForLan(
                    lanAddressProvider = lanAddressProvider,
                    port = port,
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
                    requestedPort = if (paired != null) port else requestedServerPort,
                    deviceName = localName,
                    timeProvider = timeProvider,
                )
            serverTransport = server
            transport = server
            rememberAuthenticatedPeers(server) { PeerRoute.Listen(server.listeningPort) }
        } else {
            val keys = (paired?.route as? PeerRoute.ListenViaRelay)?.keys ?: RelayRoomKeys()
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
            rememberAuthenticatedPeers(client) { PeerRoute.ListenViaRelay(relay, keys) }
        }
        synchronized(linkLock) {
            listenerTrust = trust
            activeLink = transport
        }
        _pairingCodeExpired.value = false
        _pairingCodeOpen.value = paired == null
        pairingWatch =
            controllerScope.launch {
                launch {
                    trust.pairingOpen.collect { open -> updateListener(trust) { _pairingCodeOpen.value = open } }
                }
                launch {
                    trust.pairingExpired.collect { expired -> updateListener(trust) { _pairingCodeExpired.value = expired } }
                }
            }
        if (paired == null) schedulePairingExpiry(trust)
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

    /**
     * Connects to the listener this device paired with before. The listener's role decides this device's, so the
     * runtime starts once the key exchange has run, and the home screen shows the attempt until then.
     */
    private fun connectToKnownListener(peer: RememberedPeer) {
        val (host, port, room) =
            when (val route = peer.route) {
                is PeerRoute.Connect -> Triple(route.host, route.port, null)
                is PeerRoute.ConnectViaRelay -> Triple(route.relay.host, route.relay.port, route.room)
                is PeerRoute.Listen, is PeerRoute.ListenViaRelay -> return
            }
        disposeActiveSessionResources()
        _setupError.value = null
        val client =
            WebSocketClientTransport.toKnownListener(
                host = host,
                port = port,
                relayRoom = room,
                listenerKey = peer.key,
                listenerName = peer.name,
                identity = deviceIdentity(),
                scope = controllerScope,
                deviceName = localDeviceName(),
                timeProvider = timeProvider,
            )
        clientTransport = client
        _transport.value = client
        _peerName.value = peer.name
        watchPeerName(client)
        rememberAuthenticatedPeers(client) { peer.route }
        followRoleSwitches(client)
        _linkSide.value = LinkSide.CONNECTOR
        _selectedRole.value = null
        _codeEntryOpen.value = false
        synchronized(linkLock) { activeLink = client }
        roleAssignment =
            controllerScope.launch {
                val assigned = client.authenticatedPeer.filterNotNull().first()
                updateLink(client) {
                    replaceRuntime(assigned.localRole, client)
                    _selectedRole.value = assigned.localRole
                }
            }
        client.connect()
    }

    private fun rememberAuthenticatedPeers(transport: Transport, route: () -> PeerRoute) {
        peerMemoryWatch?.cancel()
        peerMemoryWatch =
            controllerScope.launch {
                transport.authenticatedPeer.filterNotNull().collect { peer ->
                    updateLink(transport) { rememberPeerLocked(peer, route()) }
                }
            }
    }

    // A listener that has switched to this device's role refuses the pinned role. Once this device is idle, it
    // reconnects without a role and takes the other one; while busy, it keeps the refusal on screen.
    private fun followRoleSwitches(client: WebSocketClientTransport) {
        roleWatch?.cancel()
        roleWatch =
            controllerScope.launch {
                combine(client.securityFailure, _runtime) { failure, runtime -> failure to runtime }
                    .collectLatest { (failure, runtime) ->
                        if (failure == HandshakeFailure.SAME_ROLE) reconnectOnceIdle(client, runtime)
                    }
            }
    }

    // The runtime can turn busy again between waking up and taking the lock, so it waits again until it reconnects
    // or the session ends.
    private suspend fun reconnectOnceIdle(client: WebSocketClientTransport, runtime: GuardRuntime?) {
        var busyAgain = true
        while (busyAgain) {
            runtime?.awaitIdle()
            busyAgain = false
            updateLink(client) {
                if (!runtimeIdle()) {
                    busyAgain = true
                } else if (rememberedPeer?.route?.side == LinkSide.CONNECTOR) {
                    reconnectToPairedDevice()
                }
            }
        }
    }

    private fun rememberPeerLocked(peer: AuthenticatedPeer, route: PeerRoute) {
        // A temporary identity changes on the next launch, so the peer could not recognise this device again.
        if (_identityError.value != null) return
        val remembered = RememberedPeer(key = peer.key, name = peer.name, role = peer.localRole, route = route)
        if (remembered == rememberedPeer) return
        rememberedPeer = remembered
        _pairedDevice.value = remembered.device
        _peerStoreError.value =
            runCatching { peerStore.write(encodePeer(remembered)) }
                .exceptionOrNull()
                ?.let { "The paired device could not be saved. The pairing lasts until the app closes." }
    }

    private fun forgetRememberedPeerLocked() {
        rememberedPeer = null
        _pairedDevice.value = null
        _peerStoreError.value =
            runCatching { peerStore.clear() }
                .exceptionOrNull()
                ?.let { "The paired device could not be deleted from storage. It may reconnect after a restart." }
    }

    /** The paired device, unless this run uses a temporary identity that the device would not recognise. */
    private fun restorablePeer(): RememberedPeer? = rememberedPeer.takeIf { _identityError.value == null }

    private fun runtimeIdle(): Boolean {
        val runtime = _runtime.value ?: return true
        return when (runtime.role) {
            Role.GUARDED -> runtime.guardedState.value == GuardedState.Idle
            Role.WATCHER -> runtime.watcherState.value == WatcherState.NotWatching
        }
    }

    private suspend fun GuardRuntime.awaitIdle() {
        when (role) {
            Role.GUARDED -> guardedState.first { it == GuardedState.Idle }
            Role.WATCHER -> watcherState.first { it == WatcherState.NotWatching }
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
    private inline fun updateListener(trust: ListenerTrust, update: () -> Unit): Boolean = synchronized(linkLock) {
        if (listenerTrust !== trust) return false
        update()
        true
    }

    private inline fun updateLink(transport: Transport, update: () -> Unit): Boolean = synchronized(linkLock) {
        if (activeLink !== transport) return false
        update()
        true
    }

    private fun startLanServer(server: WebSocketServerTransport, trust: ListenerTrust) {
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
                }
                .onFailure { error ->
                    updateListener(trust) {
                        _setupError.value = error.message ?: "Unable to start local pairing listener."
                    }
                }
        }
    }

    private fun replaceRuntime(role: Role, transport: Transport) {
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
                screenLocker = screenLocker,
                scope = controllerScope,
            )
        keepAlive.holdLink()
    }

    private fun disposeActiveSessionResources() {
        synchronized(linkLock) {
            listenerTrust = null
            activeLink = null
        }
        alarmPlayer.stop()
        _runtime.value?.let { runtime ->
            runtime.close()
            keepAlive.releaseLink()
        }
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
        peerMemoryWatch?.cancel()
        peerMemoryWatch = null
        roleWatch?.cancel()
        roleWatch = null
        roleAssignment?.cancel()
        roleAssignment = null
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
