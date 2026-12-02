package com.gardavo.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedState
import com.gardavo.engine.Role
import com.gardavo.engine.TriggerReason
import com.gardavo.engine.WatcherState
import com.gardavo.platform.NoOpAlarmPlayer
import com.gardavo.sensors.SimulatedSensors
import com.gardavo.session.AppSessionController
import com.gardavo.transport.PairingDetails
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class SystemBackUITest {
    @Test
    fun backOnTheHomeScreenIsLeftToThePlatform() = runAppWithBack { back, _ ->
        await(GUARD_OPTION)
        back.press()

        assertEquals(1, back.unhandledPresses)
        await(GUARD_OPTION)
    }

    @Test
    fun backClosesSettingsAndReturnsHome() = runAppWithBack { back, _ ->
        onNodeWithContentDescription(SETTINGS_LABEL).performClick()
        await("Restore defaults")
        back.press()

        await(GUARD_OPTION)
        assertEquals(0, back.unhandledPresses)
    }

    @Test
    fun backFromSettingsSavesARelayAddressThatParsesAndDropsOneThatDoesNot() = runAppWithBack { back, controller ->
        fun typeRelayAddressAndGoBack(address: String) {
            onNodeWithContentDescription(SETTINGS_LABEL).performClick()
            await("Relay address")
            onNodeWithText("Relay address").performTextReplacement(address)
            back.press()
            await(GUARD_OPTION)
        }

        typeRelayAddressAndGoBack("wss://relay.example.org")
        assertEquals("wss://relay.example.org", controller.relayEndpoint.value.address)
        typeRelayAddressAndGoBack("wss://relay example")
        assertEquals("wss://relay.example.org", controller.relayEndpoint.value.address)
        assertEquals(0, back.unhandledPresses)
    }

    @Test
    fun backFromCodeEntryReturnsHome() = runAppWithBack { back, _ ->
        onNodeWithText("Enter a pairing code").performClick()
        await("Pair with a code")
        back.press()

        await(GUARD_OPTION)
        assertEquals(0, back.unhandledPresses)
    }

    @Test
    fun backAndTheBackArrowBothLeaveGuardSetupForHome() = runAppWithBack { back, controller ->
        onNodeWithText(GUARD_OPTION).performClick()
        await("Set up the guard")
        back.press()
        await(GUARD_OPTION)
        assertNull(controller.selectedRole.value)

        onNodeWithText(GUARD_OPTION).performClick()
        await("Set up the guard")
        onNodeWithContentDescription(BACK_LABEL).performClick()
        await(GUARD_OPTION)
        assertNull(controller.selectedRole.value)
        assertEquals(0, back.unhandledPresses)
    }

    @Test
    fun backDuringTheCountdownCancelsArming() = runScreenWithBack { back ->
        var cancelled = 0
        back.setContent {
            CountdownScreen(GuardedState.Arming(endsAt = 10_000L), 0L, GuardConfig(), onCancelArming = { cancelled++ })
        }
        back.press()

        assertEquals(1, cancelled)
    }

    @Test
    fun backWhileTheBaselineIsRecordedDoesNotCancelArming() = runScreenWithBack { back ->
        var cancelled = 0
        back.setContent {
            CountdownScreen(
                GuardedState.Arming(endsAt = 0L, snapshotRequested = true),
                0L,
                GuardConfig(),
                onCancelArming = { cancelled++ },
            )
        }
        back.press()

        assertEquals(0, cancelled)
        assertEquals(0, back.unhandledPresses)
    }

    @Test
    fun backOnTheArmedScreenCountsAsTouchingItInsteadOfLeaving() = runScreenWithBack { back ->
        var touches = 0
        back.setContent { ArmedScreen(onInteraction = { touches++ }) }
        back.press()

        assertEquals(1, touches)
        assertEquals(0, back.unhandledPresses)
    }

    @Test
    fun backCannotLeaveThePinPromptOrEitherAlarm() = runScreenWithBack { back ->
        var screen by mutableIntStateOf(0)
        back.setContent {
            when (screen) {
                0 -> GracePinScreen(GuardedState.Suspicious(TriggerReason.MOTION, deadline = 10_000L), 0L, GuardConfig()) {}
                1 -> AlarmScreen(role = Role.GUARDED, reason = TriggerReason.MOTION)
                else -> AlarmScreen(role = Role.WATCHER, reason = TriggerReason.LINK_LOST)
            }
        }
        for (next in 0..2) {
            screen = next
            waitForIdle()
            back.press()
        }

        assertEquals(0, back.unhandledPresses)
    }

    @Test
    fun backLeavesAWatcherThatIsNotWatchingYet() = runScreenWithBack { back ->
        var left = 0
        back.setContent { WatchingScreen(WatcherState.NotWatching, 0L, GuardConfig(), onBack = { left++ }) }
        back.press()

        assertEquals(1, left)
    }

    @Test
    fun backNeverStopsARunningWatchAndIsLeftToThePlatform() = runScreenWithBack { back ->
        var left = 0
        back.setContent {
            WatchingScreen(WatcherState.Watching(lastHeartbeatAt = 0L), 0L, GuardConfig(), onBack = { left++ })
        }
        back.press()

        assertEquals(0, left)
        assertEquals(1, back.unhandledPresses)
    }

    /** Stands in for the platform: presses back the way Android's button and the desktop's Esc key do. */
    private class SystemBack(
        private val test: ComposeUiTest,
    ) {
        var unhandledPresses = 0
            private set

        private val dispatcher = NavigationEventDispatcher(onBackCompletedFallback = { unhandledPresses++ })
        private val input = DirectNavigationEventInput().also(dispatcher::addInput)
        private val owner =
            object : NavigationEventDispatcherOwner {
                override val navigationEventDispatcher = dispatcher
            }

        fun setContent(content: @Composable () -> Unit) = test.setContent {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner) {
                GardavoTheme(darkTheme = false) { content() }
            }
        }

        fun press() {
            test.runOnIdle { input.backCompleted() }
            test.waitForIdle()
        }
    }

    private fun runScreenWithBack(block: ComposeUiTest.(SystemBack) -> Unit) =
        runDesktopComposeUiTest(WINDOW_WIDTH, WINDOW_HEIGHT) { block(SystemBack(this)) }

    private fun runAppWithBack(block: ComposeUiTest.(SystemBack, AppSessionController) -> Unit) =
        runDesktopComposeUiTest(WINDOW_WIDTH, WINDOW_HEIGHT) {
            val controller =
                AppSessionController(
                    sensors = SimulatedSensors(),
                    alarmPlayer = NoOpAlarmPlayer,
                    lanAddressProvider = { PairingDetails.DEFAULT_HOST },
                    requestedServerPort = 0,
                )
            try {
                val back = SystemBack(this)
                back.setContent { App(controller = controller) }
                block(back, controller)
            } finally {
                controller.close()
            }
        }

    private fun ComposeUiTest.await(text: String) {
        waitUntilAtLeastOneExists(hasText(text) or hasContentDescription(text), WAIT_MILLIS)
    }

    private companion object {
        const val GUARD_OPTION = "Guard this device"
        const val WINDOW_WIDTH = 480
        const val WINDOW_HEIGHT = 1600
        const val WAIT_MILLIS = 5_000L
    }
}
