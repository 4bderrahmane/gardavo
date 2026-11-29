package com.gardavo.qr

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QRCodeTest {
    @Test
    fun helloWorldAtVersionOneMediumGivesTheWorkedExampleCodewords() {
        val data = QRSegment.of("HELLO WORLD").toDataCodewords(version = 1, capacityCodewords = 16)
        val errorCorrection = reedSolomonRemainder(data, reedSolomonGenerator(10))

        assertContentEquals(intArrayOf(32, 91, 11, 120, 209, 114, 220, 77, 67, 64, 236, 17, 236, 17, 236, 17), data)
        assertContentEquals(intArrayOf(196, 35, 39, 119, 235, 215, 231, 226, 93, 23), errorCorrection)
        assertEquals(16, dataCodewordCount(26, 1, QRErrorCorrection.MEDIUM))
    }

    @Test
    fun nonAsciiTextDeclaresUtf8BeforeItsBytes() {
        val data = QRSegment.of("é").toDataCodewords(version = 1, capacityCodewords = 16)

        // ECI 0111 and assignment 26, byte mode 0100, count 2, then the UTF-8 bytes C3 A9.
        assertContentEquals(intArrayOf(0x71, 0xA4, 0x02, 0xC3, 0xA9, 0x00), data.copyOf(6))
    }

    @Test
    fun asciiByteTextNeedsNoEciHeader() {
        val data = QRSegment.of("hello").toDataCodewords(version = 1, capacityCodewords = 16)

        assertEquals(0b0100, data[0] shr 4)
    }

    @Test
    fun aFinderShapeInTheDataAreaIsADecoyButTheRealFindersAreNot() {
        val size = 25
        val modules = BooleanArray(size * size)
        for ((centreX, centreY) in listOf(3 to 3, size - 4 to 3, 3 to size - 4)) drawFinder(modules, size, centreX, centreY)

        assertEquals(emptySet(), finderDecoys(modules, size))

        drawFinder(modules, size, 12, 12)
        assertEquals(setOf(FinderDecoy(12, 12, matchesFinderSize = true, linesUpWithFinder = false)), finderDecoys(modules, size))
    }

    @Test
    fun aDecoyIsMarkedWhenItHasAFindersSizeOrLinesUpWithAFinder() {
        val size = 41
        val modules = BooleanArray(size * size)
        for ((centreX, centreY) in listOf(3 to 3, size - 4 to 3, 3 to size - 4)) drawFinder(modules, size, centreX, centreY)
        drawFinder(modules, size, 20, 20)
        drawRings(modules, size, left = 24, top = 24, side = 9)
        drawFinder(modules, size, 12, 3)

        assertEquals(
            setOf(
                FinderDecoy(20, 20, matchesFinderSize = true, linesUpWithFinder = false),
                FinderDecoy(28, 28, matchesFinderSize = false, linesUpWithFinder = false),
                FinderDecoy(12, 3, matchesFinderSize = true, linesUpWithFinder = true),
            ),
            finderDecoys(modules, size),
        )
    }

    @Test
    fun encoderChoosesAMaskWithoutDecoysWhenOneExists() {
        val code =
            "GARDAVO:1:G:192.168.26.138:20929:022ABA8ABDC608F7D17F4EAA5BF348F14E352B091C9C411FC4FDD92236F916742E:" +
                "9B5EBFE9760BBBAE84DD6C76DBDE388A"
        val withDecoy = QRCode.encode(code, QRErrorCorrection.MEDIUM, mask = 1)
        val chosen = QRCode.encode(code)

        assertTrue(finderDecoys(withDecoy.modules(), withDecoy.size).any { it.x == 14 && it.y == 27 })
        assertEquals(emptySet(), finderDecoys(chosen.modules(), chosen.size))
    }

    @Test
    fun whenEveryMaskLeavesADecoyTheEncoderAvoidsDecoysOfAFindersSizeOrInLineWithOne() {
        for ((code, earlierMask) in CODES_WITH_A_DECOY_UNDER_EVERY_MASK) {
            for (mask in 0 until 8) {
                val symbol = QRCode.encode(code, QRErrorCorrection.MEDIUM, mask)
                assertTrue(finderDecoys(symbol.modules(), symbol.size).isNotEmpty(), "$code, mask $mask")
            }
            val earlier = QRCode.encode(code, QRErrorCorrection.MEDIUM, earlierMask)
            assertTrue(finderDecoys(earlier.modules(), earlier.size).any { it.matchesFinderSize }, "$code, mask $earlierMask")

            val chosen = QRCode.encode(code)
            val decoys = finderDecoys(chosen.modules(), chosen.size)
            assertTrue(decoys.none { it.matchesFinderSize || it.linesUpWithFinder }, "$code, mask ${chosen.mask}: $decoys")
        }
    }

    @Test
    fun formatBitsMatchTheStandardForEachLevel() {
        assertEquals(0b111011111000100, formatBits(QRErrorCorrection.LOW, 0))
        assertEquals(0b110011000101111, formatBits(QRErrorCorrection.LOW, 4))
        assertEquals(0b101010000010010, formatBits(QRErrorCorrection.MEDIUM, 0))
        assertEquals(0b011010101011111, formatBits(QRErrorCorrection.QUARTILE, 0))
        assertEquals(0b001011010001001, formatBits(QRErrorCorrection.HIGH, 0))
        assertEquals(0b000100000111011, formatBits(QRErrorCorrection.HIGH, 7))
    }

    @Test
    fun versionBitsMatchTheStandard() {
        assertEquals(0b000111110010010100, versionBits(7))
        assertEquals(0b101000110001101001, versionBits(40))
    }

    @Test
    fun alignmentCentresMatchTheStandardTable() {
        assertContentEquals(intArrayOf(), alignmentCentres(1))
        assertContentEquals(intArrayOf(6, 18), alignmentCentres(2))
        assertContentEquals(intArrayOf(6, 22, 38), alignmentCentres(7))
        assertContentEquals(intArrayOf(6, 26, 48, 70), alignmentCentres(15))
        assertContentEquals(intArrayOf(6, 34, 60, 86, 112, 138), alignmentCentres(32))
        assertContentEquals(intArrayOf(6, 24, 50, 76, 102, 128, 154), alignmentCentres(36))
        assertContentEquals(intArrayOf(6, 30, 58, 86, 114, 142, 170), alignmentCentres(40))
    }

    @Test
    fun templatesLeaveTheStandardNumberOfCodewords() {
        val expected = mapOf(1 to 26, 2 to 44, 6 to 172, 7 to 196, 10 to 346, 40 to 3706)

        for ((version, codewords) in expected) {
            assertEquals(codewords, QRTemplate(version).totalCodewords, "version $version")
        }
    }

    @Test
    fun encoderPicksTheSmallestVersionThatHoldsTheText() {
        assertEquals(1, QRCode.encode("HELLO WORLD").version)
        assertEquals(21, QRCode.encode("HELLO WORLD").size)
        assertEquals(2, QRCode.encode("hello world, in lower case").version)

        val longestPairingCode = "GARDAVO:1:W:255.255.255.255:65535:" + "A".repeat(66) + ":" + "B".repeat(32)
        assertEquals(6, QRCode.encode(longestPairingCode).version)
        assertEquals(40, QRCode.encode("x".repeat(2331)).version)
    }

    @Test
    fun textBeyondVersionFortyIsRefused() {
        assertFailsWith<IllegalArgumentException> { QRCode.encode("x".repeat(2332)) }
    }

    @Test
    fun finderPatternsSitInThreeCornersWithALightSeparator() {
        val code = QRCode.encode("GARDAVO")
        val last = code.size - 1

        for ((x, y) in listOf(0 to 0, last to 0, 0 to last)) {
            assertTrue(code.isDark(x, y))
        }
        assertFalse(code.isDark(last, last))
        assertTrue(code.isDark(3, 3))
        assertFalse(code.isDark(7, 0))
        assertFalse(code.isDark(0, 7))
        assertTrue(code.isDark(8, code.size - 8))
    }

    private fun QRCode.modules(): BooleanArray = BooleanArray(size * size) { isDark(it % size, it / size) }

    private fun drawFinder(
        modules: BooleanArray,
        size: Int,
        centreX: Int,
        centreY: Int,
    ) = drawRings(modules, size, left = centreX - 3, top = centreY - 3, side = 7)

    // A dark ring, a light ring, and a dark centre filling the rest of a square.
    private fun drawRings(
        modules: BooleanArray,
        size: Int,
        left: Int,
        top: Int,
        side: Int,
    ) {
        for (y in top until top + side) {
            for (x in left until left + side) {
                modules[y * size + x] = minOf(x - left, left + side - 1 - x, y - top, top + side - 1 - y) != 1
            }
        }
    }
}
