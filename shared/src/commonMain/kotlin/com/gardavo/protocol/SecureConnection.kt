package com.gardavo.protocol

import com.gardavo.engine.Role

/** Outcome of processing one incoming frame. */
internal sealed interface Inbound {
    /** Send any [reply]. A non-null [secured] marks the end of the handshake. */
    class Exchange(
        val reply: String?,
        val secured: HandshakeResult?,
    ) : Inbound

    /** A sealed frame opened to [message]. */
    class Delivered(
        val message: Message,
    ) : Inbound

    /** Send any refusal [reply] before closing the connection. */
    class Failed(
        val reason: HandshakeFailure,
        val reply: String?,
    ) : Inbound

    /** A frame arrived after the exchange that did not open. It is ignored. */
    data object Dropped : Inbound
}

/**
 * One handshake and cipher per connection. The transport serializes incoming frames on its read loop. Any
 * coroutine may call [seal].
 */
internal class SecureConnection private constructor(
    private val listener: ListenerHandshake?,
    private val connector: ConnectorHandshake?,
) {
    @Volatile
    private var cipher: SessionCipher? = null

    @Volatile
    private var failed = false

    /** Identity and role the peer proved, once the exchange has completed. */
    @Volatile
    var result: HandshakeResult? = null
        private set

    /** Returns the connector's opening frame or null for a listener. */
    fun open(): String? = connector?.start()?.let(::encodeHandshakeMessage)

    /** Handles one frame from the peer. */
    fun receive(frame: String): Inbound {
        if (failed) return Inbound.Dropped
        val active = cipher
        if (active != null) {
            val sealed = runCatching { decodeSealedFrame(frame) }.getOrNull() ?: return Inbound.Dropped
            return active.open(sealed)?.let { Inbound.Delivered(it) } ?: Inbound.Dropped
        }
        val message =
            runCatching { decodeHandshakeMessage(frame) }.getOrNull()
                ?: return fail(HandshakeFailure.MALFORMED, HandshakeMessage.Rejected(HandshakeFailure.MALFORMED))
        val step = listener?.receive(message) ?: checkNotNull(connector).receive(message)
        return when (step) {
            is HandshakeStep.Send -> {
                Inbound.Exchange(encodeHandshakeMessage(step.message), secured = null)
            }

            is HandshakeStep.Complete -> {
                cipher = SessionCipher(step.result.sendKey, step.result.receiveKey)
                result = step.result
                Inbound.Exchange(step.reply?.let(::encodeHandshakeMessage), secured = step.result)
            }

            is HandshakeStep.Failed -> {
                fail(step.reason, step.reply)
            }
        }
    }

    /** Returns null until the connection has session keys. */
    fun seal(message: Message): String? = cipher?.seal(message)?.let(::encodeSealedFrame)

    private fun fail(
        reason: HandshakeFailure,
        reply: HandshakeMessage?,
    ): Inbound {
        failed = true
        return Inbound.Failed(reason, reply?.let(::encodeHandshakeMessage))
    }

    companion object {
        /** Connection on the device that accepted it and showed the pairing code. */
        fun listener(
            identity: DeviceIdentity,
            role: Role,
            trust: ListenerTrust,
        ): SecureConnection = SecureConnection(ListenerHandshake(identity, role, trust), null)

        /** Connection on the device that opened it, towards the listener in [expectation]. */
        fun connector(
            identity: DeviceIdentity,
            expectation: PeerExpectation,
            role: Role? = null,
        ): SecureConnection = SecureConnection(null, ConnectorHandshake(identity, expectation, role))
    }
}
