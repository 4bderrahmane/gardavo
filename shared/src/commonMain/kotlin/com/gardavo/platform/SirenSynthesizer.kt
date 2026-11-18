package com.gardavo.platform

import kotlin.math.PI
import kotlin.math.sin

/** Generates the two-tone siren shared by both platforms. */
object SirenSynthesizer {
    /** Default playback sample rate. */
    const val SAMPLE_RATE_HZ: Int = 22_050

    private const val LOW_TONE_HZ: Double = 880.0
    private const val HIGH_TONE_HZ: Double = 1_320.0
    private const val HALF_CYCLE_MILLIS: Int = 250
    private const val AMPLITUDE: Double = 0.75 * Short.MAX_VALUE

    /** One two-tone cycle as signed 16-bit mono samples. */
    fun generateCycleSamples(sampleRateHz: Int = SAMPLE_RATE_HZ): ShortArray {
        require(sampleRateHz > 0) { "Sample rate must be positive." }
        val samplesPerHalf = (sampleRateHz * HALF_CYCLE_MILLIS) / 1_000
        val totalSamples = samplesPerHalf * 2
        val output = ShortArray(totalSamples)
        var phase = 0.0

        for (index in 0 until totalSamples) {
            val frequency = if (index < samplesPerHalf) LOW_TONE_HZ else HIGH_TONE_HZ
            val sample = (sin(phase) * AMPLITUDE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            output[index] = sample.toShort()
            phase += (2.0 * PI * frequency) / sampleRateHz
            if (phase >= 2.0 * PI) {
                phase -= 2.0 * PI
            }
        }
        return output
    }

    /** One two-tone cycle as little-endian 16-bit mono PCM bytes. */
    fun generateCyclePcm16Le(sampleRateHz: Int = SAMPLE_RATE_HZ): ByteArray {
        val samples = generateCycleSamples(sampleRateHz)
        val bytes = ByteArray(samples.size * Short.SIZE_BYTES)
        for (index in samples.indices) {
            val value = samples[index].toInt()
            bytes[index * 2] = (value and 0xFF).toByte()
            bytes[index * 2 + 1] = ((value ushr 8) and 0xFF).toByte()
        }
        return bytes
    }
}
