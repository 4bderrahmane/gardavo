package com.gardavo.platform

interface SessionKeepAlive {
    fun acquire()

    fun release()
}

object NoOpSessionKeepAlive : SessionKeepAlive {
    override fun acquire() = Unit

    override fun release() = Unit
}
