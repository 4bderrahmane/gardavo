package com.gardavo.engine

sealed interface Effect {
    data object RequestSnapshot : Effect

    data object PublishGuardedState : Effect

    data object SendHeartbeat : Effect

    data object RequestRemoteDisarm : Effect

    data object StartSiren : Effect

    data object StopSiren : Effect

    data object ShowArmedScreen : Effect

    data object HideArmedScreen : Effect

    data object LockScreen : Effect

    data class Notify(
        val text: String,
    ) : Effect
}
