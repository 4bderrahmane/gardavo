package com.gardavo.transport

import com.gardavo.engine.Role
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
): InMemoryTransportPair {
    val toFirst = Channel<TaggedFrame>(Channel.BUFFERED)
    val toSecond = Channel<TaggedFrame>(Channel.BUFFERED)
    val linkOpen = MutableStateFlow(true)
    val generation = MutableStateFlow(0)
    val trust = ListenerTrust(knownPeer = connector.publicKey)
    val expectation = PeerExpectation.KnownPeer(listener.publicKey)
    val first =
        SecureInMemoryTransport(toFirst, toSecond, linkOpen, generation, handshakeTimeoutMillis) {
            SecureConnection.listener(listener, listenerRole, trust)
        }
    val second =
        SecureInMemoryTransport(toSecond, toFirst, linkOpen, generation, handshakeTimeoutMillis) {
            SecureConnection.connector(connector, expectation)
        }
    first.start(scope)
    second.start(scope)
    return InMemoryTransportPair(first, second, linkOpen, generation)
}

/** Paired endpoints with a shared, controllable connection. */
class InMemoryTransportPair internal constructor(
    /** First endpoint in the pair. */
    val first: Transport,
    /** Second endpoint in the pair. */
    val second: Transport,
    private val linkOpen: MutableStateFlow<Boolean>,
    private val generation: MutableStateFlow<Int>,
) {
    /** Live connection state shared by both endpoints. */
    val connected: StateFlow<Boolean> = linkOpen.asStateFlow()

    /** First endpoint for pair destructuring. */
    operator fun component1(): Transport = first

    /** Second endpoint for pair destructuring. */
    operator fun component2(): Transport = second

    /** Cuts the simulated link so `connected` becomes `false` and outbound messages are dropped. */
    fun cutLink() {
        linkOpen.value = false
    }

    /** Starts a new connection generation when restoring a cut link. */
    fun restoreLink() {
        if (!linkOpen.value) generation.value += 1
        linkOpen.value = true
    }

    /** Sets whether the simulated link between [first] and [second] is open. */
    fun setConnected(isConnected: Boolean) {
        if (isConnected) restoreLink() else cutLink()
    }
}

/** The generation identifies frames left over from before a link cut. */
internal class TaggedFrame(
    val generation: Int,
    val text: String,
)

/** An in-memory [Transport] endpoint that secures each connection with a [SecureConnection]. */
internal class SecureInMemoryTransport(
    private val inbox: Channel<TaggedFrame>,
    private val outbox: Channel<TaggedFrame>,
    private val linkOpen: MutableStateFlow<Boolean>,
    private val generation: MutableStateFlow<Int>,
    private val handshakeTimeoutMillis: Long,
    private val newConnection: () -> SecureConnection,
) : Transport {
    private val delivered = Channel<Message>(Channel.BUFFERED)
    private val _secured = MutableStateFlow(false)
    private val _securityFailure = MutableStateFlow<HandshakeFailure?>(null)

    @Volatile
    private var active: Pair<Int, SecureConnection>? = null

    /** Messages opened on the current connection. */
    override val incoming: Flow<Message> = delivered.receiveAsFlow()

    /** Tracks the simulated link state shared by both endpoints. */
    override val connected: StateFlow<Boolean> = linkOpen.asStateFlow()

    /** Whether the key exchange has completed since the link last came up. */
    override val secured: StateFlow<Boolean> = _secured.asStateFlow()

    /** Why the key exchange on the current link failed, if it did. */
    override val securityFailure: StateFlow<HandshakeFailure?> = _securityFailure.asStateFlow()

    /** Restarts the handshake each time the link comes up within [scope]. */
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
                    onSecured = {
                        active = current to connection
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

    /** Seals the message for the peer and drops it while the link is down or not yet secured. */
    override suspend fun send(message: Message) {
        val (current, connection) = active ?: return
        if (!linkOpen.value) return
        val frame = connection.seal(message) ?: return
        outbox.send(TaggedFrame(current, frame))
    }
}
