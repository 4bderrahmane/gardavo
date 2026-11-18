package com.gardavo.protocol

import org.kotlincrypto.random.CryptoRand

private const val PAIRING_PROOF_LABEL = "gardavo-pairing-v1"

/** One-time secret carried in a pairing ticket. */
class PairingToken private constructor(
    private val bytes: ByteArray,
) {
    /** Returns the token as lowercase hexadecimal, for the pairing code. */
    @OptIn(ExperimentalStdlibApi::class)
    fun encodeToHex(): String = bytes.toHexString()

    /** Proves possession of the token for this handshake transcript. */
    internal fun proofFor(transcript: ByteArray): ByteArray = confirmationCode(bytes, PAIRING_PROOF_LABEL, transcript)

    /** Compares token bytes in constant time. */
    override fun equals(other: Any?): Boolean = other is PairingToken && constantTimeEquals(bytes, other.bytes)

    /** Hashes the same bytes used for equality. */
    override fun hashCode(): Int = bytes.contentHashCode()

    /** Redacts the token in diagnostics. */
    override fun toString(): String = "PairingToken(REDACTED)"

    /** Generates tokens and parses the ticket encoding. */
    companion object {
        /** Length of a token in bytes. */
        const val SIZE_BYTES: Int = 16

        /** Creates a token from the platform's secure random source. */
        fun generate(): PairingToken = PairingToken(ByteArray(SIZE_BYTES).also { CryptoRand.Default.nextBytes(it) })

        /** Reads a token from the hexadecimal form produced by [encodeToHex]. */
        fun fromHex(hex: String): PairingToken =
            PairingToken(
                requireNotNull(hexOrNull(hex, SIZE_BYTES)) { "A pairing token is $SIZE_BYTES bytes of hexadecimal." },
            )
    }
}

/**
 * Tracks the remembered peer and the open pairing token. Only successful first pairing consumes the token and
 * replaces the peer, together under one lock.
 */
class ListenerTrust(
    knownPeer: DevicePublicKey? = null,
) {
    private val lock = Any()
    private var remembered: DevicePublicKey? = knownPeer
    private var openToken: PairingToken? = null

    /** Null until a peer is remembered. */
    val knownPeer: DevicePublicKey?
        get() = synchronized(lock) { remembered }

    /** Whether a pairing token is waiting to be used. */
    val isPairingOpen: Boolean
        get() = synchronized(lock) { openToken != null }

    /** Issues a token and invalidates any previous one. */
    fun openPairing(): PairingToken = synchronized(lock) { PairingToken.generate().also { openToken = it } }

    /** Invalidates the outstanding pairing ticket. */
    fun closePairing() {
        synchronized(lock) { openToken = null }
    }

    /** Forgets the remembered peer, so it must pair again. */
    fun forgetPeer() {
        synchronized(lock) { remembered = null }
    }

    /** Returns null on admission. First pairing also invokes [onPaired] inside the trust lock. */
    internal fun admit(
        peer: DevicePublicKey,
        pairingProof: ByteArray?,
        transcript: ByteArray,
        onPaired: () -> Unit,
    ): HandshakeFailure? =
        synchronized(lock) {
            if (pairingProof == null) {
                return@synchronized if (peer == remembered) null else HandshakeFailure.UNKNOWN_PEER
            }
            val token = openToken ?: return@synchronized HandshakeFailure.BAD_TOKEN
            if (!constantTimeEquals(token.proofFor(transcript), pairingProof)) {
                return@synchronized HandshakeFailure.BAD_TOKEN
            }
            openToken = null
            remembered = peer
            onPaired()
            null
        }
}

/** Listener identity and credentials for an outgoing handshake. */
sealed interface PeerExpectation {
    /** Identity the listener must prove. */
    val listenerKey: DevicePublicKey

    /** Authenticate the listener using the key and token from its ticket. */
    class FirstPairing(
        /** Listener identity from the pairing ticket. */
        override val listenerKey: DevicePublicKey,
        /** Token from the pairing code, proven to the listener during the exchange. */
        val token: PairingToken,
    ) : PeerExpectation

    /** Reconnect using the saved listener identity. */
    class KnownPeer(
        /** Listener identity saved after a successful pairing. */
        override val listenerKey: DevicePublicKey,
    ) : PeerExpectation
}
