package com.gardavo.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class HeartbeatTraceTest {
    @Test
    fun aHeartbeatStartsAtThePenWhenItArrives() {
        assertStarts(listOf(PEN_X), starts(listOf(10_000L), nowMillis = 10_000L))
    }

    @Test
    fun heartbeatsAreSpacedByTheTimeBetweenThem() {
        assertStarts(listOf(200f, 400f, 600f), starts(listOf(10_000L, 12_000L, 14_000L), nowMillis = 14_000L))
    }

    @Test
    fun aHeartbeatReachesTheLeftEdgeWhenTheLinkLossWindowRunsOut() {
        assertStarts(listOf(0f), starts(listOf(10_000L), nowMillis = 10_000L + WINDOW_MILLIS))
    }

    @Test
    fun aHeartbeatThePaperHasRunPastIsNotDrawn() {
        assertStarts(listOf(PEN_X), starts(listOf(0L, 10_000L), nowMillis = 10_000L))
    }

    @Test
    fun aHeartbeatStampedAfterNowWaitsForThePen() {
        assertTrue(starts(listOf(10_050L), nowMillis = 10_000L).isEmpty())
    }

    @Test
    fun aHeartbeatThatStartsInsideThePreviousOneIsLeftOutSoTheTraceNeverRunsBackwards() {
        assertStarts(listOf(590f), starts(listOf(13_900L, 14_000L), nowMillis = 14_000L))
    }

    @Test
    fun thePenRidesTheBeatItIsWritingAndRestsOnTheBaselineBetweenBeats() {
        assertEquals(1f, penHeight(listOf(PEN_X - R_WAVE * BEAT_WIDTH), PEN_X, BEAT_WIDTH), TOLERANCE)
        assertEquals(0f, penHeight(listOf(PEN_X - BEAT_WIDTH - 5f), PEN_X, BEAT_WIDTH))
        assertEquals(0f, penHeight(emptyList(), PEN_X, BEAT_WIDTH))
    }

    @Test
    fun aBeatRisesToItsRWaveDipsBelowTheBaselineAndEndsFlat() {
        assertEquals(1f, beatHeightAt(R_WAVE), TOLERANCE)
        assertEquals(0.46f, beatHeightAt(0.37f), TOLERANCE)
        assertTrue(beatHeightAt(0.46f) < 0f)
        assertEquals(0f, beatHeightAt(0f))
        assertEquals(0f, beatHeightAt(1f))
    }

    @Test
    fun aNewHeartbeatJoinsTheLogAndARepeatedOneDoesNot() {
        val log = listOf(10_000L).plusHeartbeat(12_000L, keepMillis = WINDOW_MILLIS)

        assertEquals(listOf(10_000L, 12_000L), log)
        assertSame(log, log.plusHeartbeat(12_000L, keepMillis = WINDOW_MILLIS))
    }

    @Test
    fun heartbeatsOlderThanTheWindowLeaveTheLog() {
        val log = listOf(2_000L, 6_000L, 8_000L).plusHeartbeat(10_000L, keepMillis = WINDOW_MILLIS)

        assertEquals(listOf(6_000L, 8_000L, 10_000L), log)
    }

    @Test
    fun aHeartbeatEarlierThanTheLastStartsTheLogOver() {
        assertEquals(listOf(5_000L), listOf(10_000L, 12_000L).plusHeartbeat(5_000L, keepMillis = WINDOW_MILLIS))
    }

    private fun starts(beats: List<Long>, nowMillis: Long): List<Float> = beatStarts(
        beats = beats,
        nowMillis = nowMillis,
        windowMillis = WINDOW_MILLIS,
        penX = PEN_X,
        beatWidth = BEAT_WIDTH,
    )

    private fun assertStarts(expected: List<Float>, actual: List<Float>) {
        assertEquals(expected.size, actual.size, "starts: $actual")
        expected.zip(actual).forEach { (want, got) -> assertEquals(want, got, TOLERANCE, "starts: $actual") }
    }

    private companion object {
        const val WINDOW_MILLIS = 6_000L
        const val PEN_X = 600f
        const val BEAT_WIDTH = 30f
        const val R_WAVE = 0.4f
        const val TOLERANCE = 0.001f
    }
}
