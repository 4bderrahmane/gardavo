package com.gardavo.qr

/** How much of a symbol can be damaged or hidden and still be read. */
enum class QrErrorCorrection(
    internal val formatBits: Int,
) {
    LOW(0b01),
    MEDIUM(0b00),
    QUARTILE(0b11),
    HIGH(0b10),
}

/**
 * A QR code symbol as a square of dark and light modules. The encoder picks the smallest version that holds
 * the text, alphanumeric mode when every character allows it and byte mode otherwise, and the mask that is
 * easiest to find: one without finder decoys when there is one, and otherwise one whose decoys look least like a
 * real finder (see [FinderDecoy]).
 */
class QrCode private constructor(
    val version: Int,
    val errorCorrection: QrErrorCorrection,
    val mask: Int,
    private val modules: BooleanArray,
) {
    /** Modules on each side, without the quiet zone. */
    val size: Int = sizeOf(version)

    fun isDark(
        x: Int,
        y: Int,
    ): Boolean = modules[y * size + x]

    companion object {
        const val MIN_VERSION: Int = 1

        const val MAX_VERSION: Int = 40

        /** Light modules a reader needs on every side of the symbol. */
        const val QUIET_ZONE_MODULES: Int = 4

        private const val MASK_COUNT = 8

        fun encode(
            text: String,
            errorCorrection: QrErrorCorrection = QrErrorCorrection.MEDIUM,
        ): QrCode = encode(text, errorCorrection, mask = null)

        /** Uses [mask] instead of choosing one, so tests can check that every mask reads back. */
        internal fun encode(
            text: String,
            errorCorrection: QrErrorCorrection,
            mask: Int?,
        ): QrCode {
            require(mask == null || mask in 0 until MASK_COUNT) { "A mask is 0 to ${MASK_COUNT - 1}." }
            val segment = QrSegment.of(text)
            for (version in MIN_VERSION..MAX_VERSION) {
                val template = QrTemplate(version)
                val capacity = dataCodewordCount(template.totalCodewords, version, errorCorrection)
                if (segment.fits(version, capacity)) {
                    return build(segment, template, errorCorrection, capacity, mask)
                }
            }
            throw IllegalArgumentException("The text is too long for a QR code.")
        }

        private fun build(
            segment: QrSegment,
            template: QrTemplate,
            errorCorrection: QrErrorCorrection,
            capacity: Int,
            requestedMask: Int?,
        ): QrCode {
            val data = segment.toDataCodewords(template.version, capacity)
            val codewords = addErrorCorrection(data, template.totalCodewords, template.version, errorCorrection)
            val placed = template.placeCodewords(codewords)
            val masks = requestedMask?.let { listOf(it) } ?: (0 until MASK_COUNT).toList()
            val chosen =
                masks
                    .map { mask -> MaskedSymbol(mask, template.applyMask(placed, mask, errorCorrection), template.size) }
                    .minWith(EASIEST_TO_FIND)
            return QrCode(template.version, errorCorrection, chosen.mask, chosen.modules)
        }

        // A decoy can stop a reader finding the symbol at all, so decoys come before the standard's penalty, and
        // the two kinds that misled ZXing in rendered images come before the rest. See FinderDecoy.
        private val EASIEST_TO_FIND: Comparator<MaskedSymbol> =
            compareBy(
                { symbol -> symbol.decoys.count { it.matchesFinderSize } },
                { symbol -> symbol.decoys.count { it.linesUpWithFinder } },
                { symbol -> symbol.decoys.size },
                { symbol -> symbol.penalty },
            )
    }
}

private class MaskedSymbol(
    val mask: Int,
    val modules: BooleanArray,
    size: Int,
) {
    val decoys: Set<FinderDecoy> by lazy { finderDecoys(modules, size) }

    val penalty: Int by lazy { maskPenalty(modules, size) }
}
