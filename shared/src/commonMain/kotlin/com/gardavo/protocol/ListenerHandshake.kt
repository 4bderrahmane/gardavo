package com.gardavo.protocol

import com.gardavo.engine.Role

/** Handles one exchange on the device that accepts the connection. Create a fresh instance per connection. */
class ListenerHandshake(
    private val identity: DeviceIdentity,
    private val role: Role,
    private val trust: ListenerTrust,
    private val deviceName: String = DEFAULT_DEVICE_NAME,
) {
    init {
        require(isValidDeviceName(deviceName)) { "Listener device name is not valid." }
    }

    private var stage = Stage.AWAITING_HELLO
    private var ephemeral: EphemeralKey? = null
    private var connectorKey = ByteArray(0)

    /** [nowMillis] is checked against the pairing token's deadline. */
    fun receive(
        message: HandshakeMessage,
        nowMillis: Long,
    ): HandshakeStep =
        when (message) {
            is HandshakeMessage.Hello if stage == Stage.AWAITING_HELLO -> onHello(message)
            is HandshakeMessage.Finish if stage == Stage.AWAITING_FINISH -> onFinish(message, nowMillis)
            is HandshakeMessage.Rejected -> fail(message.reason, notifyPeer = false)
            else -> fail(HandshakeFailure.UNEXPECTED_MESSAGE)
        }

    private fun onHello(hello: HandshakeMessage.Hello): HandshakeStep {
        if (hello.version != HANDSHAKE_VERSION) return fail(HandshakeFailure.UNSUPPORTED_VERSION)
        val peerKey =
            hexOrNull(hello.ephemeralKey, COMPRESSED_POINT_BYTES)?.takeIf(::isCompressedPoint)
                ?: return fail(HandshakeFailure.MALFORMED)
        val own = EphemeralKey.generate()
        ephemeral = own
        connectorKey = peerKey
        val signature =
            identity.sign(HandshakeTranscript.response(peerKey, own.publicBytes, identity.publicKey, role, deviceName))
        stage = Stage.AWAITING_FINISH
        return HandshakeStep.Send(
            HandshakeMessage.Response(
                ephemeralKey = own.publicBytes.toHexString(),
                identityKey = identity.publicKey.encodeToHex(),
                role = role,
                deviceName = deviceName,
                signature = signature.toHexString(),
            ),
        )
    }

    private fun onFinish(
        finish: HandshakeMessage.Finish,
        nowMillis: Long,
    ): HandshakeStep {
        val own = ephemeral ?: return fail(HandshakeFailure.UNEXPECTED_MESSAGE)
        val peer =
            runCatching { DevicePublicKey.fromHex(finish.identityKey) }.getOrNull()
                ?: return fail(HandshakeFailure.MALFORMED)
        if (!isValidDeviceName(finish.deviceName)) return fail(HandshakeFailure.MALFORMED)
        val signature =
            hexOrNull(finish.signature, DeviceIdentity.SIGNATURE_BYTES) ?: return fail(HandshakeFailure.MALFORMED)
        val confirmation =
            hexOrNull(finish.confirmation, DERIVED_KEY_BYTES) ?: return fail(HandshakeFailure.MALFORMED)
        val pairingProof =
            finish.pairingProof?.let { hexOrNull(it, DERIVED_KEY_BYTES) ?: return fail(HandshakeFailure.MALFORMED) }
        if (finish.role == role) return fail(HandshakeFailure.SAME_ROLE)

        val transcript =
            HandshakeTranscript.finish(
                connectorKey = connectorKey,
                listenerKey = own.publicBytes,
                listener = identity.publicKey,
                listenerRole = role,
                listenerName = deviceName,
                connector = peer,
                connectorRole = finish.role,
                connectorName = finish.deviceName,
            )
        if (!peer.verify(transcript, signature)) return fail(HandshakeFailure.BAD_SIGNATURE)
        val secret = own.agree(connectorKey) ?: return fail(HandshakeFailure.MALFORMED)
        val keys = ExchangeKeys.derive(secret, transcript)
        if (!constantTimeEquals(keys.connectorConfirmation, confirmation)) {
            return fail(HandshakeFailure.BAD_CONFIRMATION)
        }

        // Admission is the last check, so nothing after it can fail once the token is used up.
        var newlyPaired = false
        trust.admit(peer, finish.deviceName, pairingProof, transcript, nowMillis) { newlyPaired = true }?.let { return fail(it) }
        stage = Stage.DONE
        ephemeral = null
        return HandshakeStep.Complete(
            result =
                HandshakeResult(
                    peerIdentity = peer,
                    peerName = finish.deviceName,
                    localRole = role,
                    peerRole = finish.role,
                    sendKey = SessionKey(keys.listenerToConnector),
                    receiveKey = SessionKey(keys.connectorToListener),
                    newlyPaired = newlyPaired,
                ),
            reply = HandshakeMessage.Accepted(keys.listenerConfirmation.toHexString()),
        )
    }

    private fun fail(
        reason: HandshakeFailure,
        notifyPeer: Boolean = true,
    ): HandshakeStep {
        stage = Stage.DONE
        ephemeral = null
        return HandshakeStep.Failed(reason, HandshakeMessage.Rejected(reason).takeIf { notifyPeer })
    }

    private enum class Stage { AWAITING_HELLO, AWAITING_FINISH, DONE }
}
