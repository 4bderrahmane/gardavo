package com.gardavo.platform

/**
 * Keeps the app working while its owner looks away. The link is held from the moment a role screen opens, because a
 * watch can start from a message that arrives with the screen off, and Android lets an app start the service that
 * keeps it running only while it is on screen.
 */
interface SessionKeepAlive {
    /** A role screen has opened a link to the other device. */
    fun holdLink()

    /** The role screen has closed, and its link with it. */
    fun releaseLink()

    /** A guard or watch session has started, so the device must stay awake. */
    fun acquire()

    /** The session has ended. */
    fun release()
}

object NoOpSessionKeepAlive : SessionKeepAlive {
    override fun holdLink() = Unit

    override fun releaseLink() = Unit

    override fun acquire() = Unit

    override fun release() = Unit
}
