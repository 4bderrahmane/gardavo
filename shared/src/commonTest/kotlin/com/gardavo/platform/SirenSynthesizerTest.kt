package com.gardavo.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Waveform and PCM encoding tests for the shared siren. */
class SirenSynthesizerTest {
    /** Sample generation and byte encoding describe the same audible cycle. */
    @Test
    fun synthesizerGeneratesNonZeroTwoToneCycleAndLittleEndianPcmBytes() {
        val samples = SirenSynthesizer.generateCycleSamples(sampleRateHz = 22_050)
        val pcmBytes = SirenSynthesizer.generateCyclePcm16Le(sampleRateHz = 22_050)

        assertEquals(11_024, samples.size)
        assertEquals(samples.size * Short.SIZE_BYTES, pcmBytes.size)
        val midpoint = samples.size / 2

        fun risingCrossings(
            from: Int,
            endExclusive: Int,
        ) = (from until (endExclusive - 1)).count { samples[it] <= 0 && samples[it + 1] > 0 }

        // A quarter second contains about 220 cycles at 880 Hz and 330 at 1,320 Hz.
        assertTrue(risingCrossings(0, midpoint) in 219..221)
        assertTrue(risingCrossings(midpoint, samples.size) in 329..331)
        for ((index, sample) in samples.withIndex()) {
            assertEquals(sample.toByte(), pcmBytes[index * 2])
            assertEquals((sample.toInt() shr 8).toByte(), pcmBytes[index * 2 + 1])
        }
    }
}
