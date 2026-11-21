package com.gardavo.qr

private const val MODE_INDICATOR_BITS = 4
private const val ECI_INDICATOR = 0b0111
private const val ECI_ASSIGNMENT_BITS = 8
private const val UTF8_ECI_ASSIGNMENT = 26
private const val MAX_ASCII = 0x7F
private const val TERMINATOR_BITS = 4
private const val ALPHANUMERIC_PAIR_BITS = 11
private const val ALPHANUMERIC_SINGLE_BITS = 6
private val PAD_CODEWORDS = intArrayOf(0xEC, 0x11)

/** The 45 characters of alphanumeric mode, in the order of their values. */
internal const val ALPHANUMERIC_CHARACTERS: String = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"

internal enum class QrMode(
    val indicator: Int,
    private val countBitsBySizeClass: IntArray,
) {
    ALPHANUMERIC(0b0010, intArrayOf(9, 11, 13)),
    BYTE(0b0100, intArrayOf(8, 16, 16)),
    ;

    /** The character count field widens at versions 10 and 27. */
    fun countBits(version: Int): Int =
        countBitsBySizeClass[
            when {
                version <= 9 -> 0
                version <= 26 -> 1
                else -> 2
            },
        ]
}

/**
 * The text in one mode, before the header that depends on the version. Byte mode text with characters beyond
 * ASCII starts with an ECI header naming UTF-8, because without one readers may assume ISO-8859-1, the
 * standard's default, and show garbled text. ASCII reads the same either way, so it needs no header.
 */
internal class QrSegment private constructor(
    val mode: QrMode,
    val characterCount: Int,
    val data: BitBuffer,
    val declaresUtf8: Boolean = false,
) {
    private val eciBits: Int
        get() = if (declaresUtf8) MODE_INDICATOR_BITS + ECI_ASSIGNMENT_BITS else 0

    fun fits(
        version: Int,
        capacityCodewords: Int,
    ): Boolean {
        val countBits = mode.countBits(version)
        return characterCount < (1 shl countBits) &&
            eciBits + MODE_INDICATOR_BITS + countBits + data.size <= capacityCodewords * Byte.SIZE_BITS
    }

    /** The header, the data, a terminator and padding, filling exactly [capacityCodewords]. */
    fun toDataCodewords(
        version: Int,
        capacityCodewords: Int,
    ): IntArray {
        val capacityBits = capacityCodewords * Byte.SIZE_BITS
        val bits = BitBuffer()
        if (declaresUtf8) {
            bits.append(ECI_INDICATOR, MODE_INDICATOR_BITS)
            bits.append(UTF8_ECI_ASSIGNMENT, ECI_ASSIGNMENT_BITS)
        }
        bits.append(mode.indicator, MODE_INDICATOR_BITS)
        bits.append(characterCount, mode.countBits(version))
        bits.append(data)
        bits.append(0, minOf(TERMINATOR_BITS, capacityBits - bits.size))
        bits.append(0, (Byte.SIZE_BITS - bits.size % Byte.SIZE_BITS) % Byte.SIZE_BITS)
        var padIndex = 0
        while (bits.size < capacityBits) {
            bits.append(PAD_CODEWORDS[padIndex % PAD_CODEWORDS.size], Byte.SIZE_BITS)
            padIndex++
        }
        return bits.toCodewords()
    }

    companion object {
        fun of(text: String): QrSegment =
            if (text.all { it in ALPHANUMERIC_CHARACTERS }) {
                alphanumeric(text)
            } else {
                bytes(text.encodeToByteArray(), declaresUtf8 = text.any { it.code > MAX_ASCII })
            }

        private fun alphanumeric(text: String): QrSegment {
            val data = BitBuffer()
            for (pair in text.chunked(2)) {
                val first = ALPHANUMERIC_CHARACTERS.indexOf(pair[0])
                if (pair.length == 2) {
                    data.append(first * ALPHANUMERIC_CHARACTERS.length + ALPHANUMERIC_CHARACTERS.indexOf(pair[1]), ALPHANUMERIC_PAIR_BITS)
                } else {
                    data.append(first, ALPHANUMERIC_SINGLE_BITS)
                }
            }
            return QrSegment(QrMode.ALPHANUMERIC, text.length, data)
        }

        private fun bytes(
            bytes: ByteArray,
            declaresUtf8: Boolean,
        ): QrSegment {
            val data = BitBuffer()
            for (byte in bytes) data.append(byte.toInt() and 0xFF, Byte.SIZE_BITS)
            return QrSegment(QrMode.BYTE, bytes.size, data, declaresUtf8)
        }
    }
}

internal class BitBuffer {
    private var bits = BooleanArray(INITIAL_CAPACITY)

    var size: Int = 0
        private set

    operator fun get(index: Int): Boolean {
        require(index in 0 until size) { "Bit $index is outside the buffer." }
        return bits[index]
    }

    /** Appends the low [length] bits of [value], most significant first. */
    fun append(
        value: Int,
        length: Int,
    ) {
        require(length in 0..MAX_APPEND_BITS && value ushr length == 0) { "The value does not fit in $length bits." }
        for (shift in length - 1 downTo 0) add((value ushr shift) and 1 == 1)
    }

    fun append(other: BitBuffer) {
        for (index in 0 until other.size) add(other.bits[index])
    }

    /** Packs whole bytes, most significant bit first. */
    fun toCodewords(): IntArray {
        require(size % Byte.SIZE_BITS == 0) { "The buffer does not end on a byte boundary." }
        return IntArray(size / Byte.SIZE_BITS) { byte ->
            (0 until Byte.SIZE_BITS).fold(0) { value, bit ->
                (value shl 1) or if (bits[byte * Byte.SIZE_BITS + bit]) 1 else 0
            }
        }
    }

    private fun add(bit: Boolean) {
        if (size == bits.size) bits = bits.copyOf(size * 2)
        bits[size++] = bit
    }

    private companion object {
        const val INITIAL_CAPACITY = 256
        const val MAX_APPEND_BITS = 30
    }
}
