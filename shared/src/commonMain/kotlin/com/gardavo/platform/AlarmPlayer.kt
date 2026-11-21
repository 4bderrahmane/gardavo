package com.gardavo.platform

interface AlarmPlayer {
    val audioAvailable: Boolean
        get() = true

    fun start()

    fun stop()
}

internal object NoOpAlarmPlayer : AlarmPlayer {
    override fun start() = Unit

    override fun stop() = Unit
}
