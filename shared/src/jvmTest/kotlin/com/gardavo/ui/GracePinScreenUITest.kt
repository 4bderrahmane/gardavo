package com.gardavo.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedState
import com.gardavo.engine.TriggerReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class GracePinScreenUITest {
    @Test
    fun thePinFieldTakesFocusWhenThePromptOpens() {
        for (height in listOf(PHONE_HEIGHT, HEIGHT_ABOVE_KEYBOARD)) {
            runPrompt(height) { onNode(hasSetTextAction()).assertIsFocused() }
        }
    }

    @Test
    fun everythingFitsAboveAPhoneKeyboardEvenAfterAWrongPin() {
        for (reason in TriggerReason.entries) {
            runPrompt(HEIGHT_ABOVE_KEYBOARD, reason) {
                onNodeWithText(DISARM).performClick()

                onNodeWithText("Incorrect PIN", substring = true).assertExists()
                assertTrue(onNodeWithText("Trigger detected").getBoundsInRoot().top >= 0.dp, "$reason")
                assertTrue(onNodeWithText(DISARM).getBoundsInRoot().bottom <= HEIGHT_ABOVE_KEYBOARD, "$reason")
            }
        }
    }

    @Test
    fun openingTheKeyboardShrinksTheDialAndKeepsTheTypedPinAndItsFocus() {
        var height by mutableStateOf(PHONE_HEIGHT)
        runPrompt(height = { height }) {
            assertEquals(224.dp, dialHeight())
            onNode(hasSetTextAction()).performTextInput("48")

            height = HEIGHT_ABOVE_KEYBOARD
            waitForIdle()
            assertEquals(96.dp, dialHeight())
            onNode(hasSetTextAction()).assertIsFocused().assertTextContains("48")
        }
    }

    private fun ComposeUiTest.dialHeight(): Dp = onNodeWithContentDescription("4 seconds left").getBoundsInRoot().height

    private fun runPrompt(
        height: Dp,
        reason: TriggerReason = TriggerReason.POWER_CHANGED,
        block: ComposeUiTest.() -> Unit,
    ) = runPrompt({ height }, reason, block)

    private fun runPrompt(
        height: () -> Dp,
        reason: TriggerReason = TriggerReason.POWER_CHANGED,
        block: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(PHONE_WIDTH, PHONE_HEIGHT.value.toInt()) {
        setContent {
            Box(modifier = Modifier.fillMaxWidth().height(height())) {
                GardavoTheme {
                    GracePinScreen(
                        state = GuardedState.Suspicious(reason, deadline = 15_000L),
                        currentTimeMillis = 11_800L,
                        config = GuardConfig(),
                        onSubmitPin = {},
                    )
                }
            }
        }
        waitForIdle()
        block()
    }

    private companion object {
        const val DISARM = "Disarm"
        const val PHONE_WIDTH = 360
        val PHONE_HEIGHT = 740.dp
        val HEIGHT_ABOVE_KEYBOARD = 360.dp
    }
}
