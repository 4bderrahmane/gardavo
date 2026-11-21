package com.gardavo.engine

sealed interface WatcherState {
    data object NotWatching : WatcherState

    data class Watching(
        /** Epoch millisecond of watch start or the latest verified heartbeat or arm announcement. */
        val lastHeartbeatAt: Long,
    ) : WatcherState

    data class Alarm(
        val reason: TriggerReason,
    ) : WatcherState
}
