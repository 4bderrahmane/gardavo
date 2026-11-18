package com.gardavo.ui

internal fun formatRemainingSeconds(millis: Long): String {
    val tenthsTotal = (millis.coerceAtLeast(0L) + 99L) / 100L
    val wholeSeconds = tenthsTotal / 10L
    val tenths = tenthsTotal % 10L
    return "$wholeSeconds.${tenths}s"
}
