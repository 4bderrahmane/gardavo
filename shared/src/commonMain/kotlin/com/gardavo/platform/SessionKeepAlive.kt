package com.gardavo.platform

/** Keeps the session reachable while the device would otherwise sleep. */
interface SessionKeepAlive {
    /** Acquires keep-alive locks when a session starts. */
    fun acquire()

    /** Releases keep-alive locks when a session ends. */
    fun release()
}

/** Fallback for hosts that need no session locks. */
object NoOpSessionKeepAlive : SessionKeepAlive {
    /** Leaves the host's sleep policy in effect. */
    override fun acquire() = Unit

    /** Has no locks to release. */
    override fun release() = Unit
}
