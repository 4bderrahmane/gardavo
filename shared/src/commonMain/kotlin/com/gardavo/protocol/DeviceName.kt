package com.gardavo.protocol

const val DEFAULT_DEVICE_NAME: String = "Gardavo device"
const val MAX_DEVICE_NAME_BYTES: Int = 48

fun normalizeDeviceName(
    raw: String,
    fallback: String = DEFAULT_DEVICE_NAME,
): String {
    val collapsed =
        buildString(raw.length) {
            var pendingSpace = false
            for (ch in raw) {
                if (ch.isWhitespace() || ch.isControlChar()) {
                    if (isNotEmpty()) pendingSpace = true
                } else {
                    if (pendingSpace) {
                        append(' ')
                        pendingSpace = false
                    }
                    append(ch)
                }
            }
        }.let { if (hasUnpairedSurrogate(it)) it.filterNot(Char::isSurrogate) else it }
    val candidate = collapsed.ifEmpty { fallback }
    return truncateUtf8(candidate, MAX_DEVICE_NAME_BYTES).trim(' ').ifEmpty { DEFAULT_DEVICE_NAME }
}

fun isValidDeviceName(name: String): Boolean {
    if (name.isEmpty() || name.first() == ' ' || name.last() == ' ') return false
    if (name.any { it.isControlChar() || (it.isWhitespace() && it != ' ') } || hasUnpairedSurrogate(name)) {
        return false
    }
    return name.encodeToByteArray().size in 1..MAX_DEVICE_NAME_BYTES
}

internal fun encodeDeviceNameHex(name: String): String {
    require(isValidDeviceName(name)) { "The pairing code's device name is not valid." }
    return name.encodeToByteArray().toHexString()
}

internal fun decodeDeviceNameHexOrNull(hex: String): String? {
    if (hex.isEmpty() || hex.length % 2 != 0 || hex.length > MAX_DEVICE_NAME_BYTES * 2) return null
    val bytes = runCatching { hex.hexToByteArray() }.getOrNull() ?: return null
    val decoded = runCatching { bytes.decodeToString(throwOnInvalidSequence = true) }.getOrNull() ?: return null
    return decoded.takeIf(::isValidDeviceName)
}

private fun truncateUtf8(
    text: String,
    maxBytes: Int,
): String {
    if (text.encodeToByteArray().size <= maxBytes) return text
    val builder = StringBuilder()
    var usedBytes = 0
    var index = 0
    while (index < text.length) {
        val step =
            if (index + 1 < text.length && text[index].isHighSurrogate() && text[index + 1].isLowSurrogate()) {
                2
            } else {
                1
            }
        val chunk = text.substring(index, index + step)
        val chunkBytes = chunk.encodeToByteArray().size
        if (usedBytes + chunkBytes > maxBytes) break
        builder.append(chunk)
        usedBytes += chunkBytes
        index += step
    }
    return builder.toString()
}

private fun hasUnpairedSurrogate(text: String): Boolean {
    var index = 0
    while (index < text.length) {
        val ch = text[index]
        if (ch.isHighSurrogate()) {
            if (index + 1 >= text.length || !text[index + 1].isLowSurrogate()) return true
            index += 2
        } else if (ch.isLowSurrogate()) {
            return true
        } else {
            index += 1
        }
    }
    return false
}

private fun Char.isControlChar(): Boolean = code < 0x20 || code in 0x7F..0x9F
