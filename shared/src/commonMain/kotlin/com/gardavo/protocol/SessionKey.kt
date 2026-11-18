package com.gardavo.protocol

import org.kotlincrypto.random.CryptoRand

/** Holds a private copy of key material that can be cleared after use. */
class SessionKey(
    bytes: ByteArray,
) {
    private val keyBytes: ByteArray = bytes.copyOf()

    @Volatile
    private var cleared: Boolean = false

    init {
        require(keyBytes.size >= MIN_SECRET_BYTES) { "Session keys require at least 128 bits." }
    }

    /** True once [clear] has marked the key unusable. */
    val isCleared: Boolean
        get() = cleared

    // Returns a defensive copy of the raw key bytes.
    internal fun toByteArray(): ByteArray {
        check(!cleared) { "SessionKey has been cleared." }
        return keyBytes.copyOf()
    }

    /** Exports the raw secret as hexadecimal. Requires a key that has not been cleared. */
    @OptIn(ExperimentalStdlibApi::class)
    fun encodeToHex(): String {
        check(!cleared) { "SessionKey has been cleared." }
        return keyBytes.toHexString()
    }

    /** Overwrites the owned bytes and prevents further exports. */
    fun clear() {
        cleared = true
        keyBytes.fill(0)
    }

    /** Compares live key bytes in constant time for equal lengths. A cleared key equals only itself. */
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SessionKey) return false
        if (cleared || other.cleared) return false
        return constantTimeEquals(keyBytes, other.keyBytes)
    }

    /** Hashes the live key bytes and returns zero after the key is cleared. */
    override fun hashCode(): Int = if (cleared) 0 else keyBytes.contentHashCode()

    /** Redacts the raw secret in diagnostics. */
    override fun toString(): String = "SessionKey(REDACTED)"

    /** Creates keys from secure randomness or encoded bytes. */
    companion object {
        /** Default length of a generated key in bytes. */
        const val KEY_SIZE_BYTES: Int = 32

        private const val MIN_SECRET_BYTES: Int = 16

        /** Generates a random key of at least 16 bytes. */
        fun generate(sizeBytes: Int = KEY_SIZE_BYTES): SessionKey {
            require(sizeBytes >= MIN_SECRET_BYTES) { "Session keys require at least 128 bits." }
            val randomBytes = ByteArray(sizeBytes)
            try {
                CryptoRand.Default.nextBytes(randomBytes)
                return SessionKey(randomBytes)
            } finally {
                randomBytes.fill(0)
            }
        }

        /** Reads a hexadecimal secret of at least 16 bytes and clears the temporary decoded buffer. */
        @OptIn(ExperimentalStdlibApi::class)
        fun fromHex(hex: String): SessionKey {
            validateSecret(hex)
            val decoded = hex.hexToByteArray()
            try {
                return SessionKey(decoded)
            } finally {
                decoded.fill(0)
            }
        }

        private fun validateSecret(hex: String) {
            require(
                hex.length >= MIN_SECRET_BYTES * 2 && hex.length % 2 == 0 && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' },
            ) {
                "A secret must encode at least 128 bits as hexadecimal."
            }
        }
    }
}

internal fun constantTimeEquals(
    left: ByteArray,
    right: ByteArray,
): Boolean {
    if (left.size != right.size) return false

    var diff = 0
    for (i in left.indices) {
        diff = diff or (left[i].toInt() xor right[i].toInt())
    }
    return diff == 0
}
