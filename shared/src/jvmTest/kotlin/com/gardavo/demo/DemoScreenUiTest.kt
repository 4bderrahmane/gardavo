package com.gardavo.demo

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.gardavo.engine.TriggerReason
import com.gardavo.platform.AlarmPlayer
import kotlin.test.Test
import kotlin.test.assertEquals

/** Drives the demo controls and both role screens through one window. */
@OptIn(ExperimentalTestApi::class)
class DemoScreenUiTest {
    /** Each simulated trigger opens the PIN grace window in a fresh session. */
    @Test
    fun eachSimulatedSensorOpensGraceAndAlertsTheWatcher() =
        runDesktopComposeUiTest(1100, 720) {
            val audio = RecordingPlayer()
            setContent { DemoScreen(audio) }
            await("Connected & Authenticated (encrypted)")
            onNodeWithText("Send input").assertIsNotEnabled()

            for ((control, reason) in listOf(
                "Unplug charger" to TriggerReason.POWER_CHANGED,
                "Remove USB drive" to TriggerReason.DEVICE_CHANGED,
                "Send input" to TriggerReason.INPUT,
                "Move device" to TriggerReason.MOTION,
            )) {
                arm()
                click(control)
                await("Reason: ${reason.description()}")
                await("Trigger: ${reason.description()}")
                if (reason == TriggerReason.POWER_CHANGED) {
                    type("Disarm PIN", pin)
                    click("Disarm Guard")
                    await("Plug in charger")
                } else {
                    click("Silence & Disarm Guarded Device")
                }
                await("Guarded Setup")
                await("Waiting for Guarded Device to Arm")
            }
            runOnIdle {
                assertEquals(4, audio.starts)
                assertEquals(4, audio.stops)
            }
        }

    /** The guard stays armed while the watcher loses contact and can disarm it after recovery. */
    @Test
    fun cutLinkAlarmsOnlyTheWatcherAndRestoreAllowsConfirmedDisarm() =
        runDesktopComposeUiTest(1100, 720) {
            val audio = RecordingPlayer()
            setContent { DemoScreen(audio) }
            arm()
            click("Cut link")
            await("Trigger: ${TriggerReason.LINK_LOST.description()}")
            await("DEVICE ARMED")
            click("Silence Locally & Request Disarm")
            await("Remote Disarm Unconfirmed")
            click("Restore link")
            await("WATCHING — PEER ARMED")
            click("Remote Disarm Guarded Device")
            await("Guarded Setup")
            await("Waiting for Guarded Device to Arm")
        }

    /** One role or a closing window releases only the appropriate playback requests. */
    @Test
    fun overlappingAlarmsShareOneToneUntilTheLastRoleStopsOrTheWindowCloses() =
        runDesktopComposeUiTest(1100, 720) {
            val audio = RecordingPlayer()
            val open = mutableStateOf(true)
            setContent { if (open.value) DemoScreen(audio) }
            arm()
            click("Move device")
            await("Disarm with PIN") // The guarded grace period has expired.
            onAllNodesWithText("SIREN ALARM ACTIVE").assertCountEquals(2)

            click("Cut link")
            click("Silence Locally & Request Disarm")
            await("Remote Disarm Unconfirmed")
            onAllNodesWithText("SIREN ALARM ACTIVE").assertCountEquals(1)
            runOnIdle {
                assertEquals(1, audio.starts)
                assertEquals(0, audio.stops)
                open.value = false
            }
            waitForIdle()
            runOnIdle { assertEquals(1, audio.stops) }
        }

    private fun ComposeUiTest.arm() {
        type("Session PIN", pin)
        click("Start 3s Arming Countdown")
        await("DEVICE ARMED")
        await("WATCHING — PEER ARMED")
    }

    private fun ComposeUiTest.await(text: String) {
        waitUntilAtLeastOneExists(hasText(text), timeoutMillis = 15_000L)
    }

    private fun ComposeUiTest.reveal(text: String) {
        await(text)
        val scrollable = hasText(text) and hasAnyAncestor(hasScrollAction())
        if (onAllNodes(scrollable).fetchSemanticsNodes().isNotEmpty()) {
            onNode(scrollable).performScrollTo()
        }
    }

    private fun ComposeUiTest.click(text: String) {
        reveal(text)
        onNodeWithText(text).performClick()
    }

    private fun ComposeUiTest.type(
        label: String,
        value: String,
    ) {
        reveal(label)
        onNodeWithText(label).performTextReplacement(value)
    }

    private class RecordingPlayer : AlarmPlayer {
        var starts = 0
        var stops = 0

        override fun start() {
            starts++
        }

        override fun stop() {
            stops++
        }
    }

    private val pin =
        kotlin.random.Random
            .nextInt(1000, 10_000)
            .toString()
}
