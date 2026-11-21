package com.gardavo.protocol

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.kotlincrypto.random.CryptoRand

private const val PAIRING_PROOF_LABEL = "gardavo-pairing-v1"

class PairingToken private constructor(
    private val bytes: ByteArray,
) {
    fun encodeToHex(): String = bytes.toHexString()

    internal fun proofFor(transcript: ByteArray): ByteArray = confirmationCode(bytes, PAIRING_PROOF_LABEL, transcript)

    override fun equals(other: Any?): Boolean = other is PairingToken && constantTimeEquals(bytes, other.bytes)

    override fun hashCode(): Int = bytes.contentHashCode()

    override fun toString(): String = "PairingToken(REDACTED)"

    companion object {
        const val SIZE_BYTES: Int = 16

        fun generate(): PairingToken = PairingToken(ByteArray(SIZE_BYTES).also { CryptoRand.Default.nextBytes(it) })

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
    private val _pairingOpen = MutableStateFlow(false)

    val knownPeer: DevicePublicKey?
        get() = synchronized(lock) { remembered }

    /** True while a token can still admit a device, so the code that carries it is worth showing. */
    val pairingOpen: StateFlow<Boolean> = _pairingOpen.asStateFlow()

    fun openPairing(): PairingToken =
        synchronized(lock) {
            PairingToken.generate().also {
                openToken = it
                _pairingOpen.value = true
            }
        }

    fun closePairing() {
        synchronized(lock) {
            openToken = null
            _pairingOpen.value = false
        }
    }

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
            _pairingOpen.value = false
            remembered = peer
            onPaired()
            null
        }
}

sealed interface PeerExpectation {
    val listenerKey: DevicePublicKey

    class FirstPairing(
        override val listenerKey: DevicePublicKey,
        val token: PairingToken,
    ) : PeerExpectation

    class KnownPeer(
        override val listenerKey: DevicePublicKey,
    ) : PeerExpectation
}
