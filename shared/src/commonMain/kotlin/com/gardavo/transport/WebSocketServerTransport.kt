package com.gardavo.transport

import com.gardavo.engine.Role
import com.gardavo.platform.SystemTimeProvider
import com.gardavo.platform.TimeProvider
import com.gardavo.protocol.DEFAULT_DEVICE_NAME
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.protocol.HandshakeFailure
import com.gardavo.protocol.HandshakeResult
import com.gardavo.protocol.ListenerTrust
import com.gardavo.protocol.Message
import com.gardavo.protocol.SecureConnection
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.application.serverConfig
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Each accepted socket authenticates independently against [trust]. Only a newly secured socket can replace
 * the active peer.
 */
class WebSocketServerTransport(
    private val identity: DeviceIdentity,
    private val role: Role,
    private val trust: ListenerTrust,
    private val bindHost: String = "0.0.0.0",
    private val requestedPort: Int = PairingDetails.DEFAULT_PORT,
    private val handshakeTimeoutMillis: Long = DEFAULT_HANDSHAKE_TIMEOUT_MILLIS,
    private val deviceName: String = DEFAULT_DEVICE_NAME,
    private val timeProvider: TimeProvider = SystemTimeProvider,
) : Transport {

    private val inbox = Channel<Message>(Channel.BUFFERED)
    private val _connected = MutableStateFlow(false)
    private val _secured = MutableStateFlow(false)
    private val _peerName = MutableStateFlow(trust.knownPeerName)
    private val _authenticatedPeer = MutableStateFlow<AuthenticatedPeer?>(null)
    private val _securityFailure = MutableStateFlow<HandshakeFailure?>(null)
    private val sessionMutex = Mutex()
    private val openSessions = linkedSetOf<WebSocketSession>()
    private val securedSessions = linkedMapOf<WebSocketSession, SecureConnection>()
    private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null
    private var boundPort: Int = requestedPort

    override val incoming: Flow<Message> = inbox.receiveAsFlow()

    override val connected: StateFlow<Boolean> = _connected.asStateFlow()

    override val secured: StateFlow<Boolean> = _secured.asStateFlow()

    override val peerName: StateFlow<String?> = _peerName.asStateFlow()

    override val authenticatedPeer: StateFlow<AuthenticatedPeer?> = _authenticatedPeer.asStateFlow()

    override val securityFailure: StateFlow<HandshakeFailure?> = _securityFailure.asStateFlow()

    /** Actual port after [start], including any fallback from a busy port. */
    val listeningPort: Int
        get() = boundPort

    suspend fun start(): Int {
        if (server != null) return boundPort
        val created =
            runCatching { createAndStartServer(requestedPort) }
                .recoverCatching { error ->
                    if (requestedPort != 0) {
                        createAndStartServer(0)
                    } else {
                        throw error
                    }
                }
                .getOrThrow()
        server = created
        boundPort =
            created.engine
                .resolvedConnectors()
                .first()
                .port
        return boundPort
    }

    private fun createAndStartServer(port: Int): EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration> {
        val config =
            serverConfig {
                // Startup already reports a bind failure. An unhandled second report from the engine would
                // terminate the Android process.
                parentCoroutineContext = CoroutineExceptionHandler { _, _ -> }
                module { secureEachSocket() }
            }
        val created =
            embeddedServer(CIO, config) {
                connector {
                    host = bindHost
                    this.port = port
                }
            }
        try {
            created.start(wait = false)
        } catch (error: Throwable) {
            runCatching { created.stop(gracePeriodMillis = 0L, timeoutMillis = 0L) }
            throw error
        }
        return created
    }

    private fun Application.secureEachSocket() {
        install(WebSockets) {
            pingPeriodMillis = KEEP_ALIVE_PING_MILLIS
            timeoutMillis = KEEP_ALIVE_TIMEOUT_MILLIS
        }
        routing {
            webSocket(PairingDetails.WEBSOCKET_PATH) {
                val socket = this
                val connection = SecureConnection.listener(identity, role, trust, deviceName)
                sessionMutex.withLock {
                    openSessions.add(socket)
                    _connected.value = true
                }
                try {
                    val failure =
                        connection.serve(
                            nextFrame = { socket.incoming.nextText() },
                            sendFrame = { socket.send(Frame.Text(it)) },
                            handshakeTimeoutMillis = handshakeTimeoutMillis,
                            nowMillis = timeProvider::nowMillis,
                            onSecured = { result -> promote(socket, connection, result) },
                            onMessage = { inbox.send(it) },
                        )
                    if (failure != null) {
                        sessionMutex.withLock {
                            if (securedSessions.isEmpty()) _securityFailure.value = failure
                        }
                    }
                } finally {
                    sessionMutex.withLock { forgetLocked(socket) }
                }
            }
        }
    }

    // The newest secured socket replaces older ones: the peer has reconnected.
    private suspend fun promote(
        socket: WebSocketSession,
        connection: SecureConnection,
        result: HandshakeResult,
    ) {
        val replaced =
            sessionMutex.withLock {
                val older = securedSessions.keys.toList()
                securedSessions.clear()
                securedSessions[socket] = connection
                _peerName.value = result.peerName
                _authenticatedPeer.value = AuthenticatedPeer(result.peerIdentity, result.peerName, result.localRole)
                _securityFailure.value = null
                _secured.value = true
                older
            }
        for (older in replaced) {
            runCatching { older.close() }.onFailure {
                if (it is CancellationException) {
                    currentCoroutineContext().ensureActive()
                }
            }
        }
    }

    private fun forgetLocked(socket: WebSocketSession) {
        openSessions.remove(socket)
        securedSessions.remove(socket)
        _connected.value = openSessions.isNotEmpty()
        _secured.value = securedSessions.isNotEmpty()
    }

    /** Sends to secured sockets and evicts any whose send fails. */
    override suspend fun send(message: Message) {
        val sessions = sessionMutex.withLock { securedSessions.toList() }
        if (sessions.isEmpty()) return
        val failed = mutableListOf<WebSocketSession>()
        for ((socket, connection) in sessions) {
            val frame = connection.seal(message) ?: continue
            try {
                socket.send(Frame.Text(frame))
            } catch (_: CancellationException) {
                // A closing socket cancels its own channel. Only the caller's cancellation propagates.
                currentCoroutineContext().ensureActive()
                failed.add(socket)
            } catch (_: Throwable) {
                failed.add(socket)
            }
        }
        if (failed.isNotEmpty()) {
            sessionMutex.withLock { for (socket in failed) forgetLocked(socket) }
        }
    }

    /** Disconnects all peers and clears the last refusal and authenticated peer while keeping the listener running. */
    suspend fun disconnectPeer() {
        val sessions =
            sessionMutex.withLock {
                val current = openSessions.toList()
                openSessions.clear()
                securedSessions.clear()
                _connected.value = false
                _secured.value = false
                _peerName.value = trust.knownPeerName
                _authenticatedPeer.value = null
                _securityFailure.value = null
                current
            }
        for (session in sessions) {
            runCatching { session.close() }.onFailure {
                if (it is CancellationException) {
                    currentCoroutineContext().ensureActive()
                }
            }
        }
    }

    fun close() {
        _connected.value = false
        _secured.value = false
        _peerName.value = null
        _authenticatedPeer.value = null
        val currentServer = server
        server = null
        currentServer?.stop(gracePeriodMillis = 50L, timeoutMillis = 200L)
    }
}
