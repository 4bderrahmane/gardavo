package com.gardavo.engine

data class GuardConfig(
    val countdownMillis: Long = 10_000L,
    val graceMillis: Long = 5_000L,
    val heartbeatMillis: Long = 2_000L,
    val missedHeartbeatThreshold: Int = 3,
    /** Conditions that open the grace window while armed. The guarded reducer ignores every other reason. */
    val triggers: Set<TriggerReason> = GUARD_TRIGGERS,
    /** Whether the guard sounds its own siren when the grace window ends. The watcher raises its alarm either way. */
    val sirenEnabled: Boolean = true,
) {

    val linkLossMillis: Long
        get() = heartbeatMillis * missedHeartbeatThreshold

    companion object {
        /** Guard settings. Losing an active input monitor follows the input setting. */
        val GUARD_TRIGGERS: Set<TriggerReason> =
            setOf(
                TriggerReason.POWER_CHANGED,
                TriggerReason.DEVICE_CHANGED,
                TriggerReason.HEADPHONES_CHANGED,
                TriggerReason.INPUT,
                TriggerReason.MOTION,
            )
    }
}
