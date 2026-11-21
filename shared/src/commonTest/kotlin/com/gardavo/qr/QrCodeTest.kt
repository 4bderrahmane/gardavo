package com.gardavo.qr

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QrCodeTest {
    @Test
    fun helloWorldAtVersionOneMediumGivesTheWorkedExampleCodewords() {
        val data = QrSegment.of("HELLO WORLD").toDataCodewords(version = 1, capacityCodewords = 16)
        val errorCorrection = reedSolomonRemainder(data, reedSolomonGenerator(10))

        assertContentEquals(intArrayOf(32, 91, 11, 120, 209, 114, 220, 77, 67, 64, 236, 17, 236, 17, 236, 17), data)
        assertContentEquals(intArrayOf(196, 35, 39, 119, 235, 215, 231, 226, 93, 23), errorCorrection)
        assertEquals(16, dataCodewordCount(26, 1, QrErrorCorrection.MEDIUM))
    }

    @Test
    fun nonAsciiTextDeclaresUtf8BeforeItsBytes() {
        val data = QrSegment.of("é").toDataCodewords(version = 1, capacityCodewords = 16)

        // ECI 0111 and assignment 26, byte mode 0100, count 2, then the UTF-8 bytes C3 A9.
        assertContentEquals(intArrayOf(0x71, 0xA4, 0x02, 0xC3, 0xA9, 0x00), data.copyOf(6))
    }

    @Test
    fun asciiByteTextNeedsNoEciHeader() {
        val data = QrSegment.of("hello").toDataCodewords(version = 1, capacityCodewords = 16)

        assertEquals(0b0100, data[0] shr 4)
    }

    @Test
    fun formatBitsMatchTheStandardForEachLevel() {
        assertEquals(0b111011111000100, formatBits(QrErrorCorrection.LOW, 0))
        assertEquals(0b110011000101111, formatBits(QrErrorCorrection.LOW, 4))
        assertEquals(0b101010000010010, formatBits(QrErrorCorrection.MEDIUM, 0))
        assertEquals(0b011010101011111, formatBits(QrErrorCorrection.QUARTILE, 0))
        assertEquals(0b001011010001001, formatBits(QrErrorCorrection.HIGH, 0))
        assertEquals(0b000100000111011, formatBits(QrErrorCorrection.HIGH, 7))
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
            assertEquals(codewords, QrTemplate(version).totalCodewords, "version $version")
        }
    }

    @Test
    fun encoderPicksTheSmallestVersionThatHoldsTheText() {
        assertEquals(1, QrCode.encode("HELLO WORLD").version)
        assertEquals(21, QrCode.encode("HELLO WORLD").size)
        assertEquals(2, QrCode.encode("hello world, in lower case").version)

        val longestPairingCode = "GARDAVO:1:W:255.255.255.255:65535:" + "A".repeat(66) + ":" + "B".repeat(32)
        assertEquals(6, QrCode.encode(longestPairingCode).version)
        assertEquals(40, QrCode.encode("x".repeat(2331)).version)
    }

    @Test
    fun textBeyondVersionFortyIsRefused() {
        assertFailsWith<IllegalArgumentException> { QrCode.encode("x".repeat(2332)) }
    }

    @Test
    fun finderPatternsSitInThreeCornersWithALightSeparator() {
        val code = QrCode.encode("GARDAVO")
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
}
