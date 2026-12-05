package com.gardavo.platform

/** Locks the screen once a guard is armed, so whoever touches the device meets the system's lock screen. */
fun interface ScreenLocker {
    fun lockScreen()
}

object NoOpScreenLocker : ScreenLocker {
    override fun lockScreen() = Unit
}
