package com.gardavo.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedState
import com.gardavo.engine.TriggerReason
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class GracePinScreenUITest {
    @Test
    fun thePinFieldTakesFocusWhenThePromptOpens() {
        for (height in listOf(PHONE_HEIGHT, HEIGHT_ABOVE_KEYBOARD)) {
            runPrompt(height) { onNode(hasSetTextAction()).assertIsFocused() }
        }
    }

    private fun runPrompt(height: Dp, block: ComposeUiTest.() -> Unit) = runDesktopComposeUiTest(PHONE_WIDTH, PHONE_HEIGHT.value.toInt()) {
        setContent {
            Box(modifier = Modifier.fillMaxWidth().height(height)) {
                GardavoTheme {
                    GracePinScreen(
                        state = GuardedState.Suspicious(TriggerReason.POWER_CHANGED, deadline = 15_000L),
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
        const val PHONE_WIDTH = 360
        val PHONE_HEIGHT = 740.dp
        val HEIGHT_ABOVE_KEYBOARD = 360.dp
    }
}
