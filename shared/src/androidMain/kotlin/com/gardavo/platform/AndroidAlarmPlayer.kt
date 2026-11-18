package com.gardavo.platform

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/** Plays the [SirenSynthesizer] tone at alarm volume, independently of media volume. */
class AndroidAlarmPlayer : AlarmPlayer {
    private val pcmCycle: ByteArray by lazy { SirenSynthesizer.generateCyclePcm16Le() }
    private var audioTrack: AudioTrack? = null

    /** Starts a loop if an alarm track is available. */
    @Synchronized
    override fun start() {
        if (audioTrack != null) return
        val frameCount = pcmCycle.size / Short.SIZE_BYTES
        val created =
            runCatching {
                AudioTrack
                    .Builder()
                    .setAudioAttributes(
                        AudioAttributes
                            .Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    ).setAudioFormat(
                        AudioFormat
                            .Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SirenSynthesizer.SAMPLE_RATE_HZ)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    ).setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcmCycle.size)
                    .build()
                    .apply {
                        write(pcmCycle, 0, pcmCycle.size)
                        setLoopPoints(0, frameCount, -1)
                        play()
                    }
            }.getOrNull()
        audioTrack = created
    }

    /** Releases the track. Safe to call more than once. */
    @Synchronized
    override fun stop() {
        val current = audioTrack ?: return
        audioTrack = null
        runCatching {
            current.stop()
        }
        runCatching {
            current.release()
        }
    }
}
