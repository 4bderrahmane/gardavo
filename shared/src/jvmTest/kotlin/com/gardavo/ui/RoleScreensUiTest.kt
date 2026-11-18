package com.gardavo.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.gardavo.platform.AlarmPlayer
import com.gardavo.protocol.PairingToken
import com.gardavo.sensors.SimulatedSensors
import com.gardavo.session.AppSessionController
import com.gardavo.transport.PairingDetails
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Drives two independent [AppSessionController] instances through the shared screens over a localhost
 * WebSocket.
 */
@OptIn(ExperimentalTestApi::class)
class RoleScreensUiTest {
    /** Each device's home screen names its own identity, and the two differ. */
    @Test
    fun homeScreensShowADifferentDeviceIdOnEachDevice() =
        runTwoDeviceUiTest { guard, watch, guardController, watchController ->
            guard.await("Device ID: ")
            watch.await("Device ID: ")

            val guardId = assertNotNull(guardController.deviceFingerprint.value).chunked(4).joinToString(" ")
            val watchId = assertNotNull(watchController.deviceFingerprint.value).chunked(4).joinToString(" ")
            assertTrue(guard.shows("Device ID: $guardId"))
            assertTrue(watch.shows("Device ID: $watchId"))
            assertFalse(guard.shows(watchId))
        }

    /** Pairs two screen-driven roles and ends separate sessions with local and remote disarm. */
    @Test
    fun ownerPairsArmsTriggersAndDisarmsUsingOnlyTheTwoRoleScreens() =
        runTwoDeviceUiTest { guard, watch, guardController, _ ->
            pair(guard, watch, guardController)

            watch.click("Start Heartbeat Timer Manually")
            watch.await("Monitoring heartbeats manually")
            watch.click("Stop Monitoring")
            watch.await("Waiting for Guarded Device to Arm")
            assertFalse(watch.shows("Remote Disarm Unconfirmed"))

            // The preset should reach the existing paired runtime.
            guard.click("3s")
            guard.await("Peer authenticated")
            guard.type("Session PIN", "4826")
            guard.click("Start 3s Arming Countdown")
            guard.await("Arming Guard")
            guard.await("DEVICE ARMED")
            watch.await("WATCHING — PEER ARMED")
            watch.await("Last verified heartbeat")

            // Touching the armed device opens the grace window and alerts the watcher at once.
            guard.click("Unlock / Enter PIN")
            guard.await("Trigger Detected")
            watch.await("SIREN ALARM ACTIVE")
            watch.await("Interaction detected on the armed device")

            guard.type("Disarm PIN", "0000")
            guard.click("Disarm Guard")
            guard.await("Incorrect PIN")
            guard.type("Disarm PIN", "4826")
            guard.click("Disarm Guard")
            guard.await("Guarded Setup")
            watch.await("Waiting for Guarded Device to Arm")

            // Reuse the pairing for a second session that ends by remote disarm.
            guard.type("Session PIN", "4826")
            guard.click("Start 3s Arming Countdown")
            guard.await("DEVICE ARMED")
            watch.await("WATCHING — PEER ARMED")
            watch.click("Remote Disarm Guarded Device")
            guard.await("Guarded Setup")
            watch.await("Waiting for Guarded Device to Arm")
            assertTrue(watch.shows("Connected & Authenticated"))
        }

    /** Each setup error exposes a way to retry or edit the pairing ticket. */
    @Test
    fun malformedTicketWrongTokenAndUnreachableAddressKeepTheWatcherInSetupWithRetry() =
        runTwoDeviceUiTest { guard, watch, guardController, _ ->
            guard.click("Guard this device")
            guard.await("Listening on")
            val pairing = assertNotNull(guardController.pairingDetails.value)
            watch.click("Watch the other device")
            watch.await("Enter Pairing Ticket")

            watch.type(TICKET_FIELD, "not-a-ticket")
            watch.click("Connect & Verify Peer")
            watch.await("Ticket error:")
            assertTrue(watch.shows("Enter Pairing Ticket"))

            val wrongToken = pairing.copy(token = PairingToken.generate())
            watch.type(TICKET_FIELD, wrongToken.toPairingTicket())
            watch.click("Connect & Verify Peer")
            watch.await("Authentication failed")
            guard.await("Peer rejected")
            assertTrue(watch.shows("Enter Pairing Ticket"))
            assertTrue(watch.shows("Retry Connection"))

            val closedPort = ServerSocket(0).use { it.localPort }
            watch.type(TICKET_FIELD, pairing.copy(port = closedPort).toPairingTicket())
            watch.click("Connect & Verify Peer")
            watch.await("Connection error:")
            assertTrue(watch.shows("Enter Pairing Ticket"))
            watch.click("Retry Connection")
            watch.await("Connection error:")

            watch.type(TICKET_FIELD, pairing.toPairingTicket())
            watch.click("Connect & Verify Peer")
            watch.await("Waiting for Guarded Device to Arm")
            watch.await("Connected & Authenticated")
            guard.await("Peer authenticated")
        }

