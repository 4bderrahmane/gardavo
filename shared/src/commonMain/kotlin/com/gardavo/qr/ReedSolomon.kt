package com.gardavo.qr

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
internal fun reedSolomonRemainder(data: IntArray, generator: IntArray): IntArray {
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
