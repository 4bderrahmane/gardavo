package com.gardavo.protocol

import com.gardavo.engine.Role

internal sealed interface Inbound {
    /** Send any [reply]. A non-null [secured] marks the end of the handshake. */
    class Exchange(
        val reply: String?,
        val secured: HandshakeResult?,
    ) : Inbound

    class Delivered(
        val message: Message,
    ) : Inbound

    class Failed(
        val reason: HandshakeFailure,
        val reply: String?,
    ) : Inbound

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

    @Volatile
    var result: HandshakeResult? = null
        private set

    /** Returns the connector's opening frame or null for a listener. */
    fun open(): String? = connector?.start()?.let(::encodeHandshakeMessage)

    /** A listener checks the pairing token's deadline against [nowMillis]. A connector ignores it. */
    fun receive(
        frame: String,
        nowMillis: Long,
    ): Inbound {
        if (failed) return Inbound.Dropped
        val active = cipher
        if (active != null) {
            val sealed = runCatching { decodeSealedFrame(frame) }.getOrNull() ?: return Inbound.Dropped
            return active.open(sealed)?.let { Inbound.Delivered(it) } ?: Inbound.Dropped
        }
        val message =
            runCatching { decodeHandshakeMessage(frame) }.getOrNull()
                ?: return fail(HandshakeFailure.MALFORMED, HandshakeMessage.Rejected(HandshakeFailure.MALFORMED))
        val step = listener?.receive(message, nowMillis) ?: checkNotNull(connector).receive(message)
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
            deviceName: String = DEFAULT_DEVICE_NAME,
        ): SecureConnection = SecureConnection(ListenerHandshake(identity, role, trust, deviceName), null)

        fun connector(
            identity: DeviceIdentity,
            expectation: PeerExpectation,
            role: Role? = null,
            deviceName: String = DEFAULT_DEVICE_NAME,
        ): SecureConnection = SecureConnection(null, ConnectorHandshake(identity, expectation, role, deviceName))
    }
}