    /** Losing the guard raises a watcher alarm and leaves remote disarm unconfirmed. */
    @Test
    fun watcherShowsDisconnectedLinkThenLinkLostAlarmWhenTheGuardedDeviceVanishes() =
        runTwoDeviceUiTest { guard, watch, guardController, _ ->
            pair(guard, watch, guardController)
            guard.click("3s")
            guard.type("Session PIN", "4826")
            guard.click("Start 3s Arming Countdown")
            watch.await("WATCHING — PEER ARMED")

            // The guarded device disappears without disarming.
            guardController.close()
            watch.await("Disconnected — attempting to reconnect")
            watch.await("Connection lost (missed heartbeats)", timeoutMillis = 20_000L)
            assertTrue(watch.shows("SIREN ALARM ACTIVE"))

            // Silencing the watcher is shown as unconfirmed because the guard never answered.
            watch.click("Silence Locally & Request Disarm")
            watch.await("Remote Disarm Unconfirmed")
            assertTrue(watch.shows("Resend Remote Disarm Request"))
        }

    private fun pair(
        guard: Pane,
        watch: Pane,
        guardController: AppSessionController,
    ) {
        guard.click("Guard this device")
        guard.await("Listening on")
        guard.click("Reveal Full Ticket")
        val ticket = assertNotNull(guardController.pairingDetails.value).toPairingTicket()
        guard.await(ticket)

        watch.click("Watch the other device")
        watch.type(TICKET_FIELD, ticket)
        watch.click("Connect & Verify Peer")
        watch.await("Waiting for Guarded Device to Arm")
        watch.await("Connected & Authenticated")
        guard.await("Peer authenticated")
    }

    private fun runTwoDeviceUiTest(
        block: ComposeUiTest.(
            guard: Pane,
            watch: Pane,
            guardController: AppSessionController,
            watchController: AppSessionController,
        ) -> Unit,
    ) = runDesktopComposeUiTest(WINDOW_WIDTH, WINDOW_HEIGHT) {
        val guardController =
            AppSessionController(
                sensors = SimulatedSensors().apply { setPower(true) },
                alarmPlayer = SilentAlarmPlayer,
                lanAddressProvider = { PairingDetails.DEFAULT_HOST },
                requestedServerPort = 0,
            )
        val watchController =
            AppSessionController(
                sensors = SimulatedSensors(),
                alarmPlayer = SilentAlarmPlayer,
                lanAddressProvider = { PairingDetails.DEFAULT_HOST },
            )
        try {
            setContent {
                Row(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.weight(1f).fillMaxHeight().testTag(GUARD_PANE)) {
                        App(controller = guardController)
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxHeight().testTag(WATCH_PANE)) {
                        App(controller = watchController)
                    }
                }
            }
            block(Pane(this, GUARD_PANE), Pane(this, WATCH_PANE), guardController, watchController)
        } finally {
            watchController.close()
            guardController.close()
        }
    }

    /** Scopes text-based actions to one device's half of the test window. */
    private class Pane(
        private val test: ComposeUiTest,
        private val tag: String,
    ) {
        private fun inPane(matcher: SemanticsMatcher): SemanticsMatcher = matcher and hasAnyAncestor(hasTestTag(tag))

        fun shows(text: String): Boolean =
            test
                .onAllNodes(inPane(hasText(text, substring = true)))
                .fetchSemanticsNodes()
                .isNotEmpty()

        fun await(
            text: String,
            timeoutMillis: Long = DEFAULT_WAIT_MILLIS,
        ) {
            test.waitUntilAtLeastOneExists(inPane(hasText(text, substring = true)), timeoutMillis)
        }

        fun click(text: String) {
            await(text)
            reveal(hasText(text))
            test.onNode(inPane(hasText(text))).performClick()
        }

        fun type(
            label: String,
            value: String,
        ) {
            await(label)
            reveal(hasText(label))
            test.onNode(inPane(hasText(label))).performTextReplacement(value)
        }

        private fun reveal(matcher: SemanticsMatcher) {
            val scrollable = inPane(matcher and hasAnyAncestor(hasScrollAction()))
            if (test.onAllNodes(scrollable).fetchSemanticsNodes().isNotEmpty()) {
                test.onNode(scrollable).performScrollTo()
            }
        }
    }

    private object SilentAlarmPlayer : AlarmPlayer {
        override fun start() = Unit

        override fun stop() = Unit
    }

    private companion object {
        const val GUARD_PANE = "guard-pane"
        const val WATCH_PANE = "watch-pane"
        const val TICKET_FIELD = "Ticket (host:port:key:token)"
        const val WINDOW_WIDTH = 1_200
        const val WINDOW_HEIGHT = 1_000
        const val DEFAULT_WAIT_MILLIS = 10_000L
    }
}
