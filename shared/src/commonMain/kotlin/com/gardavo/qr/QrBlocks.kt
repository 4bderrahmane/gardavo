package com.gardavo.qr

// The block structure of each version and level, as tabulated in the QR code standard. Each table lists
// versions 1 to 20 on its first row and 21 to 40 on its second.

private val ECC_CODEWORDS_PER_BLOCK_LOW =
    blockTable(
        "7 10 15 20 26 18 20 24 30 18 20 24 26 30 22 24 28 30 28 28",
        "28 28 30 30 26 28 30 30 30 30 30 30 30 30 30 30 30 30 30 30",
    )
private val ECC_CODEWORDS_PER_BLOCK_MEDIUM =
    blockTable(
        "10 16 26 18 24 16 18 22 22 26 30 22 22 24 24 28 28 26 26 26",
        "26 28 28 28 28 28 28 28 28 28 28 28 28 28 28 28 28 28 28 28",
    )
private val ECC_CODEWORDS_PER_BLOCK_QUARTILE =
    blockTable(
        "13 22 18 26 18 24 18 22 20 24 28 26 24 20 30 24 28 28 26 30",
        "28 30 30 30 30 28 30 30 30 30 30 30 30 30 30 30 30 30 30 30",
    )
private val ECC_CODEWORDS_PER_BLOCK_HIGH =
    blockTable(
        "17 28 22 16 22 28 26 26 24 28 24 28 22 24 24 30 28 28 26 28",
        "30 24 30 30 30 30 30 30 30 30 30 30 30 30 30 30 30 30 30 30",
    )

private val BLOCK_COUNT_LOW =
    blockTable(
        "1 1 1 1 1 2 2 2 2 4 4 4 4 4 6 6 6 6 7 8",
        "8 9 9 10 12 12 12 13 14 15 16 17 18 19 19 20 21 22 24 25",
    )
private val BLOCK_COUNT_MEDIUM =
    blockTable(
        "1 1 1 2 2 4 4 4 5 5 5 8 9 9 10 10 11 13 14 16",
        "17 17 18 20 21 23 25 26 28 29 31 33 35 37 38 40 43 45 47 49",
    )
private val BLOCK_COUNT_QUARTILE =
    blockTable(
        "1 1 2 2 4 4 6 6 8 8 8 10 12 16 12 17 16 18 21 20",
        "23 23 25 27 29 34 34 35 38 40 43 45 48 51 53 56 59 62 65 68",
    )
private val BLOCK_COUNT_HIGH =
    blockTable(
        "1 1 2 4 4 4 5 6 8 8 11 11 16 16 18 16 19 21 25 25",
        "25 34 30 32 35 37 40 42 45 48 51 54 57 60 63 66 70 74 77 81",
    )

private fun blockTable(vararg rows: String): IntArray =
    rows
        .flatMap { it.split(' ') }
        .map(String::toInt)
        .toIntArray()
        .also { require(it.size == QrCode.MAX_VERSION) }

internal fun eccCodewordsPerBlock(
    version: Int,
    level: QrErrorCorrection,
): Int =
    when (level) {
        QrErrorCorrection.LOW -> ECC_CODEWORDS_PER_BLOCK_LOW
        QrErrorCorrection.MEDIUM -> ECC_CODEWORDS_PER_BLOCK_MEDIUM
        QrErrorCorrection.QUARTILE -> ECC_CODEWORDS_PER_BLOCK_QUARTILE
        QrErrorCorrection.HIGH -> ECC_CODEWORDS_PER_BLOCK_HIGH
    }[version - 1]

internal fun blockCount(
    version: Int,
    level: QrErrorCorrection,
): Int =
    when (level) {
        QrErrorCorrection.LOW -> BLOCK_COUNT_LOW
        QrErrorCorrection.MEDIUM -> BLOCK_COUNT_MEDIUM
        QrErrorCorrection.QUARTILE -> BLOCK_COUNT_QUARTILE
        QrErrorCorrection.HIGH -> BLOCK_COUNT_HIGH
    }[version - 1]

internal fun dataCodewordCount(
    totalCodewords: Int,
    version: Int,
    level: QrErrorCorrection,
): Int = totalCodewords - eccCodewordsPerBlock(version, level) * blockCount(version, level)

/**
 * Splits [data] into the version's blocks, the later blocks one codeword longer when the total does not
 * divide evenly, appends each block's error correction, and interleaves the blocks codeword by codeword.
 */
internal fun addErrorCorrection(
    data: IntArray,
    totalCodewords: Int,
    version: Int,
    level: QrErrorCorrection,
): IntArray {
    require(data.size == dataCodewordCount(totalCodewords, version, level)) { "The data does not fill the version." }
    val blocks = blockCount(version, level)
    val eccLength = eccCodewordsPerBlock(version, level)
    val shortBlocks = blocks - totalCodewords % blocks
    val shortDataLength = totalCodewords / blocks - eccLength
    val generator = reedSolomonGenerator(eccLength)

    var offset = 0
    val dataBlocks =
        List(blocks) { block ->
            val length = shortDataLength + if (block < shortBlocks) 0 else 1
            data.copyOfRange(offset, offset + length).also { offset += length }
        }
    val eccBlocks = dataBlocks.map { reedSolomonRemainder(it, generator) }

    val interleaved = IntArray(totalCodewords)
    var index = 0
    for (position in 0..shortDataLength) {
        for (block in dataBlocks) {
            if (position < block.size) interleaved[index++] = block[position]
        }
    }
    for (position in 0 until eccLength) {
        for (block in eccBlocks) interleaved[index++] = block[position]
    }
    return interleaved
}
