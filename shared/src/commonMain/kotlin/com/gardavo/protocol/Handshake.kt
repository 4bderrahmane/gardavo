package com.gardavo.protocol

import com.gardavo.engine.Role

/** Version included in the opening hello and the signed handshake transcripts. */
const val HANDSHAKE_VERSION: Int = 1

private const val SIGNATURE_BYTES = 64
private const val TRANSCRIPT_DOMAIN = "gardavo-handshake-v1"
private const val RESPONSE_STAGE: Byte = 2
private const val FINISH_STAGE: Byte = 3
private const val CONNECTOR_KEY_LABEL = "connector-to-listener"
private const val LISTENER_KEY_LABEL = "listener-to-connector"
private const val CONFIRMATION_KEY_LABEL = "confirmation"
private const val CONNECTOR_LABEL = "connector"
private const val LISTENER_LABEL = "listener"

/** Peer identity, roles, and directional keys established by one exchange. */
class HandshakeResult internal constructor(
    /** Authenticated peer identity to retain after first pairing. */
    val peerIdentity: DevicePublicKey,
    /** This device's negotiated role. */
    val localRole: Role,
    /** The other device's negotiated role. */
    val peerRole: Role,
    /** Key for outbound messages. */
    val sendKey: SessionKey,
    /** Key for inbound messages. */
    val receiveKey: SessionKey,
    /** True when a one-time token admitted this peer. */
    val newlyPaired: Boolean,
)

/** Next action for the transport after a handshake message. */
sealed interface HandshakeStep {
    /** Send [message] to the peer and wait for its answer. */
    class Send(
        /** Message to send next. */
        val message: HandshakeMessage,
    ) : HandshakeStep

    /** Send any final [reply] before using [result]. */
    class Complete(
        /** Authenticated peer details and directional keys. */
        val result: HandshakeResult,
        /** Optional final frame owed to the peer. */
        val reply: HandshakeMessage?,
    ) : HandshakeStep

    /** Send any [reply] before closing the connection. */
    class Failed(
        /** Why the exchange ended. */
        val reason: HandshakeFailure,
        /** Notice to send to the peer before closing, if any. */
        val reply: HandshakeMessage?,
    ) : HandshakeStep
}

