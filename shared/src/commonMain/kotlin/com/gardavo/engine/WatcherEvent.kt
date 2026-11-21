package com.gardavo.engine

sealed interface WatcherEvent {
    data object WatchStarted : WatcherEvent

    data object Tick : WatcherEvent

    data object ArmReceived : WatcherEvent

    data object HeartbeatReceived : WatcherEvent

    data class TriggerReceived(
        val reason: TriggerReason,
    ) : WatcherEvent

    data object DisarmRequested : WatcherEvent

    data object DisarmReceived : WatcherEvent
}
