package com.gardavo.protocol

import com.gardavo.engine.Role
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Keys, signatures, and proofs use lowercase hexadecimal.
@Serializable
sealed interface HandshakeMessage {
    @Serializable
    @SerialName("hello")
    data class Hello(
        val version: Int,
        val ephemeralKey: String,
    ) : HandshakeMessage

    @Serializable
    @SerialName("response")
    data class Response(
        val ephemeralKey: String,
        val identityKey: String,
        val role: Role,
        val deviceName: String,
        /** Listener's signature over both fresh keys, its identity, its role, and its name. */
        val signature: String,
    ) : HandshakeMessage

    @Serializable
    @SerialName("finish")
    data class Finish(
        val identityKey: String,
        val role: Role,
        val deviceName: String,
        val signature: String,
        /** Code that only a holder of the derived session keys can compute. */
        val confirmation: String,
        /** Proof of the one-time pairing token, sent only on first pairing. */
        val pairingProof: String? = null,
    ) : HandshakeMessage

    @Serializable
    @SerialName("accepted")
    data class Accepted(
        val confirmation: String,
    ) : HandshakeMessage

    @Serializable
    @SerialName("rejected")
    data class Rejected(
        val reason: HandshakeFailure,
    ) : HandshakeMessage
}

@Serializable
enum class HandshakeFailure {
    UNSUPPORTED_VERSION,

    MALFORMED,

    UNEXPECTED_MESSAGE,

    // The listener's identity differed from the ticket or saved key.
    UNEXPECTED_PEER,

    // The connector is not the remembered peer and offered no pairing proof.
    UNKNOWN_PEER,

    BAD_SIGNATURE,

    // The proof failed, or the token had already been used or withdrawn.
    BAD_TOKEN,

    // The proof matched a token whose time limit had passed.
    EXPIRED_TOKEN,

    SAME_ROLE,

    BAD_CONFIRMATION,

    NO_ANSWER,
}
