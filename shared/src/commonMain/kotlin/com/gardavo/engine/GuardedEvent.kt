package com.gardavo.engine

sealed interface GuardedEvent {
    data object ArmRequested : GuardedEvent

    data object Tick : GuardedEvent

    data class SnapshotTaken(
        val snapshot: DeviceSnapshot,
    ) : GuardedEvent

    /** A failed baseline read can be retried on the next tick. */
    data object SnapshotFailed : GuardedEvent

    data class TriggerDetected(
        val reason: TriggerReason,
    ) : GuardedEvent

    data class PinEntered(
        val correct: Boolean,
    ) : GuardedEvent

    data object DisarmReceived : GuardedEvent
}
