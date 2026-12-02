package com.gardavo.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CountdownDialTest {
    @Test
    fun theDialIsFullAtTheStartAndEmptyAtTheDeadline() {
        assertEquals(1f, dialTimeLeft(remainingMillis = 10_000L, totalMillis = 10_000L))
        assertEquals(0.73f, dialTimeLeft(remainingMillis = 7_300L, totalMillis = 10_000L), TOLERANCE)
        assertEquals(0f, dialTimeLeft(remainingMillis = 0L, totalMillis = 10_000L))
    }

    @Test
    fun timeLeftStaysOnTheDialWhenTheClockOvershootsEitherEnd() {
        assertEquals(0f, dialTimeLeft(remainingMillis = -500L, totalMillis = 10_000L))
        assertEquals(1f, dialTimeLeft(remainingMillis = 12_000L, totalMillis = 10_000L))
        assertEquals(0f, dialTimeLeft(remainingMillis = 1_000L, totalMillis = 0L))
    }

    @Test
    fun theHandSweepsClockwiseFromTheTopBackToTheTop() {
        assertEquals(-90f, handAngleDegrees(timeLeft = 1f), TOLERANCE)
        assertEquals(0f, handAngleDegrees(timeLeft = 0.75f), TOLERANCE)
        assertEquals(90f, handAngleDegrees(timeLeft = 0.5f), TOLERANCE)
        assertEquals(270f, handAngleDegrees(timeLeft = 0f), TOLERANCE)
    }

    @Test
    fun theDialHasOneTickPerSecondAndAtLeastOne() {
        assertEquals(10, dialTickCount(10_000L))
        assertEquals(3, dialTickCount(3_000L))
        assertEquals(3, dialTickCount(2_500L))
        assertEquals(1, dialTickCount(0L))
    }

    @Test
    fun aTickFadesOnceTheHandHasPassedIt() {
        assertFalse(tickPassed(tick = 0, ticks = 10, timeLeft = 1f))
        assertTrue(tickPassed(tick = 0, ticks = 10, timeLeft = 0.99f))
        assertTrue(tickPassed(tick = 2, ticks = 10, timeLeft = 0.75f))
        assertFalse(tickPassed(tick = 3, ticks = 10, timeLeft = 0.75f))
    }

    @Test
    fun theNumberCountsWholeSecondsRoundedUpAndStopsAtZero() {
        assertEquals(8L, wholeSecondsLeft(7_300L))
        assertEquals(7L, wholeSecondsLeft(7_000L))
        assertEquals(1L, wholeSecondsLeft(1L))
        assertEquals(0L, wholeSecondsLeft(0L))
        assertEquals(0L, wholeSecondsLeft(-250L))
    }

    @Test
    fun screenReadersHearTheSecondsLeftInWords() {
        assertEquals("8 seconds left", secondsLeftLabel(8L))
        assertEquals("1 second left", secondsLeftLabel(1L))
        assertEquals("0 seconds left", secondsLeftLabel(0L))
    }

    private companion object {
        const val TOLERANCE = 0.001f
    }
}
