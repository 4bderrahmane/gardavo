package com.gardavo.platform

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopAlarmPlayerTest {
    @Test
    fun startAndStopControlPlaybackLifecycleIdempotently() {
        val player = DesktopAlarmPlayer()
        assertFalse(player.isPlaying)

        player.start()
        player.start()
        assertTrue(player.isPlaying)

        Thread.sleep(30L)
        player.stop()
        player.stop()
        assertFalse(player.isPlaying)
    }

    @Test
    fun unavailableAudioLineIsReportedWhilePlaybackLifecycleStillRuns() {
        val player = DesktopAlarmPlayer(lineOpener = { _, _ -> null })

        player.start()
        assertTrue(player.isPlaying)
        assertFalse(player.audioAvailable)

        player.stop()
        assertFalse(player.isPlaying)
        assertFalse(player.audioAvailable)
    }
}
