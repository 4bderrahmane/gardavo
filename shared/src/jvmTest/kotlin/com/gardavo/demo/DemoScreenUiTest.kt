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
import androidx.compose.ui.test.waitUntilNodeCount
import com.gardavo.engine.TriggerReason
import com.gardavo.platform.AlarmPlayer
import com.gardavo.ui.ALARM_TITLE
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class DemoScreenUiTest {
    @Test
    fun eachSimulatedSensorOpensGraceAndAlertsTheWatcher() =
        runDesktopComposeUiTest(1100, 720) {
            val audio = RecordingPlayer()
            setContent { DemoScreen(audio) }
            await("Connected and verified")
            onNodeWithText("Send input").assertIsNotEnabled()

            for ((control, reason) in listOf(
                "Unplug charger" to TriggerReason.POWER_CHANGED,
                "Remove USB drive" to TriggerReason.DEVICE_CHANGED,
                "Unplug headphones" to TriggerReason.HEADPHONES_CHANGED,
                "Send input" to TriggerReason.INPUT,
                "Move device" to TriggerReason.MOTION,
            )) {
                arm()
                if (reason == TriggerReason.HEADPHONES_CHANGED) await("Plugged in")
                click(control)
                await("Trigger detected")
                waitUntilNodeCount(hasText(reason.description()), 2, timeoutMillis = 15_000L)
                if (reason == TriggerReason.POWER_CHANGED) {
                    type("Disarm PIN", pin)
                    click("Disarm")
                    await("Plug in charger")
                } else {
                    click("Silence and disarm guard")
                }
                await("Set up the guard")
                await("Waiting for the guard to arm")
            }
            runOnIdle {
                assertEquals(5, audio.starts)
                assertEquals(5, audio.stops)
            }
        }

    @Test
    fun cutLinkAlarmsOnlyTheWatcherAndRestoreAllowsConfirmedDisarm() =
        runDesktopComposeUiTest(1100, 720) {
            val audio = RecordingPlayer()
            setContent { DemoScreen(audio) }
            arm()
            click("Cut link")
            await(TriggerReason.LINK_LOST.description())
            await("This device is armed")
            click("Silence and request disarm")
            await("Disarm not confirmed")
            click("Restore link")
            await("Guard is armed")
            click("Disarm guard")
            await("Set up the guard")
            await("Waiting for the guard to arm")
        }

    @Test
    fun overlappingAlarmsShareOneToneUntilTheLastRoleStopsOrTheWindowCloses() =
        runDesktopComposeUiTest(1100, 720) {
            val audio = RecordingPlayer()
            val open = mutableStateOf(true)
            setContent { if (open.value) DemoScreen(audio) }
            arm()
            click("Move device")
            await("Disarm and silence")
            onAllNodesWithText(ALARM_TITLE).assertCountEquals(2)

            click("Cut link")
            click("Silence and request disarm")
            await("Disarm not confirmed")
            onAllNodesWithText(ALARM_TITLE).assertCountEquals(1)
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
        click("Arm in 3s")
        await("This device is armed")
        await("Guard is armed")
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
