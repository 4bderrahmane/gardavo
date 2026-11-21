package com.gardavo.protocol

import com.gardavo.engine.TriggerReason
import kotlinx.serialization.Serializable

@Serializable
sealed interface Message {
    /** Signals reachability. A watcher also sends it on reconnect to request the guard's current state. */
    @Serializable
    data object Heartbeat : Message

    /** Announces the countdown before the guard has captured a baseline. */
    @Serializable
    data class Arming(
        val sessionId: Long,
    ) : Message

    @Serializable
    data class Arm(
        val sessionId: Long,
    ) : Message

    /** Requests disarm from the watcher or confirms an ended session from the guard. */
    @Serializable
    data class Disarm(
        val sessionId: Long,
    ) : Message

    @Serializable
    data class Trigger(
        val sessionId: Long,
        val reason: TriggerReason,
    ) : Message
}