/** Handles one exchange on the device that accepts the connection. Create a fresh instance per connection. */
class ListenerHandshake(
    private val identity: DeviceIdentity,
    private val role: Role,
    private val trust: ListenerTrust,
) {
    private var stage = Stage.AWAITING_HELLO
    private var ephemeral: EphemeralKey? = null
    private var connectorKey = ByteArray(0)

    /** Handles the next message from the connector. */
    fun receive(message: HandshakeMessage): HandshakeStep =
        when {
            message is HandshakeMessage.Hello && stage == Stage.AWAITING_HELLO -> onHello(message)
            message is HandshakeMessage.Finish && stage == Stage.AWAITING_FINISH -> onFinish(message)
            message is HandshakeMessage.Rejected -> fail(message.reason, notifyPeer = false)
            else -> fail(HandshakeFailure.UNEXPECTED_MESSAGE)
        }

    private fun onHello(hello: HandshakeMessage.Hello): HandshakeStep {
        if (hello.version != HANDSHAKE_VERSION) return fail(HandshakeFailure.UNSUPPORTED_VERSION)
        val peerKey =
            hexOrNull(hello.ephemeralKey, EXCHANGE_KEY_BYTES)?.takeIf(::isWellFormedExchangeKey)
                ?: return fail(HandshakeFailure.MALFORMED)
        val own = EphemeralKey.generate()
        ephemeral = own
        connectorKey = peerKey
        val signature = identity.sign(responseTranscript(peerKey, own.publicBytes, identity.publicKey, role))
        stage = Stage.AWAITING_FINISH
        return HandshakeStep.Send(
            HandshakeMessage.Response(
                ephemeralKey = own.publicBytes.toHex(),
                identityKey = identity.publicKey.encodeToHex(),
                role = role,
                signature = signature.toHex(),
            ),
        )
    }

    private fun onFinish(finish: HandshakeMessage.Finish): HandshakeStep {
        val own = ephemeral ?: return fail(HandshakeFailure.UNEXPECTED_MESSAGE)
        val peer =
            runCatching { DevicePublicKey.fromHex(finish.identityKey) }.getOrNull()
                ?: return fail(HandshakeFailure.MALFORMED)
        val signature = hexOrNull(finish.signature, SIGNATURE_BYTES) ?: return fail(HandshakeFailure.MALFORMED)
        val confirmation =
            hexOrNull(finish.confirmation, DERIVED_KEY_BYTES) ?: return fail(HandshakeFailure.MALFORMED)
        val pairingProof =
            finish.pairingProof?.let { hexOrNull(it, DERIVED_KEY_BYTES) ?: return fail(HandshakeFailure.MALFORMED) }
        if (finish.role == role) return fail(HandshakeFailure.SAME_ROLE)

        val transcript =
            finishTranscript(connectorKey, own.publicBytes, identity.publicKey, role, peer, finish.role)
        if (!peer.verify(transcript, signature)) return fail(HandshakeFailure.BAD_SIGNATURE)
        val secret = own.agree(connectorKey) ?: return fail(HandshakeFailure.MALFORMED)
        val keys = ExchangeKeys.derive(secret, transcript)
        if (!constantTimeEquals(keys.confirmation(CONNECTOR_LABEL), confirmation)) {
            return fail(HandshakeFailure.BAD_CONFIRMATION)
        }

        // Admission is the last check, so nothing after it can fail once the token is used up.
        var newlyPaired = false
        trust.admit(peer, pairingProof, transcript) { newlyPaired = true }?.let { return fail(it) }
        stage = Stage.DONE
        ephemeral = null
        return HandshakeStep.Complete(
            result =
                HandshakeResult(
                    peerIdentity = peer,
                    localRole = role,
                    peerRole = finish.role,
                    sendKey = SessionKey(keys.listenerToConnector),
                    receiveKey = SessionKey(keys.connectorToListener),
                    newlyPaired = newlyPaired,
                ),
            reply = HandshakeMessage.Accepted(keys.confirmation(LISTENER_LABEL).toHex()),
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

/** Handles one outgoing exchange. If [role] is null, the connector takes the role opposite the listener's. */
class ConnectorHandshake(
    private val identity: DeviceIdentity,
    private val expectation: PeerExpectation,
    private val role: Role? = null,
) {
    private var stage = Stage.NEW
    private var ephemeral: EphemeralKey? = EphemeralKey.generate()
    private var pending: Pending? = null

    /** Returns the message that opens the exchange. Call it once, before [receive]. */
    fun start(): HandshakeMessage.Hello {
        val own = checkNotNull(ephemeral.takeIf { stage == Stage.NEW }) { "The handshake has already started." }
        stage = Stage.AWAITING_RESPONSE
        return HandshakeMessage.Hello(HANDSHAKE_VERSION, own.publicBytes.toHex())
    }

    /** Handles the next message from the listener. */
    fun receive(message: HandshakeMessage): HandshakeStep =
        when {
            message is HandshakeMessage.Response && stage == Stage.AWAITING_RESPONSE -> onResponse(message)
            message is HandshakeMessage.Accepted && stage == Stage.AWAITING_ACCEPTED -> onAccepted(message)
            message is HandshakeMessage.Rejected -> fail(message.reason, notifyPeer = false)
            else -> fail(HandshakeFailure.UNEXPECTED_MESSAGE)
        }

    private fun onResponse(response: HandshakeMessage.Response): HandshakeStep {
        val own = ephemeral ?: return fail(HandshakeFailure.UNEXPECTED_MESSAGE)
        val listener =
            runCatching { DevicePublicKey.fromHex(response.identityKey) }.getOrNull()
                ?: return fail(HandshakeFailure.MALFORMED)
        val listenerKey =
            hexOrNull(response.ephemeralKey, EXCHANGE_KEY_BYTES)?.takeIf(::isWellFormedExchangeKey)
                ?: return fail(HandshakeFailure.MALFORMED)
        val signature = hexOrNull(response.signature, SIGNATURE_BYTES) ?: return fail(HandshakeFailure.MALFORMED)
        if (listener != expectation.listenerKey) return fail(HandshakeFailure.UNEXPECTED_PEER)
        val signed = responseTranscript(own.publicBytes, listenerKey, listener, response.role)
        if (!listener.verify(signed, signature)) return fail(HandshakeFailure.BAD_SIGNATURE)
        val localRole = role ?: response.role.opposite()
        if (localRole == response.role) return fail(HandshakeFailure.SAME_ROLE)

        val secret = own.agree(listenerKey) ?: return fail(HandshakeFailure.MALFORMED)
        val transcript =
            finishTranscript(own.publicBytes, listenerKey, listener, response.role, identity.publicKey, localRole)
        val keys = ExchangeKeys.derive(secret, transcript)
        val firstPairing = expectation as? PeerExpectation.FirstPairing
        pending =
            Pending(
                expectedConfirmation = keys.confirmation(LISTENER_LABEL),
                result =
                    HandshakeResult(
                        peerIdentity = listener,
                        localRole = localRole,
                        peerRole = response.role,
                        sendKey = SessionKey(keys.connectorToListener),
                        receiveKey = SessionKey(keys.listenerToConnector),
                        newlyPaired = firstPairing != null,
                    ),
            )
        ephemeral = null
        stage = Stage.AWAITING_ACCEPTED
        return HandshakeStep.Send(
            HandshakeMessage.Finish(
                identityKey = identity.publicKey.encodeToHex(),
                role = localRole,
                signature = identity.sign(transcript).toHex(),
                confirmation = keys.confirmation(CONNECTOR_LABEL).toHex(),
                pairingProof = firstPairing?.token?.proofFor(transcript)?.toHex(),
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

    private enum class Stage { NEW, AWAITING_RESPONSE, AWAITING_ACCEPTED, DONE }
}

/** Directional traffic keys and the shared confirmation key. */
private class ExchangeKeys(
    val connectorToListener: ByteArray,
    val listenerToConnector: ByteArray,
    private val confirmationKey: ByteArray,
    private val transcript: ByteArray,
) {
    fun confirmation(label: String): ByteArray = confirmationCode(confirmationKey, label, transcript)

    companion object {
        fun derive(
            sharedSecret: ByteArray,
            transcript: ByteArray,
        ): ExchangeKeys =
            try {
                ExchangeKeys(
                    connectorToListener = deriveKey(sharedSecret, CONNECTOR_KEY_LABEL, transcript),
                    listenerToConnector = deriveKey(sharedSecret, LISTENER_KEY_LABEL, transcript),
                    confirmationKey = deriveKey(sharedSecret, CONFIRMATION_KEY_LABEL, transcript),
                    transcript = transcript,
                )
            } finally {
                sharedSecret.fill(0)
            }
    }
}

/** The listener signs both ephemeral keys, its identity, and its role. All fields have fixed lengths. */
private fun responseTranscript(
    connectorKey: ByteArray,
    listenerKey: ByteArray,
    listener: DevicePublicKey,
    listenerRole: Role,
): ByteArray =
    transcriptHash(
        TRANSCRIPT_DOMAIN.encodeToByteArray(),
        byteArrayOf(RESPONSE_STAGE, HANDSHAKE_VERSION.toByte()),
        connectorKey,
        listenerKey,
        listener.toByteArray(),
        byteArrayOf(listenerRole.wireTag),
    )

/**
 * Adds the connector's identity and role to the response fields. The connector signs this hash and both peers
 * use it to derive keys.
 */
internal fun finishTranscript(
    connectorKey: ByteArray,
    listenerKey: ByteArray,
    listener: DevicePublicKey,
    listenerRole: Role,
    connector: DevicePublicKey,
    connectorRole: Role,
): ByteArray =
    transcriptHash(
        TRANSCRIPT_DOMAIN.encodeToByteArray(),
        byteArrayOf(FINISH_STAGE, HANDSHAKE_VERSION.toByte()),
        connectorKey,
        listenerKey,
        listener.toByteArray(),
        byteArrayOf(listenerRole.wireTag),
        connector.toByteArray(),
        byteArrayOf(connectorRole.wireTag),
    )

private val Role.wireTag: Byte
    get() =
        when (this) {
            Role.GUARDED -> 1
            Role.WATCHER -> 2
        }

private fun Role.opposite(): Role =
    when (this) {
        Role.GUARDED -> Role.WATCHER
        Role.WATCHER -> Role.GUARDED
    }

@OptIn(ExperimentalStdlibApi::class)
private fun ByteArray.toHex(): String = toHexString()
