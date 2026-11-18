package com.gardavo.platform

import java.util.concurrent.atomic.AtomicBoolean
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.thread

/** Loops the shared [SirenSynthesizer] tone on a Java Sound line. */
class DesktopAlarmPlayer internal constructor(
    private val lineOpener: (AudioFormat, Int) -> SourceDataLine? = ::openDefaultLineOrNull,
) : AlarmPlayer {
    /** Uses the system's default Java Sound output. */
    constructor() : this(::openDefaultLineOrNull)

    private val pcmCycle: ByteArray by lazy { SirenSynthesizer.generateCyclePcm16Le() }
    private val running = AtomicBoolean(false)

    @Volatile
    private var lastLineAvailable: Boolean = isDefaultLineSupported()

    @Volatile
    private var activeLine: SourceDataLine? = null

    @Volatile
    private var playbackThread: Thread? = null

    /** Indicates whether playback had a usable output line on the last availability check. */
    override val audioAvailable: Boolean
        get() = lastLineAvailable

    /** Whether the desktop siren is currently active. */
    val isPlaying: Boolean
        get() = running.get()

    /** Opens a line if available and starts a single looping playback worker. */
    @Synchronized
    override fun start() {
        if (!running.compareAndSet(false, true)) return
        val format = sirenAudioFormat()
        val line = runCatching { lineOpener(format, pcmCycle.size) }.getOrNull()
        lastLineAvailable = line != null
        activeLine = line

        playbackThread =
            thread(start = true, isDaemon = true, name = "gardavo-desktop-siren") {
                try {
                    while (running.get()) {
                        if (line != null) {
                            line.write(pcmCycle, 0, pcmCycle.size)
                        } else {
                            Thread.sleep(50L)
                        }
                    }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                } catch (_: Throwable) {
                    // Closing the output line during shutdown can interrupt a write.
                } finally {
                    runCatching {
                        line?.stop()
                        line?.flush()
                        line?.close()
                    }
                }
            }
    }

    /** Stops the worker and releases the output line if playback was active. */
    @Synchronized
    override fun stop() {
        if (!running.compareAndSet(true, false)) return
        val line = activeLine
        activeLine = null
        runCatching {
            line?.stop()
            line?.flush()
            line?.close()
        }
        val worker = playbackThread
        playbackThread = null
        worker?.interrupt()
    }

    private companion object {
        fun sirenAudioFormat(): AudioFormat =
            AudioFormat(
                SirenSynthesizer.SAMPLE_RATE_HZ.toFloat(),
                Short.SIZE_BITS,
                1,
                true,
                false,
            )

        fun isDefaultLineSupported(): Boolean =
            runCatching {
                val info = DataLine.Info(SourceDataLine::class.java, sirenAudioFormat())
                AudioSystem.isLineSupported(info)
            }.getOrDefault(false)

        fun openDefaultLineOrNull(
            format: AudioFormat,
            bufferSize: Int,
        ): SourceDataLine? =
            runCatching {
                val info = DataLine.Info(SourceDataLine::class.java, format)
                (AudioSystem.getLine(info) as SourceDataLine).apply {
                    open(format, bufferSize)
                    start()
                }
            }.getOrNull()
    }
}
