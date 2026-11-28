package com.gardavo.protocol

import com.gardavo.engine.Role

/** Handles one outgoing exchange. If [role] is null, the connector takes the role opposite the listener's. */
class ConnectorHandshake(
    private val identity: DeviceIdentity,
    private val expectation: PeerExpectation,
    private val role: Role? = null,
    private val deviceName: String = DEFAULT_DEVICE_NAME,
) {
    init {
        require(isValidDeviceName(deviceName)) { "Connector device name is not valid." }
    }

    private var stage = Stage.NEW
    private var ephemeral: EphemeralKey? = EphemeralKey.generate()
    private var pending: Pending? = null

    /** Returns the message that opens the exchange. Call it once, before [receive]. */
    fun start(): HandshakeMessage.Hello {
        val own = checkNotNull(ephemeral.takeIf { stage == Stage.NEW }) { "The handshake has already started." }
        stage = Stage.AWAITING_RESPONSE
        return HandshakeMessage.Hello(HANDSHAKE_VERSION, own.publicBytes.toHexString())
    }

    fun receive(message: HandshakeMessage): HandshakeStep =
        when (message) {
            is HandshakeMessage.Response if stage == Stage.AWAITING_RESPONSE -> onResponse(message)
            is HandshakeMessage.Accepted if stage == Stage.AWAITING_ACCEPTED -> onAccepted(message)
            is HandshakeMessage.Rejected -> fail(message.reason, notifyPeer = false)
            else -> fail(HandshakeFailure.UNEXPECTED_MESSAGE)
        }

    private fun onResponse(response: HandshakeMessage.Response): HandshakeStep {
        val connectorEphemeral = ephemeral ?: return fail(HandshakeFailure.UNEXPECTED_MESSAGE)

        val listenerIdentity =
            runCatching { DevicePublicKey.fromHex(response.identityKey) }.getOrNull()
                ?: return fail(HandshakeFailure.MALFORMED)
        val listenerEphemeralKey =
            hexOrNull(response.ephemeralKey, COMPRESSED_POINT_BYTES)?.takeIf(::isCompressedPoint)
                ?: return fail(HandshakeFailure.MALFORMED)
        if (!isValidDeviceName(response.deviceName)) return fail(HandshakeFailure.MALFORMED)
        val signature =
            hexOrNull(response.signature, DeviceIdentity.SIGNATURE_BYTES) ?: return fail(HandshakeFailure.MALFORMED)
        val listenerRole = response.role

        if (listenerIdentity != expectation.listenerKey) return fail(HandshakeFailure.UNEXPECTED_PEER)

        val responseTranscript =
            HandshakeTranscript.response(
                connectorKey = connectorEphemeral.publicBytes,
                listenerKey = listenerEphemeralKey,
                listener = listenerIdentity,
                listenerRole = listenerRole,
                listenerName = response.deviceName,
            )
        if (!listenerIdentity.verify(responseTranscript, signature)) return fail(HandshakeFailure.BAD_SIGNATURE)

        val localRole = role ?: listenerRole.opposite
        if (localRole == listenerRole) return fail(HandshakeFailure.SAME_ROLE)

        val secret = connectorEphemeral.agree(listenerEphemeralKey) ?: return fail(HandshakeFailure.MALFORMED)
        val finishTranscript =
            HandshakeTranscript.finish(
                connectorKey = connectorEphemeral.publicBytes,
                listenerKey = listenerEphemeralKey,
                listener = listenerIdentity,
                listenerRole = listenerRole,
                listenerName = response.deviceName,
                connector = identity.publicKey,
                connectorRole = localRole,
                connectorName = deviceName,
            )
        val keys = ExchangeKeys.derive(secret, finishTranscript)
        return prepareFinish(listenerIdentity, response.deviceName, listenerRole, localRole, keys, finishTranscript)
    }

    private fun prepareFinish(
        listenerIdentity: DevicePublicKey,
        listenerName: String,
        listenerRole: Role,
        localRole: Role,
        keys: ExchangeKeys,
        finishTranscript: ByteArray,
    ): HandshakeStep.Send {
        val firstPairing = expectation as? PeerExpectation.FirstPairing
        val result =
            HandshakeResult(
                peerIdentity = listenerIdentity,
                peerName = listenerName,
                localRole = localRole,
                peerRole = listenerRole,
                sendKey = SessionKey(keys.connectorToListener),
                receiveKey = SessionKey(keys.listenerToConnector),
                newlyPaired = firstPairing != null,
            )
        pending =
            Pending(
                expectedConfirmation = keys.listenerConfirmation,
                result = result,
            )
        ephemeral = null
        stage = Stage.AWAITING_ACCEPTED

        return HandshakeStep.Send(
            HandshakeMessage.Finish(
                identityKey = identity.publicKey.encodeToHex(),
                role = localRole,
                deviceName = deviceName,
                signature = identity.sign(finishTranscript).toHexString(),
                confirmation = keys.connectorConfirmation.toHexString(),
                pairingProof = firstPairing?.token?.proofFor(finishTranscript)?.toHexString(),
            ),
        )
    }

    private fun onAccepted(accepted: HandshakeMessage.Accepted): HandshakeStep {
        val waiting = pending ?: return fail(HandshakeFailure.UNEXPECTED_MESSAGE)
        val confirmation =
            hexOrNull(accepted.confirmation, DERIVED_KEY_BYTES) ?: return fail(HandshakeFailure.MALFORMED)
        if (!constantTimeEquals(waiting.expectedConfirmation, confirmation)) {
            return fail(HandshakeFailure.BAD_CONFIRMATION)
        }
        stage = Stage.DONE
        pending = null
        return HandshakeStep.Complete(waiting.result, reply = null)
    }

    private fun fail(
        reason: HandshakeFailure,
        notifyPeer: Boolean = true,
    ): HandshakeStep {
        stage = Stage.DONE
        ephemeral = null
        pending?.result?.let {
            it.sendKey.clear()
            it.receiveKey.clear()
        }
        pending = null
        return HandshakeStep.Failed(reason, HandshakeMessage.Rejected(reason).takeIf { notifyPeer })
    }

    private class Pending(
        val expectedConfirmation: ByteArray,
        val result: HandshakeResult,
    )

    private enum class Stage {
        NEW,
        AWAITING_RESPONSE,
        AWAITING_ACCEPTED,
        DONE,
    }
}
