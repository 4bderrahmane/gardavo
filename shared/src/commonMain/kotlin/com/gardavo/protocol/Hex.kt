package com.gardavo.protocol

internal fun hexOrNull(
    hex: String,
    sizeBytes: Int,
): ByteArray? = if (hex.length != sizeBytes * 2) null else runCatching { hex.hexToByteArray() }.getOrNull()
