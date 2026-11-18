package com.gardavo.engine

/** Timing settings for arming, PIN entry, and heartbeat monitoring. */
data class GuardConfig(
    /** Delay from an arm request to the first baseline read. */
    val countdownMillis: Long = 10_000L,
    /** PIN entry window after a trigger. */
    val graceMillis: Long = 5_000L,
    /** Time between heartbeats while armed. */
    val heartbeatMillis: Long = 2_000L,
    /** Missed heartbeat intervals before the watcher raises an alarm. */
    val missedHeartbeatThreshold: Int = 3,
)
