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
    knownPeerName: String? = null,
) {
    private val lock = Any()
    private var remembered: DevicePublicKey? = knownPeer
    private var rememberedName: String? = knownPeerName?.takeIf { knownPeer != null }
    private var openToken: PairingToken? = null
    private var expiredToken: PairingToken? = null
    private var expiresAtMillis: Long = Long.MAX_VALUE
    private val _pairingOpen = MutableStateFlow(false)
    private val _pairingExpired = MutableStateFlow(false)

    val knownPeer: DevicePublicKey?
        get() = synchronized(lock) { remembered }

    val knownPeerName: String?
        get() = synchronized(lock) { rememberedName }

    /** True while a token can still admit a device, so the code that carries it is worth showing. */
    val pairingOpen: StateFlow<Boolean> = _pairingOpen.asStateFlow()

    /** True after an unused open token passes its deadline, until a new code or pairing replaces it. */
    val pairingExpired: StateFlow<Boolean> = _pairingExpired.asStateFlow()

    fun openPairing(
        nowMillis: Long,
        ttlMillis: Long = DEFAULT_PAIRING_TTL_MILLIS,
    ): PairingToken {
        require(ttlMillis > 0L) { "A pairing token lifetime must be positive." }
        return synchronized(lock) {
            PairingToken.generate().also {
                openToken = it
                expiredToken = null
                expiresAtMillis = if (Long.MAX_VALUE - ttlMillis < nowMillis) Long.MAX_VALUE else nowMillis + ttlMillis
                _pairingExpired.value = false
                _pairingOpen.value = true
            }
        }
    }

    /** Marks the open token expired once [nowMillis] reaches its deadline, and returns whether the current code has expired. */
    fun expireIfDue(nowMillis: Long): Boolean = synchronized(lock) { expireIfDueLocked(nowMillis) }

    fun closePairing() {
        synchronized(lock) {
            openToken = null
            expiredToken = null
            _pairingOpen.value = false
            _pairingExpired.value = false
        }
    }

    fun forgetPeer() {
        synchronized(lock) {
            remembered = null
            rememberedName = null
        }
    }

    /** Returns null on admission. First pairing also invokes [onPaired] inside the trust lock. */
    internal fun admit(
        peer: DevicePublicKey,
        peerName: String,
        pairingProof: ByteArray?,
        transcript: ByteArray,
        nowMillis: Long,
        onPaired: () -> Unit,
    ): HandshakeFailure? =
        synchronized(lock) {
            if (pairingProof == null) {
                return@synchronized if (peer == remembered) {
                    rememberedName = peerName
                    null
                } else {
                    HandshakeFailure.UNKNOWN_PEER
                }
            }
            expireIfDueLocked(nowMillis)
            val active = openToken
            if (active != null) {
                if (!constantTimeEquals(active.proofFor(transcript), pairingProof)) {
                    return@synchronized HandshakeFailure.BAD_TOKEN
                }
                openToken = null
                expiredToken = null
                _pairingOpen.value = false
                _pairingExpired.value = false
                remembered = peer
                rememberedName = peerName
                onPaired()
                return@synchronized null
            }
            val expired = expiredToken
            if (expired != null && constantTimeEquals(expired.proofFor(transcript), pairingProof)) {
                return@synchronized HandshakeFailure.EXPIRED_TOKEN
            }
            HandshakeFailure.BAD_TOKEN
        }

    private fun expireIfDueLocked(nowMillis: Long): Boolean {
        val active = openToken
        if (active != null && nowMillis >= expiresAtMillis) {
            expiredToken = active
            openToken = null
            _pairingOpen.value = false
            _pairingExpired.value = true
        }
        return _pairingExpired.value
    }

    companion object {
        const val DEFAULT_PAIRING_TTL_MILLIS: Long = 5 * 60_000L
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
