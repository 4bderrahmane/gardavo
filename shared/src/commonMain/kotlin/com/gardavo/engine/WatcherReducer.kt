package com.gardavo.engine

/** Advances the watcher state using [now] in epoch milliseconds. */
fun reduceWatcher(
    state: WatcherState,
    event: WatcherEvent,
    now: Long,
    config: GuardConfig,
): Transition<WatcherState> =
    when (state) {
        WatcherState.NotWatching -> {
            when (event) {
                WatcherEvent.WatchStarted,
                WatcherEvent.ArmReceived,
                -> Transition(WatcherState.Watching(lastHeartbeatAt = now))

                WatcherEvent.Tick,
                WatcherEvent.HeartbeatReceived,
                is WatcherEvent.TriggerReceived,
                WatcherEvent.DisarmRequested,
                WatcherEvent.DisarmReceived,
                -> Transition(state)
            }
        }

        is WatcherState.Watching -> {
            when (event) {
                WatcherEvent.ArmReceived,
                WatcherEvent.HeartbeatReceived,
                -> {
                    Transition(WatcherState.Watching(lastHeartbeatAt = now))
                }

                WatcherEvent.Tick -> {
                    if (now - state.lastHeartbeatAt >= config.heartbeatMillis * config.missedHeartbeatThreshold) {
                        Transition(
                            state = WatcherState.Alarm(reason = TriggerReason.LINK_LOST),
                            effects = listOf(Effect.StartSiren),
                        )
                    } else {
                        Transition(state)
                    }
                }

                is WatcherEvent.TriggerReceived -> {
                    Transition(
                        state = WatcherState.Alarm(reason = event.reason),
                        effects = listOf(Effect.StartSiren),
                    )
                }

                WatcherEvent.DisarmRequested -> {
                    Transition(
                        state = WatcherState.NotWatching,
                        effects = listOf(Effect.RequestRemoteDisarm, Effect.StopSiren),
                    )
                }

                WatcherEvent.DisarmReceived -> {
                    Transition(
                        state = WatcherState.NotWatching,
                        effects = listOf(Effect.StopSiren),
                    )
                }

                WatcherEvent.WatchStarted -> {
                    Transition(state)
                }
            }
        }

        is WatcherState.Alarm -> {
            when (event) {
                WatcherEvent.DisarmRequested -> {
                    Transition(
                        state = WatcherState.NotWatching,
                        effects = listOf(Effect.RequestRemoteDisarm, Effect.StopSiren),
                    )
                }

                WatcherEvent.DisarmReceived -> {
                    Transition(
                        state = WatcherState.NotWatching,
                        effects = listOf(Effect.StopSiren),
                    )
                }

                WatcherEvent.WatchStarted,
                WatcherEvent.Tick,
                WatcherEvent.ArmReceived,
                WatcherEvent.HeartbeatReceived,
                is WatcherEvent.TriggerReceived,
                -> {
                    Transition(state)
                }
            }
        }
    }
