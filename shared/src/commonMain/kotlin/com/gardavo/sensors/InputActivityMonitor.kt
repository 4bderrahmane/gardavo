package com.gardavo.sensors

enum class InputCoverage {
    DESKTOP,
    WINDOW,
    SCREEN_CONTROLS,
}

/** One watch per arming. Report readiness once, retain the first interaction and release resources on cancellation. */
fun interface InputActivityMonitor {
    /** Returns on activity. A failure after [onReady] means that the advertised coverage was lost. */
    suspend fun watch(onReady: (InputCoverage) -> Unit)
}
