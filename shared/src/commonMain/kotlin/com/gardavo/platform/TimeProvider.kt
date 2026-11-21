package com.gardavo.platform

import kotlin.time.Clock
import kotlin.time.ExperimentalTime

fun interface TimeProvider {
    /** Returns the current wall-clock time in epoch milliseconds. */
    fun nowMillis(): Long
}

object SystemTimeProvider : TimeProvider {
    @OptIn(ExperimentalTime::class)
    override fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()
}
