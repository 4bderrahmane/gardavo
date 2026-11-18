package com.gardavo.protocol

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDSA
import dev.whyoleg.cryptography.algorithms.SHA256

private val ecdsa: ECDSA by lazy { CryptographyProvider.Default.get(ECDSA) }

/** Long-term signing identity used to authenticate this device during pairing and reconnection. */
class DeviceIdentity private constructor(
    private val privateKey: ECDSA.PrivateKey,
    /** The part of the identity a peer can save and verify. */
    val publicKey: DevicePublicKey,
) {
    /** Signs handshake data with this device's P-256 identity key and returns a raw ECDSA signature. */
    fun sign(data: ByteArray): ByteArray =
        privateKey
            .signatureGenerator(SHA256, ECDSA.SignatureFormat.RAW)
            .generateSignatureBlocking(data)

    // Storage layout is the public key followed by the private scalar.
    internal fun encodeForStorage(): ByteArray {
        val secret = privateKey.encodeToByteArrayBlocking(EC.PrivateKey.Format.RAW)
        try {
            return publicKey.toByteArray() + secret
        } finally {
            secret.fill(0)
        }
    }

    /** Identifies the device by fingerprint in diagnostics. */
    override fun toString(): String = "DeviceIdentity(publicKey=${publicKey.fingerprint}, privateKey=REDACTED)"

    /** Creates device identities and restores them from storage. */
    companion object {
        private const val PRIVATE_SCALAR_BYTES: Int = 32
        private const val STORED_SIZE_BYTES: Int = DevicePublicKey.ENCODED_SIZE_BYTES + PRIVATE_SCALAR_BYTES
        private val PROBE: ByteArray = "gardavo-identity-check".encodeToByteArray()

        /** Generates a fresh P-256 signing identity. */
        fun generate(): DeviceIdentity {
            val keyPair = ecdsa.keyPairGenerator(EC.Curve.P256).generateKeyBlocking()
            return DeviceIdentity(keyPair.privateKey, DevicePublicKey.wrap(keyPair.publicKey))
        }

        /** Returns null for malformed bytes or a mismatched key pair. */
        internal fun decodeOrNull(encoded: ByteArray): DeviceIdentity? {
            if (encoded.size != STORED_SIZE_BYTES) return null
            val secret = encoded.copyOfRange(DevicePublicKey.ENCODED_SIZE_BYTES, encoded.size)
            try {
                return runCatching {
                    val publicKey = DevicePublicKey.decode(encoded.copyOf(DevicePublicKey.ENCODED_SIZE_BYTES))
                    val privateKey =
                        ecdsa
                            .privateKeyDecoder(EC.Curve.P256)
                            .decodeFromByteArrayBlocking(EC.PrivateKey.Format.RAW, secret)
                    DeviceIdentity(privateKey, publicKey).takeIf { it.publicKey.verify(PROBE, it.sign(PROBE)) }
                }.getOrNull()
            } finally {
                secret.fill(0)
            }
        }

        /** Restores the saved identity or saves a new one if the stored key pair is missing or invalid. */
        fun loadOrCreate(store: IdentityStore): DeviceIdentity {
            val saved = store.read()
            if (saved != null) {
                try {
                    decodeOrNull(saved)?.let { return it }
                } finally {
                    saved.fill(0)
                }
            }
            val created = generate()
            val encoded = created.encodeForStorage()
            try {
                store.write(encoded)
            } finally {
                encoded.fill(0)
            }
            return created
        }
    }
}

/** A device's compressed P-256 identity key, used to verify its signatures. */
class DevicePublicKey private constructor(
    private val encoded: ByteArray,
    private val key: ECDSA.PublicKey,
) {
    /** First eight bytes of the key's SHA-256 digest, in hexadecimal for display. */
    @OptIn(ExperimentalStdlibApi::class)
    val fingerprint: String by lazy {
        CryptographyProvider.Default
            .get(SHA256)
            .hasher()
            .hashBlocking(encoded)
            .copyOf(FINGERPRINT_BYTES)
            .toHexString()
    }

    /** Returns whether the raw ECDSA signature matches these bytes under this key. */
    fun verify(
        data: ByteArray,
        signature: ByteArray,
    ): Boolean =
        runCatching {
            key
                .signatureVerifier(SHA256, ECDSA.SignatureFormat.RAW)
                .tryVerifySignatureBlocking(data, signature)
        }.getOrDefault(false)

    /** Returns a copy of the compressed point for storage or transmission. */
    fun toByteArray(): ByteArray = encoded.copyOf()

    /** Encodes the full public key for a pairing ticket. */
    @OptIn(ExperimentalStdlibApi::class)
    fun encodeToHex(): String = encoded.toHexString()

    /** Compares the encoded points across crypto provider instances. */
    override fun equals(other: Any?): Boolean = (other is DevicePublicKey) && encoded.contentEquals(other.encoded)

    /** Hashes the same encoded point used for equality. */
    override fun hashCode(): Int = encoded.contentHashCode()

    /** Uses the short fingerprint in diagnostics. */
    override fun toString(): String = "DevicePublicKey($fingerprint)"

    /** Decodes the public identity shared with a peer. */
    companion object {
        /** One prefix byte followed by the 32-byte x-coordinate of a compressed P-256 point. */
        const val ENCODED_SIZE_BYTES: Int = 33

        private const val FINGERPRINT_BYTES: Int = 8
        private const val EVEN_POINT_PREFIX: Byte = 2
        private const val ODD_POINT_PREFIX: Byte = 3

        /**
         * Decodes a compressed point. The platform checks the curve point when decoding or verifying a
         * signature.
         */
        fun decode(bytes: ByteArray): DevicePublicKey {
            require(
                bytes.size == ENCODED_SIZE_BYTES && (bytes[0] == EVEN_POINT_PREFIX || bytes[0] == ODD_POINT_PREFIX),
            ) {
                "A device public key is a compressed P-256 point of $ENCODED_SIZE_BYTES bytes."
            }
            val key =
                runCatching {
                    ecdsa
                        .publicKeyDecoder(EC.Curve.P256)
                        .decodeFromByteArrayBlocking(EC.PublicKey.Format.RAW.Compressed, bytes)
                }.getOrElse { throw IllegalArgumentException("The bytes do not describe a P-256 public key.") }
            return wrap(key)
        }

        /** Reads a compressed public key from the hexadecimal form used in pairing tickets. */
        @OptIn(ExperimentalStdlibApi::class)
        fun fromHex(hex: String): DevicePublicKey {
            val bytes =
                runCatching { hex.hexToByteArray() }
                    .getOrElse { throw IllegalArgumentException("A device public key must be hexadecimal.") }
            return decode(bytes)
        }

        internal fun wrap(key: ECDSA.PublicKey): DevicePublicKey =
            DevicePublicKey(key.encodeToByteArrayBlocking(EC.PublicKey.Format.RAW.Compressed), key)
    }
}
