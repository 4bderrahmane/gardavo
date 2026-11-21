package com.gardavo.qr

import kotlin.math.abs
import kotlin.math.max

private const val VERTICAL_TIMING_COLUMN = 6
private const val FIRST_VERSION_WITH_VERSION_BITS = 7
private const val FORMAT_GENERATOR = 0b10100110111
private const val FORMAT_XOR_MASK = 0b101010000010010
private const val VERSION_GENERATOR = 0b1111100100101
private const val VERSION_BIT_COUNT = 18

internal fun sizeOf(version: Int): Int = version * 4 + 17

/**
 * The centres of the alignment patterns along each axis. They start at 6, end 7 modules from the far edge,
 * and are spaced evenly in between by the span divided by the gaps, rounded up to an even number. The
 * standard sets version 32 at 26 instead.
 */
internal fun alignmentCentres(version: Int): IntArray {
    if (version == 1) return IntArray(0)
    val count = version / 7 + 2
    val last = sizeOf(version) - 7
    val gaps = count - 1
    val evenDivision = ((last - 6 + gaps - 1) / gaps + 1) / 2 * 2
    val step = if (version == 32) 26 else evenDivision
    return IntArray(count) { index -> if (index == 0) 6 else last - (gaps - index) * step }
}

/** Appends the remainder of [data] divided by [generator], both read as polynomials over GF(2). */
internal fun bchCode(
    data: Int,
    generator: Int,
): Int {
    val degree = Int.SIZE_BITS - 1 - generator.countLeadingZeroBits()
    var remainder = data shl degree
    while (true) {
        val top = Int.SIZE_BITS - 1 - remainder.countLeadingZeroBits()
        if (top < degree) break
        remainder = remainder xor (generator shl (top - degree))
    }
    return (data shl degree) or remainder
}

/** The 15 format bits that name the error correction level and the mask. */
internal fun formatBits(
    level: QrErrorCorrection,
    mask: Int,
): Int = bchCode((level.formatBits shl 3) or mask, FORMAT_GENERATOR) xor FORMAT_XOR_MASK

/** The 18 version bits that versions 7 and above carry twice. */
internal fun versionBits(version: Int): Int = bchCode(version, VERSION_GENERATOR)

internal fun maskInverts(
    mask: Int,
    x: Int,
    y: Int,
): Boolean =
    when (mask) {
        0 -> (y + x) % 2 == 0
        1 -> y % 2 == 0
        2 -> x % 3 == 0
        3 -> (y + x) % 3 == 0
        4 -> (y / 2 + x / 3) % 2 == 0
        5 -> (y * x) % 2 + (y * x) % 3 == 0
        6 -> ((y * x) % 2 + (y * x) % 3) % 2 == 0
        7 -> ((y + x) % 2 + (y * x) % 3) % 2 == 0
        else -> throw IllegalArgumentException("A mask is 0 to 7.")
    }

/**
 * The fixed parts of one version: the finder, timing and alignment patterns, the areas kept for the format
 * bits, the dark module, and the version bits. Every other module carries data.
 */
