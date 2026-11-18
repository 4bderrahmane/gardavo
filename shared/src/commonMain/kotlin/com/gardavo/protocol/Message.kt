package com.gardavo.protocol

import com.gardavo.engine.TriggerReason
import kotlinx.serialization.Serializable

/** Session payload carried inside an authenticated, encrypted frame. */
@Serializable
sealed interface Message {
    /** Signals reachability. A watcher also sends it on reconnect to request the guard's current state. */
    @Serializable
    data object Heartbeat : Message

    /** Announces the countdown before the guard has captured a baseline. */
    @Serializable
    data class Arming(
        /** Identifies the session from the start of its countdown. */
        val sessionId: Long,
    ) : Message

    /** Announces that the guard is armed and starts or renews heartbeat monitoring on the watcher. */
    @Serializable
    data class Arm(
        /** Matches the countdown that completed. */
        val sessionId: Long,
    ) : Message

    /** Requests disarm from the watcher or confirms an ended session from the guard. */
    @Serializable
    data class Disarm(
        /** Binds the request or confirmation to a particular guard session. */
        val sessionId: Long,
    ) : Message

    /** Reports the guarded device's trigger so the watcher can sound its alarm. */
    @Serializable
    data class Trigger(
        /** Identifies the guard session that reported the trigger. */
        val sessionId: Long,
        /** Cause the watcher displays to the owner. */
        val reason: TriggerReason,
    ) : Message
}
