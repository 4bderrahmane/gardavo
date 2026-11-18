package com.gardavo.protocol

import com.gardavo.engine.Role
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Handshake wire messages. Keys, signatures, and proofs use lowercase hexadecimal. */
@Serializable
sealed interface HandshakeMessage {
    /** Opens a connection with a fresh public key. */
    @Serializable
    @SerialName("hello")
    data class Hello(
        /** Handshake version the connector speaks. */
        val version: Int,
        /** Connector's key-exchange public key for this connection only. */
        val ephemeralKey: String,
    ) : HandshakeMessage

    /** Supplies the listener's identity and signed response. */
    @Serializable
    @SerialName("response")
    data class Response(
        /** Listener's ephemeral public key for this exchange. */
        val ephemeralKey: String,
        /** Listener's long-term identity public key. */
        val identityKey: String,
        /** Role the listener holds in this session. */
        val role: Role,
        /** Listener's signature over both fresh keys, its identity, and its role. */
        val signature: String,
    ) : HandshakeMessage

    /** Proves the connector's identity and that it derived the session keys. */
    @Serializable
    @SerialName("finish")
    data class Finish(
        /** Connector's long-term identity public key. */
        val identityKey: String,
        /** Role the connector holds in this session. */
        val role: Role,
        /** Connector's signature over the handshake transcript. */
        val signature: String,
        /** Code that only a holder of the derived session keys can compute. */
        val confirmation: String,
        /** Proof of the one-time pairing token, sent only on first pairing. */
        val pairingProof: String? = null,
    ) : HandshakeMessage

    /** Final reply before the connector can send application messages. */
    @Serializable
    @SerialName("accepted")
    data class Accepted(
        /** Listener's proof that it derived the same keys. */
        val confirmation: String,
    ) : HandshakeMessage

    /** An unauthenticated refusal. Treat the reason as a diagnostic hint. */
    @Serializable
    @SerialName("rejected")
    data class Rejected(
        /** Reason the sender gives for refusing. */
        val reason: HandshakeFailure,
    ) : HandshakeMessage
}

/** Reasons a connection failed to establish session keys. */
@Serializable
enum class HandshakeFailure {
    /** The peer speaks a handshake version this build does not know. */
    UNSUPPORTED_VERSION,

    /** A key, signature, or proof was missing or malformed. */
    MALFORMED,

    /** A message arrived that does not belong at this point of the exchange. */
    UNEXPECTED_MESSAGE,

    /** The listener's identity differed from the ticket or saved key. */
    UNEXPECTED_PEER,

    /** The connector is not the remembered peer and offered no pairing proof. */
    UNKNOWN_PEER,

    /** The signature does not match the identity that claims to have made it. */
    BAD_SIGNATURE,

    /** The proof failed, or the token had already been used or withdrawn. */
    BAD_TOKEN,

    /** Both devices claim the same role. */
    SAME_ROLE,

    /** The peer did not prove that it derived the same session keys. */
    BAD_CONFIRMATION,

    /** The peer did not complete the exchange in time. */
    NO_ANSWER,
}
