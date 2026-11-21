package com.gardavo.sensors

import kotlin.math.sqrt

/** Detects sustained acceleration changes against a drifting baseline. Use one detector per listener. */
internal class MotionDetector {
    private var initialized = false
    private var baselineX = 0f
    private var baselineY = 0f
    private var baselineZ = 0f
    private var consecutiveHits = 0

    /** Returns true on the second consecutive sample at least [MOTION_DELTA_THRESHOLD_MPS2] away from the baseline. */
    fun moved(
        x: Float,
        y: Float,
        z: Float,
    ): Boolean {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) {
            consecutiveHits = 0
            return false
        }
        if (!initialized) {
            setBaseline(x, y, z)
            return false
        }

        val dx = x - baselineX
        val dy = y - baselineY
        val dz = z - baselineZ
        if (sqrt(dx * dx + dy * dy + dz * dz) >= MOTION_DELTA_THRESHOLD_MPS2) {
            consecutiveHits++
            if (consecutiveHits < REQUIRED_CONSECUTIVE_SAMPLES) return false
            setBaseline(x, y, z)
            return true
        }

        consecutiveHits = 0
        baselineX += BASELINE_DRIFT_ALPHA * dx
        baselineY += BASELINE_DRIFT_ALPHA * dy
        baselineZ += BASELINE_DRIFT_ALPHA * dz
        return false
    }

    private fun setBaseline(
        x: Float,
        y: Float,
        z: Float,
    ) {
        initialized = true
        consecutiveHits = 0
        baselineX = x
        baselineY = y
        baselineZ = z
    }

    private companion object {
        const val MOTION_DELTA_THRESHOLD_MPS2 = 2.2f
        const val REQUIRED_CONSECUTIVE_SAMPLES = 2
        const val BASELINE_DRIFT_ALPHA = 0.05f
    }
}
