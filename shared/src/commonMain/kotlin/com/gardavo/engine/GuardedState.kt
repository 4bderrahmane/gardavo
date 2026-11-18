package com.gardavo.engine

/** State of the device being guarded. */
sealed interface GuardedState {
    /** The device can be armed. */
    data object Idle : GuardedState

    /** Countdown before the first baseline read. */
    data class Arming(
        /** Epoch millisecond at which the countdown finishes. */
        val endsAt: Long,
        /** True while the baseline request is outstanding. */
        val snapshotRequested: Boolean = false,
    ) : GuardedState

    /** Monitoring against the captured baseline. */
    data class Armed(
        /** Baseline power and peripheral reading captured when arming completed. */
        val snapshot: DeviceSnapshot,
        /** Epoch millisecond when arming completed or the last heartbeat was sent. */
        val lastHeartbeatAt: Long,
    ) : GuardedState

    /** Grace window for disarming by PIN before the siren starts. */
    data class Suspicious(
        /** Cause that opened the grace window. */
        val reason: TriggerReason,
        /** Epoch millisecond at which the grace window expires and the alarm starts. */
        val deadline: Long,
    ) : GuardedState

    /** The local alarm is active. */
    data class Alarm(
        /** Cause that triggered the alarm. */
        val reason: TriggerReason,
    ) : GuardedState
}
