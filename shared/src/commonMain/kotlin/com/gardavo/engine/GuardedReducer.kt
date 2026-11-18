package com.gardavo.engine

/** Advances the guarded state using [now] in epoch milliseconds. */
fun reduceGuarded(
    state: GuardedState,
    event: GuardedEvent,
    now: Long,
    config: GuardConfig,
): Transition<GuardedState> =
    when (state) {
        GuardedState.Idle -> {
            when (event) {
                GuardedEvent.ArmRequested -> {
                    Transition(
                        state = GuardedState.Arming(endsAt = now + config.countdownMillis),
                        effects = listOf(Effect.PublishGuardedState),
                    )
                }

                GuardedEvent.Tick,
                GuardedEvent.SnapshotFailed,
                is GuardedEvent.SnapshotTaken,
                is GuardedEvent.TriggerDetected,
                is GuardedEvent.PinEntered,
                GuardedEvent.DisarmReceived,
                -> {
                    Transition(state)
                }
            }
        }

        is GuardedState.Arming -> {
            when (event) {
                GuardedEvent.Tick -> {
                    if (now >= state.endsAt && !state.snapshotRequested) {
                        Transition(state.copy(snapshotRequested = true), listOf(Effect.RequestSnapshot))
                    } else {
                        Transition(state)
                    }
                }

                is GuardedEvent.SnapshotTaken -> {
                    if (state.snapshotRequested) {
                        Transition(
                            state = GuardedState.Armed(snapshot = event.snapshot, lastHeartbeatAt = now),
                            effects = listOf(Effect.ShowArmedScreen, Effect.PublishGuardedState),
                        )
                    } else {
                        Transition(state)
                    }
                }

                GuardedEvent.SnapshotFailed -> {
                    Transition(state.copy(snapshotRequested = false))
                }

                is GuardedEvent.PinEntered -> {
                    if (event.correct) disarmGuarded() else Transition(state)
                }

                GuardedEvent.DisarmReceived -> {
                    disarmGuarded()
                }

                GuardedEvent.ArmRequested,
                is GuardedEvent.TriggerDetected,
                -> {
                    Transition(state)
                }
            }
        }

        is GuardedState.Armed -> {
            when (event) {
                GuardedEvent.Tick -> {
                    if (now - state.lastHeartbeatAt >= config.heartbeatMillis) {
                        Transition(
                            state = state.copy(lastHeartbeatAt = now),
                            effects = listOf(Effect.SendHeartbeat),
                        )
                    } else {
                        Transition(state)
                    }
                }

                is GuardedEvent.SnapshotTaken -> {
                    val baselinePower = state.snapshot.onExternalPower
                    val currentPower = event.snapshot.onExternalPower
                    val reason =
                        if (baselinePower != null && currentPower != null && currentPower != baselinePower) {
                            TriggerReason.POWER_CHANGED
                        } else if (event.snapshot.attachedDevices != state.snapshot.attachedDevices) {
                            TriggerReason.DEVICE_CHANGED
                        } else {
                            null
                        }
                    if (reason != null) {
                        startGraceWindow(reason, now, config)
                    } else if (baselinePower == null && currentPower != null) {
                        Transition(state.copy(snapshot = state.snapshot.copy(onExternalPower = currentPower)))
                    } else {
                        Transition(state)
                    }
                }

                is GuardedEvent.TriggerDetected -> {
                    startGraceWindow(event.reason, now, config)
                }

                is GuardedEvent.PinEntered -> {
                    if (event.correct) disarmGuarded() else Transition(state)
                }

                GuardedEvent.DisarmReceived -> {
                    disarmGuarded()
                }

                GuardedEvent.SnapshotFailed,
                GuardedEvent.ArmRequested,
                -> {
                    Transition(state)
                }
            }
        }

        is GuardedState.Suspicious -> {
            when (event) {
                GuardedEvent.Tick -> {
                    if (now >= state.deadline) {
                        Transition(
                            state = GuardedState.Alarm(reason = state.reason),
                            effects = listOf(Effect.StartSiren),
                        )
                    } else {
                        Transition(state)
                    }
                }

                is GuardedEvent.PinEntered -> {
                    if (event.correct) disarmGuarded() else Transition(state)
                }

                GuardedEvent.DisarmReceived -> {
                    disarmGuarded()
                }

                GuardedEvent.ArmRequested,
                GuardedEvent.SnapshotFailed,
                is GuardedEvent.SnapshotTaken,
                is GuardedEvent.TriggerDetected,
                -> {
                    Transition(state)
                }
            }
        }

        is GuardedState.Alarm -> {
            when (event) {
                is GuardedEvent.PinEntered -> {
                    if (event.correct) disarmGuarded() else Transition(state)
                }

                GuardedEvent.DisarmReceived -> {
                    disarmGuarded()
                }

                GuardedEvent.ArmRequested,
                GuardedEvent.Tick,
                GuardedEvent.SnapshotFailed,
                is GuardedEvent.SnapshotTaken,
                is GuardedEvent.TriggerDetected,
                -> {
                    Transition(state)
                }
            }
        }
    }

private fun startGraceWindow(
    reason: TriggerReason,
    now: Long,
    config: GuardConfig,
): Transition<GuardedState> =
    Transition(
        state = GuardedState.Suspicious(reason = reason, deadline = now + config.graceMillis),
        effects = listOf(Effect.PublishGuardedState),
    )

private fun disarmGuarded(): Transition<GuardedState> =
    Transition(
        state = GuardedState.Idle,
        effects =
            listOf(
                Effect.StopSiren,
                Effect.HideArmedScreen,
                Effect.PublishGuardedState,
            ),
    )
