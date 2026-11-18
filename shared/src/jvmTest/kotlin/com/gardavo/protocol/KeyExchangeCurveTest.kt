package com.gardavo.protocol

import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** P-256 point validation by the JVM key-agreement provider. */
class KeyExchangeCurveTest {
    /** Compares key agreement with the curve equation for small x-coordinates. */
    @Test
    fun agreementAcceptsExactlyThePointsThatLieOnTheCurve() {
        val own = EphemeralKey.generate()
        var onCurve = 0
        var offCurve = 0

        for (x in 1..40) {
            val secret = own.agree(compressedPoint(BigInteger.valueOf(x.toLong())))
            if (hasPointWithX(BigInteger.valueOf(x.toLong()))) {
                onCurve++
                assertNotNull(secret, "x=$x is on the curve and must be accepted")
            } else {
                offCurve++
                assertNull(secret, "x=$x is not on the curve and must be refused")
            }
        }

        assertTrue(onCurve > 0 && offCurve > 0, "the sample must contain both kinds of x")
    }

    /** Both parties derive the same secret from each other's public keys. */
    @Test
    fun bothPartiesDeriveTheSameSecret() {
        val first = EphemeralKey.generate()
        val second = EphemeralKey.generate()

        val fromFirst = assertNotNull(first.agree(second.publicBytes))
        val fromSecond = assertNotNull(second.agree(first.publicBytes))

        assertEquals(fromFirst.toList(), fromSecond.toList())
        assertEquals(EXCHANGE_KEY_BYTES - 1, fromFirst.size)
    }

    private fun compressedPoint(x: BigInteger): ByteArray {
        val coordinate = x.toByteArray().takeLast(EXCHANGE_KEY_BYTES - 1)
        return ByteArray(EXCHANGE_KEY_BYTES).also {
            it[0] = 2
            coordinate.toByteArray().copyInto(it, destinationOffset = EXCHANGE_KEY_BYTES - coordinate.size)
        }
    }

    /** Euler's criterion on the right-hand side of y² = x³ − 3x + b over the P-256 field. */
    private fun hasPointWithX(x: BigInteger): Boolean {
        val rightHandSide =
            x
                .pow(3)
                .subtract(x.multiply(BigInteger.valueOf(3)))
                .add(B)
                .mod(P)
        return rightHandSide.modPow(P.subtract(BigInteger.ONE).shiftRight(1), P) == BigInteger.ONE
    }

    private companion object {
        val P = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
        val B = BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16)
    }
}
