package com.gardavo.platform

import kotlin.time.Clock

fun interface TimeProvider {
    /** Returns the current wall-clock time in epoch milliseconds. */
    fun nowMillis(): Long
}

object SystemTimeProvider : TimeProvider {
    override fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()
}
