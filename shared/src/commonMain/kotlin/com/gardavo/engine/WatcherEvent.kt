package com.gardavo.engine

/** Input to the watcher reducer. */
sealed interface WatcherEvent {
    /** The user started watching a peer. */
    data object WatchStarted : WatcherEvent

    /** The clock advanced. */
    data object Tick : WatcherEvent

    /** The peer announced that it is now armed. */
    data object ArmReceived : WatcherEvent

    /** The peer sent a heartbeat. */
    data object HeartbeatReceived : WatcherEvent

    /** The peer reported a trigger. */
    data class TriggerReceived(
        /** Cause reported by the guarded peer. */
        val reason: TriggerReason,
    ) : WatcherEvent

    /** The user requested remote disarming. */
    data object DisarmRequested : WatcherEvent

    /** The peer announced that it has been disarmed. */
    data object DisarmReceived : WatcherEvent
}
