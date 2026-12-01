package com.gardavo.transport

import com.gardavo.engine.Role
import com.gardavo.platform.SystemTimeProvider
import com.gardavo.platform.TimeProvider
import com.gardavo.protocol.DEFAULT_DEVICE_NAME
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.protocol.HandshakeFailure
import com.gardavo.protocol.ListenerTrust
import com.gardavo.protocol.Message
import com.gardavo.protocol.PeerExpectation
import com.gardavo.protocol.SecureConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile

/**
 * The first endpoint listens with [listenerRole]. Each restored link performs a new handshake and derives
 * fresh keys.
 */
fun secureInMemoryTransportPair(
    scope: CoroutineScope,
    listenerRole: Role = Role.GUARDED,
    listener: DeviceIdentity = DeviceIdentity.generate(),
    connector: DeviceIdentity = DeviceIdentity.generate(),
    handshakeTimeoutMillis: Long = DEFAULT_HANDSHAKE_TIMEOUT_MILLIS,
    listenerName: String = DEFAULT_DEVICE_NAME,
    connectorName: String = DEFAULT_DEVICE_NAME,
    timeProvider: TimeProvider = SystemTimeProvider,
): InMemoryTransportPair {
    val toFirst = Channel<TaggedFrame>(Channel.BUFFERED)
    val toSecond = Channel<TaggedFrame>(Channel.BUFFERED)
    val linkOpen = MutableStateFlow(true)
    val generation = MutableStateFlow(0)
    val trust = ListenerTrust(knownPeer = connector.publicKey, knownPeerName = connectorName)
    val expectation = PeerExpectation.KnownPeer(listener.publicKey)
    val first =
        SecureInMemoryTransport(toFirst, toSecond, linkOpen, generation, handshakeTimeoutMillis, timeProvider) {
            SecureConnection.listener(listener, listenerRole, trust, listenerName)
        }
    val second =
        SecureInMemoryTransport(toSecond, toFirst, linkOpen, generation, handshakeTimeoutMillis, timeProvider) {
            SecureConnection.connector(connector, expectation, deviceName = connectorName)
        }
    first.start(scope)
    second.start(scope)
    return InMemoryTransportPair(first, second, linkOpen, generation)
}

class InMemoryTransportPair internal constructor(
    val first: Transport,
    val second: Transport,
    private val linkOpen: MutableStateFlow<Boolean>,
    private val generation: MutableStateFlow<Int>,
) {
    val connected: StateFlow<Boolean> = linkOpen.asStateFlow()

    operator fun component1(): Transport = first

    operator fun component2(): Transport = second

    fun cutLink() {
        linkOpen.value = false
    }

    fun restoreLink() {
        if (!linkOpen.value) generation.value += 1
        linkOpen.value = true
    }

    fun setConnected(isConnected: Boolean) {
        if (isConnected) restoreLink() else cutLink()
    }
}

/** The generation identifies frames left over from before a link cut. */
internal class TaggedFrame(
    val generation: Int,
    val text: String,
)

internal class SecureInMemoryTransport(
    private val inbox: Channel<TaggedFrame>,
    private val outbox: Channel<TaggedFrame>,
    private val linkOpen: MutableStateFlow<Boolean>,
    private val generation: MutableStateFlow<Int>,
    private val handshakeTimeoutMillis: Long,
    private val timeProvider: TimeProvider = SystemTimeProvider,
    private val newConnection: () -> SecureConnection,
) : Transport {

    private val delivered = Channel<Message>(Channel.BUFFERED)
    private val _secured = MutableStateFlow(false)
    private val _peerName = MutableStateFlow<String?>(null)
    private val _authenticatedPeer = MutableStateFlow<AuthenticatedPeer?>(null)
    private val _securityFailure = MutableStateFlow<HandshakeFailure?>(null)

    @Volatile
    private var active: Pair<Int, SecureConnection>? = null

    override val incoming: Flow<Message> = delivered.receiveAsFlow()

    override val connected: StateFlow<Boolean> = linkOpen.asStateFlow()

    override val secured: StateFlow<Boolean> = _secured.asStateFlow()

    override val peerName: StateFlow<String?> = _peerName.asStateFlow()

    override val authenticatedPeer: StateFlow<AuthenticatedPeer?> = _authenticatedPeer.asStateFlow()

    override val securityFailure: StateFlow<HandshakeFailure?> = _securityFailure.asStateFlow()

    fun start(scope: CoroutineScope) {
        scope.launch {
            combine(linkOpen, generation) { open, current -> current.takeIf { open } }
                .distinctUntilChanged()
                .collectLatest { current ->
                    active = null
                    _secured.value = false
                    _securityFailure.value = null
                    if (current != null) runConnection(current)
                }
        }
    }

    private suspend fun runConnection(current: Int) {
        val connection = newConnection()
        try {
            val failure =
                connection.serve(
                    nextFrame = { nextFrameOf(current) },
                    sendFrame = { text -> if (linkOpen.value) outbox.send(TaggedFrame(current, text)) },
                    handshakeTimeoutMillis = handshakeTimeoutMillis,
                    nowMillis = timeProvider::nowMillis,
                    onSecured = { result ->
                        active = current to connection
                        _peerName.value = result.peerName
                        _authenticatedPeer.value = AuthenticatedPeer(result.peerIdentity, result.peerName, result.localRole)
                        _secured.value = true
                    },
                    onMessage = { delivered.send(it) },
                )
            if (failure != null) _securityFailure.value = failure
        } finally {
            active = null
            _secured.value = false
        }
    }

    private suspend fun nextFrameOf(current: Int): String? {
        while (true) {
            val frame = inbox.receiveCatching().getOrNull() ?: return null
            if (frame.generation == current) return frame.text
        }
    }

    override suspend fun send(message: Message) {
        val (current, connection) = active ?: return
        if (!linkOpen.value) return
        val frame = connection.seal(message) ?: return
        outbox.send(TaggedFrame(current, frame))
    }
}
