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

    fun multiply(
        a: Int,
        b: Int,
    ): Int = if (a == 0 || b == 0) 0 else powers[(logarithms[a] + logarithms[b]) % NONZERO_ELEMENTS]

    /** α raised to [exponent], where α is the field's generator, 2. */
    fun alphaTo(exponent: Int): Int = powers[exponent % NONZERO_ELEMENTS]
}

/** The coefficients of (x − α⁰)(x − α¹)…(x − αⁿ⁻¹) for n = [degree], highest power first. */
internal fun reedSolomonGenerator(degree: Int): IntArray {
    var product = intArrayOf(1)
    repeat(degree) { exponent ->
        val root = GaloisField.alphaTo(exponent)
        val next = IntArray(product.size + 1)
        product.forEachIndexed { index, coefficient ->
            next[index] = next[index] xor coefficient
            next[index + 1] = next[index + 1] xor GaloisField.multiply(coefficient, root)
        }
        product = next
    }
    return product
}

/** The error correction codewords for [data]: the remainder of data · xⁿ divided by [generator]. */
internal fun reedSolomonRemainder(
    data: IntArray,
    generator: IntArray,
): IntArray {
    val degree = generator.size - 1
    val remainder = IntArray(degree)
    for (codeword in data) {
        val factor = codeword xor remainder[0]
        remainder.copyInto(remainder, destinationOffset = 0, startIndex = 1)
        remainder[degree - 1] = 0
        for (index in 0 until degree) {
            remainder[index] = remainder[index] xor GaloisField.multiply(generator[index + 1], factor)
        }
    }
    return remainder
}
