package com.gardavo.engine

/** State of the device monitoring its peer. */
sealed interface WatcherState {
    /** No peer is being monitored. */
    data object NotWatching : WatcherState

    /** Monitoring with a running heartbeat deadline. */
    data class Watching(
        /** Epoch millisecond of watch start or the latest verified heartbeat or arm announcement. */
        val lastHeartbeatAt: Long,
    ) : WatcherState

    /** The watcher alarm is active. */
    data class Alarm(
        /** Either a trigger reported by the guard or a timeout detected by this watcher. */
        val reason: TriggerReason,
    ) : WatcherState
}
