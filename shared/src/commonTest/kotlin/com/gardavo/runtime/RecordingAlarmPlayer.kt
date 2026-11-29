package com.gardavo.runtime

import com.gardavo.platform.AlarmPlayer

internal class RecordingAlarmPlayer : AlarmPlayer {
    var playing: Boolean = false
        private set

    override fun start() {
        playing = true
    }

    override fun stop() {
        playing = false
    }
}
