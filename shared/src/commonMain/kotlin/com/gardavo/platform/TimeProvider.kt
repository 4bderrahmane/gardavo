package com.gardavo.platform

import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** Wall-clock time source for reducer deadlines. */
fun interface TimeProvider {
    /** Returns the current wall-clock time in epoch milliseconds. */
    fun nowMillis(): Long
}

/** System wall clock used outside tests. */
object SystemTimeProvider : TimeProvider {
    /** Milliseconds since the Unix epoch. */
    @OptIn(ExperimentalTime::class)
    override fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()
}
