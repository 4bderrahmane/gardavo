package com.gardavo.platform

internal class RecordingKeepAlive : SessionKeepAlive {
    var linkHeld: Boolean = false
        private set

    var active: Boolean = false
        private set

    override fun holdLink() {
        linkHeld = true
    }

    override fun releaseLink() {
        linkHeld = false
    }

    override fun acquire() {
        active = true
    }

    override fun release() {
        active = false
    }
}
