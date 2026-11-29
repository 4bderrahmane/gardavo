package com.gardavo.qr

/** Arithmetic in GF(256) built on the QR code polynomial x⁸ + x⁴ + x³ + x² + 1. */
internal object GaloisField {
    private const val FIELD_POLYNOMIAL = 0x11D
    private const val NONZERO_ELEMENTS = 255

    private val powers = IntArray(NONZERO_ELEMENTS)
    private val logarithms = IntArray(NONZERO_ELEMENTS + 1)

    init {
        var value = 1
        for (exponent in 0 until NONZERO_ELEMENTS) {
            powers[exponent] = value
            logarithms[value] = exponent
            value = value shl 1
            if (value > NONZERO_ELEMENTS) value = value xor FIELD_POLYNOMIAL
        }
    }

    fun multiply(a: Int, b: Int): Int = if (a == 0 || b == 0) 0 else powers[(logarithms[a] + logarithms[b]) % NONZERO_ELEMENTS]

    /** α raised to [exponent], where α is the field's generator, 2. */
    fun alphaTo(exponent: Int): Int = powers[exponent % NONZERO_ELEMENTS]
}
