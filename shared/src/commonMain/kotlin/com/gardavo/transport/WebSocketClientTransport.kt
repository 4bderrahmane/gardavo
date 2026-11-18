package com.gardavo.transport

import com.gardavo.engine.Role
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.protocol.HandshakeFailure
import com.gardavo.protocol.Message
import com.gardavo.protocol.PeerExpectation
import com.gardavo.protocol.SecureConnection
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Reconnects using the listener identity saved after first pairing. A dropped link or silent listener is
 * retried automatically by default. A refusal waits for [retry].
 */
class WebSocketClientTransport(
    private val host: String,
    private val port: Int = PairingDetails.DEFAULT_PORT,
    private val identity: DeviceIdentity,
    expectation: PeerExpectation,
    private val role: Role? = null,
    private val autoReconnect: Boolean = true,
    private val reconnectDelayMillis: Long = DEFAULT_RECONNECT_DELAY_MILLIS,
    private val handshakeTimeoutMillis: Long = DEFAULT_HANDSHAKE_TIMEOUT_MILLIS,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : Transport {
    private val clientScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    private val httpClient =
        HttpClient(CIO) {
            install(WebSockets) {
                pingIntervalMillis = KEEP_ALIVE_PING_MILLIS
            }
        }
    private val inbox = Channel<Message>(Channel.BUFFERED)
    private val _connected = MutableStateFlow(false)
    private val _secured = MutableStateFlow(false)
    private val _securityFailure = MutableStateFlow<HandshakeFailure?>(null)
    private val _lastError = MutableStateFlow<String?>(null)
    private val sessionMutex = Mutex()
    private var activeSession: WebSocketSession? = null
    private var activeConnection: SecureConnection? = null
    private var connectionJob: Job? = null

    @Volatile
    private var expectation: PeerExpectation = expectation

    /** Messages opened on this connection. */
    override val incoming: Flow<Message> = inbox.receiveAsFlow()

    /** True while the client socket is open. */
    override val connected: StateFlow<Boolean> = _connected.asStateFlow()

    /** True after this socket completes the handshake. */
    override val secured: StateFlow<Boolean> = _secured.asStateFlow()

    /** Latest refusal, cleared on a secured connection or [retry]. */
    override val securityFailure: StateFlow<HandshakeFailure?> = _securityFailure.asStateFlow()

    /** Connection error for display, cleared when the client starts a fresh attempt. */
    override val lastError: StateFlow<String?> = _lastError.asStateFlow()

    /** Starts the client connection loop if not already running. */
    fun connect() {
        if (connectionJob?.isActive == true) return
        _lastError.value = null
        connectionJob =
            clientScope.launch {
                while (isActive) {
                    val failure = runOneConnection()
                    val refused = failure != null && failure != HandshakeFailure.NO_ANSWER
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
                host = host,
                port = port,
                path = PairingDetails.WEBSOCKET_PATH,
            ) {
                val socket = this
                timeoutMillis = KEEP_ALIVE_TIMEOUT_MILLIS
                val connection = SecureConnection.connector(identity, expectation, role)
                sessionMutex.withLock {
                    activeSession = socket
                    _connected.value = true
                    _lastError.value = null
                }
                try {
                    failure =
                        connection.serve(
                            nextFrame = { socket.nextText() },
                            sendFrame = { socket.send(Frame.Text(it)) },
                            handshakeTimeoutMillis = handshakeTimeoutMillis,
                            onSecured = { result ->
                                // Reconnect with the saved identity because the one-time token is spent.
                                expectation = PeerExpectation.KnownPeer(result.peerIdentity)
                                sessionMutex.withLock {
                                    activeConnection = connection
                                    _securityFailure.value = null
                                    _secured.value = true
                                }
                            },
                            onMessage = { inbox.send(it) },
                        )
                    if (failure != null) _securityFailure.value = failure
                } finally {
                    sessionMutex.withLock {
                        if (activeSession === socket) {
                            activeSession = null
                            activeConnection = null
                            _connected.value = false
                            _secured.value = false
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            _connected.value = false
            _secured.value = false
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

    /** Cancels any current connection attempt and starts a fresh connection to the peer. */
    fun retry() {
        connectionJob?.cancel()
        connectionJob = null
        _connected.value = false
        _secured.value = false
        _securityFailure.value = null
        connect()
    }

    /** Waits up to [timeoutMillis] for the socket to open, including a socket still authenticating. */
    suspend fun awaitConnected(timeoutMillis: Long = DEFAULT_CONNECT_TIMEOUT_MILLIS): Boolean {
        connect()
        return withTimeoutOrNull(timeoutMillis) {
            connected.first { it }
            true
        } ?: false
    }

    /** Seals the message for the secured connection and drops it while none is open. */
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

    /** Closes the WebSocket client and stops reconnecting. */
    fun close() {
        connectionJob?.cancel()
        connectionJob = null
        _connected.value = false
        _secured.value = false
        clientScope.cancel()
        httpClient.close()
    }

    private companion object {
        private const val DEFAULT_RECONNECT_DELAY_MILLIS = 300L
        private const val DEFAULT_CONNECT_TIMEOUT_MILLIS = 5_000L
    }
}
