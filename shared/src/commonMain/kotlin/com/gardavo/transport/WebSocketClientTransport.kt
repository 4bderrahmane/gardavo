package com.gardavo.transport

import com.gardavo.engine.Role
import com.gardavo.platform.SystemTimeProvider
import com.gardavo.platform.TimeProvider
import com.gardavo.protocol.DEFAULT_DEVICE_NAME
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.protocol.DevicePublicKey
import com.gardavo.protocol.HandshakeFailure
import com.gardavo.protocol.ListenerTrust
import com.gardavo.protocol.Message
import com.gardavo.protocol.PeerExpectation
import com.gardavo.protocol.SecureConnection
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.url
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Reconnects using the listener identity saved after first pairing. A dropped link or silent listener is
 * retried automatically by default. A refusal waits for [retry].
 */
class WebSocketClientTransport private constructor(
    private val host: String,
    private val port: Int,
    private val peer: SocketPeer,
    private val relay: RelaySocket?,
    private val autoReconnect: Boolean = true,
    private val reconnectDelayMillis: Long = DEFAULT_RECONNECT_DELAY_MILLIS,
    private val handshakeTimeoutMillis: Long = DEFAULT_HANDSHAKE_TIMEOUT_MILLIS,
    scope: CoroutineScope,
    trustManager: X509TrustManager? = null,
    initialPeerName: String? = null,
    private val timeProvider: TimeProvider = SystemTimeProvider,
) : Transport {

    private val clientScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    private val tlsClient = relay?.endpoint?.tls == true
    private val maxFrameBytes = if (relay != null) RELAY_MAX_FRAME_BYTES else null
    private val httpClient =
        if (tlsClient) {
            // OkHttp uses the platform TLS stack so TLS 1.3-only proxies work; Ktor CIO stops at TLS 1.2.
            // Cleartext LAN sockets stay on CIO so Android's default cleartext policy remains intact.
            HttpClient(OkHttp) {
                followRedirects = false
                install(WebSockets)
                engine {
                    config {
                        followRedirects(false)
                        followSslRedirects(false)
                        connectTimeout(DEFAULT_CONNECT_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
                        readTimeout(KEEP_ALIVE_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
                        writeTimeout(KEEP_ALIVE_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
                        // OkHttp closes the socket if a ping gets no pong by the next ping, so the interval is the deadline.
                        pingInterval(KEEP_ALIVE_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
                        trustManager?.let { trusted ->
                            val sslContext =
                                SSLContext.getInstance("TLS").apply {
                                    init(null, arrayOf<TrustManager>(trusted), null)
                                }
                            sslSocketFactory(sslContext.socketFactory, trusted)
                        }
                    }
                }
            }
        } else {
            HttpClient(CIO) {
                if (relay != null) followRedirects = false
                install(WebSockets) {
                    if (relay != null) maxFrameSize = RELAY_MAX_FRAME_BYTES.toLong()
                    pingIntervalMillis = KEEP_ALIVE_PING_MILLIS
                }
            }
        }
    private val inbox = Channel<Message>(Channel.BUFFERED)
    private val _connected = MutableStateFlow(false)
    private val _secured = MutableStateFlow(false)
    private val _peerName = MutableStateFlow(initialPeerName)
    private val _authenticatedPeer = MutableStateFlow<AuthenticatedPeer?>(null)
    private val _securityFailure = MutableStateFlow<HandshakeFailure?>(null)
    private val _lastError = MutableStateFlow<String?>(null)
    private val sessionMutex = Mutex()
    private var activeSession: WebSocketSession? = null
    private var activeConnection: SecureConnection? = null
    private var connectionJob: Job? = null

    private val relayRegistration = MutableStateFlow(false)
    internal val relayRegistered = relayRegistration.asStateFlow()

    override val incoming: Flow<Message> = inbox.receiveAsFlow()

    override val connected: StateFlow<Boolean> = _connected.asStateFlow()

    override val secured: StateFlow<Boolean> = _secured.asStateFlow()

    override val peerName: StateFlow<String?> = _peerName.asStateFlow()

    override val authenticatedPeer: StateFlow<AuthenticatedPeer?> = _authenticatedPeer.asStateFlow()

    override val securityFailure: StateFlow<HandshakeFailure?> = _securityFailure.asStateFlow()

    override val lastError: StateFlow<String?> = _lastError.asStateFlow()

    constructor(
        host: String,
        port: Int = PairingDetails.DEFAULT_PORT,
        identity: DeviceIdentity,
        expectation: PeerExpectation,
        role: Role? = null,
        autoReconnect: Boolean = true,
        reconnectDelayMillis: Long = DEFAULT_RECONNECT_DELAY_MILLIS,
        handshakeTimeoutMillis: Long = DEFAULT_HANDSHAKE_TIMEOUT_MILLIS,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        deviceName: String = DEFAULT_DEVICE_NAME,
        timeProvider: TimeProvider = SystemTimeProvider,
    ) : this(
        host = host,
        port = port,
        peer = SocketPeer.Connector(identity, expectation, role, deviceName),
        relay = null,
        autoReconnect = autoReconnect,
        reconnectDelayMillis = reconnectDelayMillis,
        handshakeTimeoutMillis = handshakeTimeoutMillis,
        scope = scope,
        initialPeerName = null,
        timeProvider = timeProvider,
    )

    fun connect() {
        if (connectionJob?.isActive == true) return
        startAfter(null)
    }

    private fun startAfter(previous: Job?) {
        _lastError.value = null
        connectionJob =
            clientScope.launch {
                previous?.join()
                while (isActive) {
                    val failure = runOneConnection()
                    val refused = peer is SocketPeer.Connector && failure != null && failure != HandshakeFailure.NO_ANSWER
                    if (!autoReconnect || refused || !isActive) {
                        break
                    }
                    delay(reconnectDelayMillis)
                }
            }
    }

    // Returns why the key exchange failed, or null if the link closed or could not be opened.
    private suspend fun runOneConnection(): HandshakeFailure? {
        var failure: HandshakeFailure? = null
        try {
            httpClient.webSocket(
                request = {
                    url(relay?.endpoint?.scheme ?: "ws", host, port, relay?.path ?: PairingDetails.WEBSOCKET_PATH)
                    relay?.let { bearerAuth(it.ticket) }
                },
            ) {
                val socket = this
                if (!tlsClient) timeoutMillis = KEEP_ALIVE_TIMEOUT_MILLIS
                if (relay != null && !awaitRelayPeer(socket)) return@webSocket
                val connection = peer.open()
                sessionMutex.withLock {
                    activeSession = socket
                    _connected.value = true
                    _lastError.value = null
                }
                try {
                    failure =
                        connection.serve(
                            nextFrame = { socket.incoming.nextText(maxFrameBytes) },
                            sendFrame = { socket.send(Frame.Text(it)) },
                            handshakeTimeoutMillis = handshakeTimeoutMillis,
                            nowMillis = timeProvider::nowMillis,
                            onSecured = { result ->
                                // Reconnect with the proven identity because the one-time token is spent, and keep this
                                // role, so a listener that has switched roles is refused instead of swapping them unseen.
                                if (peer is SocketPeer.Connector) {
                                    peer.expectation = PeerExpectation.KnownPeer(result.peerIdentity)
                                    peer.role = result.localRole
                                }
                                sessionMutex.withLock {
                                    activeConnection = connection
                                    _peerName.value = result.peerName
                                    _authenticatedPeer.value = AuthenticatedPeer(result.peerIdentity, result.peerName, result.localRole)
                                    _securityFailure.value = null
                                    _secured.value = true
                                }
                            },
                            onMessage = { inbox.send(it) },
                        )
                    if (failure != null) _securityFailure.value = failure
                } finally {
                    withContext(NonCancellable) { dropSession(socket) }
                }
            }
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
        } catch (error: Throwable) {
            _connected.value = false
            _secured.value = false
            relayRegistration.value = false
            if (failure == null) {
                val reason = error.message?.takeIf { it.isNotBlank() }
                _lastError.value =
                    if (reason != null) {
                        "Cannot reach $host:$port ($reason)."
                    } else {
                        "Cannot reach $host:$port."
                    }
            }
        }
        return failure
    }

    /**
     * Returns false when the relay closed the listener's waiting room because no device joined it. The listener
     * registers the room again with the same ticket, so it stays registered and reports no error meanwhile.
     */
    private suspend fun awaitRelayPeer(socket: WebSocketSession): Boolean {
        suspend fun nextSignal(timeoutMillis: Long) = withTimeoutOrNull(timeoutMillis) { socket.incoming.nextText(maxFrameBytes) }
        if (peer is SocketPeer.Connector) {
            check(nextSignal(RELAY_ACK_TIMEOUT) == "READY") { "Relay room unavailable" }
            return true
        }
        check(nextSignal(RELAY_ACK_TIMEOUT) == "WAITING") { "Relay room unavailable" }
        _lastError.value = null
        relayRegistration.value = true
        val signal = nextSignal(RELAY_LISTENER_TIMEOUT) ?: return false
        check(signal == "READY") { "Relay room unavailable" }
        return true
    }

    fun retry() {
        val previous = connectionJob
        previous?.cancel()
        _connected.value = false
        _secured.value = false
        _securityFailure.value = null
        relayRegistration.value = false
        startAfter(previous)
    }

    /** Waits up to [timeoutMillis] for the socket to open, including a socket still authenticating. */
    suspend fun awaitConnected(timeoutMillis: Long = DEFAULT_CONNECT_TIMEOUT_MILLIS): Boolean {
        connect()
        return withTimeoutOrNull(timeoutMillis) {
            connected.first { it }
            true
        } ?: false
    }

    override suspend fun send(message: Message) {
        val (session, connection) =
            sessionMutex.withLock {
                val session = activeSession ?: return
                val connection = activeConnection ?: return
                session to connection
            }
        val frame = connection.seal(message) ?: return
        try {
            session.send(Frame.Text(frame))
        } catch (_: CancellationException) {
            // A closing socket cancels its own channel. Only the caller's cancellation propagates.
            currentCoroutineContext().ensureActive()
            dropSession(session)
        } catch (_: Throwable) {
            dropSession(session)
        }
    }

    private suspend fun dropSession(session: WebSocketSession) {
        sessionMutex.withLock {
            if (activeSession === session) {
                activeSession = null
                activeConnection = null
                _connected.value = false
                _secured.value = false
            }
        }
    }

    fun close() {
        connectionJob?.cancel()
        connectionJob = null
        _connected.value = false
        _secured.value = false
        _peerName.value = null
        _authenticatedPeer.value = null
        relayRegistration.value = false
        clientScope.cancel()
        httpClient.close()
    }

    companion object {
        private const val RELAY_ACK_TIMEOUT = 10_000L
        private const val RELAY_LISTENER_TIMEOUT = 130_000L
        private const val RELAY_MAX_FRAME_BYTES = 64 * 1024
        private const val DEFAULT_RECONNECT_DELAY_MILLIS = 300L
        private const val DEFAULT_CONNECT_TIMEOUT_MILLIS = 5_000L

        internal fun fromCode(
            details: PairingDetails,
            identity: DeviceIdentity,
            scope: CoroutineScope,
            trustManager: X509TrustManager? = null,
            deviceName: String = DEFAULT_DEVICE_NAME,
            timeProvider: TimeProvider = SystemTimeProvider,
        ): WebSocketClientTransport = WebSocketClientTransport(
            host = details.host,
            port = details.port,
            peer = SocketPeer.Connector(identity, details.toExpectation(), details.connectorRole, deviceName),
            relay = details.relayEndpoint?.let { RelaySocket(it, "/relay/join", checkNotNull(details.relay).joinTicket) },
            scope = scope,
            trustManager = trustManager,
            initialPeerName = details.listenerName,
            timeProvider = timeProvider,
        )

        /**
         * Reconnects to a listener this device paired with before, at [host] and [port] or through the relay room
         * [relayRoom] at that address. The listener's key must match [listenerKey], and its role decides this device's.
         */
        internal fun toKnownListener(
            host: String,
            port: Int,
            relayRoom: RelayRoute?,
            listenerKey: DevicePublicKey,
            listenerName: String,
            identity: DeviceIdentity,
            scope: CoroutineScope,
            trustManager: X509TrustManager? = null,
            deviceName: String = DEFAULT_DEVICE_NAME,
            timeProvider: TimeProvider = SystemTimeProvider,
        ): WebSocketClientTransport = WebSocketClientTransport(
            host = host,
            port = port,
            peer = SocketPeer.Connector(identity, PeerExpectation.KnownPeer(listenerKey), role = null, deviceName),
            relay = relayRoom?.let { RelaySocket(RelayEndpoint(host, port, it.tls), "/relay/join", it.joinTicket) },
            scope = scope,
            trustManager = trustManager,
            initialPeerName = listenerName,
            timeProvider = timeProvider,
        )

        internal fun relayListener(
            endpoint: RelayEndpoint,
            ownerTicket: String,
            identity: DeviceIdentity,
            role: Role,
            trust: ListenerTrust,
            scope: CoroutineScope,
            trustManager: X509TrustManager? = null,
            deviceName: String = DEFAULT_DEVICE_NAME,
            timeProvider: TimeProvider = SystemTimeProvider,
        ): WebSocketClientTransport = WebSocketClientTransport(
            host = endpoint.host,
            port = endpoint.port,
            peer = SocketPeer.Listener(identity, role, trust, deviceName),
            relay = RelaySocket(endpoint, "/relay/listen", ownerTicket),
            scope = scope,
            trustManager = trustManager,
            initialPeerName = trust.knownPeerName,
            timeProvider = timeProvider,
        )
    }
}

private class RelaySocket(
    val endpoint: RelayEndpoint,
    val path: String,
    val ticket: String,
)

private sealed interface SocketPeer {
    fun open(): SecureConnection

    class Listener(
        private val identity: DeviceIdentity,
        private val role: Role,
        private val trust: ListenerTrust,
        private val deviceName: String,
    ) : SocketPeer {
        override fun open(): SecureConnection = SecureConnection.listener(identity, role, trust, deviceName)
    }

    class Connector(
        private val identity: DeviceIdentity,
        var expectation: PeerExpectation,
        var role: Role?,
        private val deviceName: String,
    ) : SocketPeer {
        override fun open(): SecureConnection = SecureConnection.connector(identity, expectation, role, deviceName)
    }
}
