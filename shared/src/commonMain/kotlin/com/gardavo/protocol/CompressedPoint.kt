package com.gardavo.protocol

// One prefix byte for y parity, followed by the 32-byte x coordinate.
internal const val COMPRESSED_POINT_BYTES: Int = 33

private const val EVEN_POINT_PREFIX: Byte = 2
private const val ODD_POINT_PREFIX: Byte = 3

internal fun isCompressedPoint(bytes: ByteArray): Boolean =
    (bytes.size == COMPRESSED_POINT_BYTES) && (bytes[0] == EVEN_POINT_PREFIX || bytes[0] == ODD_POINT_PREFIX)
