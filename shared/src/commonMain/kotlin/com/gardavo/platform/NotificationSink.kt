package com.gardavo.platform

/** Receives user-visible notifications emitted by the guard state machines. */
fun interface NotificationSink {
    /** Presents [text] to the user. */
    fun notify(text: String)
}
