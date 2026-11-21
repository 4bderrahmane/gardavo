package com.gardavo.sensors

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MotionDetectorTest {
    @Test
    fun aPickupNeedsTwoConsecutiveValidSamplesAndResetsTheBaseline() {
        val detector = MotionDetector()
        assertFalse(detector.moved(0f, 0f, 9.8f))
        assertFalse(detector.moved(3f, 0f, 9.8f))
        assertFalse(detector.moved(0f, 0f, 9.8f))
        assertFalse(detector.moved(3f, 0f, 9.8f))
        assertFalse(detector.moved(Float.NaN, 0f, 9.8f))
        assertFalse(detector.moved(3f, 0f, 9.8f))
        assertTrue(detector.moved(3f, 0f, 9.8f))
        assertFalse(detector.moved(3f, 0f, 9.8f))
    }

    @Test
    fun baselineFollowsSlowDrift() {
        val detector = MotionDetector()
        for (sample in 0..100) {
            assertFalse(detector.moved(sample * 0.05f, 0f, 9.8f))
        }
    }
}
