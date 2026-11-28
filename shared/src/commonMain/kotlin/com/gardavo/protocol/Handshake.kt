package com.gardavo.protocol

import com.gardavo.engine.Role

const val HANDSHAKE_VERSION: Int = 1

// Prefixes every transcript and salts every derived key, so neither can be mistaken for another protocol's.
internal const val HANDSHAKE_DOMAIN: String = "gardavo-handshake-v1"

class HandshakeResult internal constructor(
    val peerIdentity: DevicePublicKey,
    val peerName: String,
    val localRole: Role,
    val peerRole: Role,
    val sendKey: SessionKey,
    val receiveKey: SessionKey,
    val newlyPaired: Boolean,
)

sealed interface HandshakeStep {
    class Send(
        val message: HandshakeMessage,
    ) : HandshakeStep

    /** Send any final [reply] before using [result]. */
    class Complete(
        val result: HandshakeResult,
        val reply: HandshakeMessage?,
    ) : HandshakeStep

    /** Send any [reply] before closing the connection. */
    class Failed(
        val reason: HandshakeFailure,
        val reply: HandshakeMessage?,
    ) : HandshakeStep
}
