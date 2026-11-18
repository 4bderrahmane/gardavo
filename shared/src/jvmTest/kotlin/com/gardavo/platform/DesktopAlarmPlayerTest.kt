package com.gardavo.platform

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Playback lifecycle with a working or unavailable Java Sound line. */
class DesktopAlarmPlayerTest {
    /** Repeated starts and stops share one playback cycle. */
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

    /** Playback can start and stop while reporting that no audio line is available. */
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
