package com.gardavo.engine

/** Input to the guarded-device reducer. */
sealed interface GuardedEvent {
    /** The user requested arming. */
    data object ArmRequested : GuardedEvent

    /** The clock advanced. */
    data object Tick : GuardedEvent

    /** A reading for the initial baseline or a later comparison. */
    data class SnapshotTaken(
        /** Power and peripherals observed together. */
        val snapshot: DeviceSnapshot,
    ) : GuardedEvent

    /** A failed baseline read can be retried on the next tick. */
    data object SnapshotFailed : GuardedEvent

    /** A guarded condition changed. */
    data class TriggerDetected(
        /** Condition the sensor reported while guarding. */
        val reason: TriggerReason,
    ) : GuardedEvent

    /** The runtime verified a submitted PIN. */
    data class PinEntered(
        /** Result of comparing the candidate with the session PIN. */
        val correct: Boolean,
    ) : GuardedEvent

    /** The peer requested disarming. */
    data object DisarmReceived : GuardedEvent
}
