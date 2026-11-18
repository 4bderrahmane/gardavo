package com.gardavo.engine

/** An operation the runtime executes after publishing the reducer's new state. */
sealed interface Effect {
    /** Request a power and peripheral reading from the sensors. */
    data object RequestSnapshot : Effect

    /** Announce the guarded device's current state and its session ID. */
    data object PublishGuardedState : Effect

    /** Report that the guard is reachable during monitoring. */
    data object SendHeartbeat : Effect

    /** Ask the peer to end the session identified by the watcher. */
    data object RequestRemoteDisarm : Effect

    /** Start local alarm audio. */
    data object StartSiren : Effect

    /** Stop local alarm audio. */
    data object StopSiren : Effect

    /** Present the armed screen. */
    data object ShowArmedScreen : Effect

    /** Dismiss the armed screen. */
    data object HideArmedScreen : Effect

    /** Show a message to the owner. */
    data class Notify(
        /** User-visible notification message. */
        val text: String,
    ) : Effect
}
