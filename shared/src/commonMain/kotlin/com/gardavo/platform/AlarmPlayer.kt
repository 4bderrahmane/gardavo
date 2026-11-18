package com.gardavo.platform

/** Audio playback for a local alarm. */
interface AlarmPlayer {
    /** Whether audio output hardware was available for playback. */
    val audioAvailable: Boolean
        get() = true

    /** Starts looping the alarm siren until [stop] is called. */
    fun start()

    /** Stops the alarm siren and releases playback resources. */
    fun stop()
}

/** Fallback for hosts without alarm audio. */
internal object NoOpAlarmPlayer : AlarmPlayer {
    /** Silently accepts a playback request. */
    override fun start() = Unit

    /** Has no audio resources to release. */
    override fun stop() = Unit
}
