package com.gardavo.protocol

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDSA
import dev.whyoleg.cryptography.algorithms.SHA256

private val ecdsa: ECDSA by lazy { CryptographyProvider.Default.get(ECDSA) }

class DeviceIdentity private constructor(
    private val privateKey: ECDSA.PrivateKey,
    val publicKey: DevicePublicKey,
) {
    fun sign(data: ByteArray): ByteArray = privateKey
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

    override fun toString(): String = "DeviceIdentity(publicKey=${publicKey.fingerprint}, privateKey=REDACTED)"

    companion object {
        internal const val SIGNATURE_BYTES: Int = 64
        private const val PRIVATE_SCALAR_BYTES: Int = 32
        private const val STORED_SIZE_BYTES: Int = DevicePublicKey.ENCODED_SIZE_BYTES + PRIVATE_SCALAR_BYTES
        private val probe: ByteArray = "gardavo-identity-check".encodeToByteArray()

        fun generate(): DeviceIdentity {
            val keyPair = ecdsa.keyPairGenerator(EC.Curve.P256).generateKeyBlocking()
            return DeviceIdentity(keyPair.privateKey, DevicePublicKey.wrap(keyPair.publicKey))
        }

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
                    DeviceIdentity(privateKey, publicKey).takeIf { it.publicKey.verify(probe, it.sign(probe)) }
                }.getOrNull()
            } finally {
                secret.fill(0)
            }
        }

        fun loadOrCreate(store: IdentityStore): DeviceIdentity {
            load(store)?.let { return it }
            // Another copy of the app may save its identity while this one waits for the lock. Reading again under
            // the lock makes this copy use that identity instead of replacing it with its own.
            return store.withCreationLock { load(store) ?: create(store) }
        }

        private fun load(store: IdentityStore): DeviceIdentity? {
            val saved = store.read() ?: return null
            try {
                return decodeOrNull(saved)
            } finally {
                saved.fill(0)
            }
        }

        private fun create(store: IdentityStore): DeviceIdentity {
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

class DevicePublicKey private constructor(
    private val encoded: ByteArray,
    private val key: ECDSA.PublicKey,
) {
    val fingerprint: String by lazy {
        CryptographyProvider.Default
            .get(SHA256)
            .hasher()
            .hashBlocking(encoded)
            .copyOf(FINGERPRINT_BYTES)
            .toHexString()
    }

    fun verify(data: ByteArray, signature: ByteArray): Boolean = runCatching {
        key
            .signatureVerifier(SHA256, ECDSA.SignatureFormat.RAW)
            .tryVerifySignatureBlocking(data, signature)
    }.getOrDefault(false)

    fun toByteArray(): ByteArray = encoded.copyOf()

    fun encodeToHex(): String = encoded.toHexString()

    override fun equals(other: Any?): Boolean = other is DevicePublicKey && encoded.contentEquals(other.encoded)

    override fun hashCode(): Int = encoded.contentHashCode()

    override fun toString(): String = "DevicePublicKey($fingerprint)"

    companion object {
        const val ENCODED_SIZE_BYTES: Int = COMPRESSED_POINT_BYTES
        private const val FINGERPRINT_BYTES: Int = 8

        fun decode(bytes: ByteArray): DevicePublicKey {
            require(isCompressedPoint(bytes)) {
                "A device public key is a compressed P-256 point of $ENCODED_SIZE_BYTES bytes."
            }
            val key =
                runCatching {
                    ecdsa
                        .publicKeyDecoder(EC.Curve.P256)
                        .decodeFromByteArrayBlocking(EC.PublicKey.Format.RAW.Compressed, bytes)
                }.getOrElse {
                    throw IllegalArgumentException("The bytes do not describe a P-256 public key.")
                }
            return wrap(key)
        }

        fun fromHex(hex: String): DevicePublicKey {
            val bytes =
                runCatching { hex.hexToByteArray() }
                    .getOrElse {
                        throw IllegalArgumentException("A device public key must be hexadecimal.")
                    }
            return decode(bytes)
        }

        internal fun wrap(key: ECDSA.PublicKey): DevicePublicKey =
            DevicePublicKey(key.encodeToByteArrayBlocking(EC.PublicKey.Format.RAW.Compressed), key)
    }
}
