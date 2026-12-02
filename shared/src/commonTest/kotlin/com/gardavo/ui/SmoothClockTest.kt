package com.gardavo.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class SmoothClockTest {
    @Test
    fun smoothTimeFollowsTheFrameClockBetweenTicks() {
        val clock = SmoothClock()

        assertEquals(10_000L, clock.timeAt(frameMillis = 500L, tickMillis = 10_000L))
        assertEquals(10_016L, clock.timeAt(frameMillis = 516L, tickMillis = 10_000L))
        assertEquals(10_150L, clock.timeAt(frameMillis = 650L, tickMillis = 10_000L))
    }

    @Test
    fun aTickReadLongBeforeItsFrameDoesNotPullSmoothTimeBack() {
        val clock = SmoothClock()
        clock.timeAt(frameMillis = 500L, tickMillis = 10_000L)

        assertEquals(10_212L, clock.timeAt(frameMillis = 712L, tickMillis = 10_200L))
    }

    @Test
    fun aTickReadCloserToItsFrameMovesSmoothTimeForward() {
        val clock = SmoothClock()
        clock.timeAt(frameMillis = 500L, tickMillis = 10_000L)

        assertEquals(10_205L, clock.timeAt(frameMillis = 700L, tickMillis = 10_205L))
    }

    @Test
    fun aChangeOfTheSystemTimeResetsSmoothTime() {
        val clock = SmoothClock()
        clock.timeAt(frameMillis = 500L, tickMillis = 10_000L)

        assertEquals(4_000L, clock.timeAt(frameMillis = 516L, tickMillis = 4_000L))
        assertEquals(60_000L, clock.timeAt(frameMillis = 532L, tickMillis = 60_000L))
    }
}