internal class QrTemplate(
    val version: Int,
) {
    val size: Int = sizeOf(version)

    private val reserved = BooleanArray(size * size)
    private val dark = BooleanArray(size * size)

    init {
        require(version in QrCode.MIN_VERSION..QrCode.MAX_VERSION) { "QR code versions run from 1 to 40." }
        drawTimingPatterns()
        drawFinderPattern(3, 3)
        drawFinderPattern(size - 4, 3)
        drawFinderPattern(3, size - 4)
        drawAlignmentPatterns()
        forEachFormatModule { _, x, y -> set(x, y, false) }
        set(8, size - 8, true)
        if (version >= FIRST_VERSION_WITH_VERSION_BITS) drawVersionBits()
    }

    /** Modules left for codewords. Any that remain after the last whole codeword stay light. */
    val totalCodewords: Int = reserved.count { !it } / Byte.SIZE_BITS

    /** Lays out [codewords] in the two-column zigzag that starts at the bottom-right corner. */
    fun placeCodewords(codewords: IntArray): BooleanArray {
        val modules = dark.copyOf()
        val bitCount = codewords.size * Byte.SIZE_BITS
        var bitIndex = 0
        var upward = true
        var right = size - 1
        while (right > 0) {
            if (right == VERTICAL_TIMING_COLUMN) right--
            for (step in 0 until size) {
                val y = if (upward) size - 1 - step else step
                for (x in right downTo right - 1) {
                    val index = y * size + x
                    if (reserved[index]) continue
                    modules[index] = bitIndex < bitCount && codewords[bitIndex / 8] shr (7 - bitIndex % 8) and 1 == 1
                    bitIndex++
                }
            }
            upward = !upward
            right -= 2
        }
        return modules
    }

    /** Inverts the data modules that [mask] selects and writes the format bits that name it. */
    fun applyMask(
        placed: BooleanArray,
        mask: Int,
        level: QrErrorCorrection,
    ): BooleanArray {
        val modules = placed.copyOf()
        for (y in 0 until size) {
            for (x in 0 until size) {
                val index = y * size + x
                if (!reserved[index] && maskInverts(mask, x, y)) modules[index] = !modules[index]
            }
        }
        val bits = formatBits(level, mask)
        forEachFormatModule { bit, x, y -> modules[y * size + x] = (bits ushr bit) and 1 == 1 }
        return modules
    }

    private fun drawTimingPatterns() {
        for (index in 0 until size) {
            set(VERTICAL_TIMING_COLUMN, index, index % 2 == 0)
            set(index, VERTICAL_TIMING_COLUMN, index % 2 == 0)
        }
    }

    // The 7×7 finder and the light separator around it.
    private fun drawFinderPattern(
        centreX: Int,
        centreY: Int,
    ) = drawRings(centreX, centreY, radius = 4) { ring -> ring != 2 && ring != 4 }

    private fun drawAlignmentPatterns() {
        val centres = alignmentCentres(version)
        val last = centres.lastIndex
        for (row in centres.indices) {
            for (column in centres.indices) {
                val overlapsFinder = (row == 0 && column == 0) || (row == 0 && column == last) || (row == last && column == 0)
                if (!overlapsFinder) {
                    drawRings(centres[column], centres[row], radius = 2) { ring -> ring != 1 }
                }
            }
        }
    }

    private fun drawRings(
        centreX: Int,
        centreY: Int,
        radius: Int,
        isDarkRing: (Int) -> Boolean,
    ) {
        for (dy in -radius..radius) {
            for (dx in -radius..radius) {
                val x = centreX + dx
                val y = centreY + dy
                if (x in 0 until size && y in 0 until size) set(x, y, isDarkRing(max(abs(dx), abs(dy))))
            }
        }
    }

    // Top right holds bits 0 to 17 in rows 0 to 5; bottom left holds the same bits transposed.
    private fun drawVersionBits() {
        val bits = versionBits(version)
        for (bit in 0 until VERSION_BIT_COUNT) {
            val isDark = (bits ushr bit) and 1 == 1
            val across = size - 11 + bit % 3
            val down = bit / 3
            set(across, down, isDark)
            set(down, across, isDark)
        }
    }

    /**
     * Visits both copies of the format bits. Beside the top-left finder, bits 0 to 7 run down column 8 and
     * bits 8 to 14 run left along row 8, each skipping the timing pattern. The second copy puts bits 0 to 7
     * along row 8 from the right edge and bits 8 to 14 down column 8 to the bottom edge.
     */
    private inline fun forEachFormatModule(visit: (bit: Int, x: Int, y: Int) -> Unit) {
        for (bit in 0..5) visit(bit, 8, bit)
        visit(6, 8, 7)
        visit(7, 8, 8)
        visit(8, 7, 8)
        for (bit in 9..14) visit(bit, 14 - bit, 8)
        for (bit in 0..7) visit(bit, size - 1 - bit, 8)
        for (bit in 8..14) visit(bit, 8, size - 15 + bit)
    }

    private fun set(
        x: Int,
        y: Int,
        isDark: Boolean,
    ) {
        val index = y * size + x
        reserved[index] = true
        dark[index] = isDark
    }
}
