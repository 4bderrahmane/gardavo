package com.gardavo.engine

sealed interface GuardedState {
    data object Idle : GuardedState

    data class Arming(
        /** Epoch millisecond at which the countdown finishes. */
        val endsAt: Long,
        val snapshotRequested: Boolean = false,
    ) : GuardedState

    data class Armed(
        val snapshot: DeviceSnapshot,
        /** Epoch millisecond when arming completed or the last heartbeat was sent. */
        val lastHeartbeatAt: Long,
    ) : GuardedState

    data class Suspicious(
        val reason: TriggerReason,
        /** Epoch millisecond at which the grace window expires and the alarm starts. */
        val deadline: Long,
    ) : GuardedState

    data class Alarm(
        val reason: TriggerReason,
    ) : GuardedState
}
