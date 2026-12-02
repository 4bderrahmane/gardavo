package com.gardavo.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedState
import com.gardavo.engine.TriggerReason
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class CountdownDialUITest {
    @Test
    fun theArmingDialCountsDownTheWholeSecondsLeft() = runDesktopComposeUiTest {
        var now by mutableLongStateOf(10_000L)
        setContent {
            GardavoTheme {
                CountdownScreen(GuardedState.Arming(endsAt = 20_000L), now, GuardConfig(), onCancelArming = {})
            }
        }

        onNodeWithContentDescription("10 seconds left").assertExists()
        now = 12_700L
        onNodeWithContentDescription("8 seconds left").assertExists()
        now = 19_400L
        onNodeWithContentDescription("1 second left").assertExists()
    }

    @Test
    fun thePinPromptShowsTheGraceWindowOnTheSameDial() = runDesktopComposeUiTest {
        setContent {
            GardavoTheme {
                GracePinScreen(
                    GuardedState.Suspicious(TriggerReason.POWER_CHANGED, deadline = 15_000L),
                    11_800L,
                    GuardConfig(),
                    onSubmitPin = {},
                )
            }
        }

        onNodeWithContentDescription("4 seconds left").assertExists()
    }
}
