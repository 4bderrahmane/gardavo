package com.gardavo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedState

/** Accepts PIN attempts during the grace window. A wrong PIN leaves the original deadline in force. */
@Composable
fun GracePinScreen(
    state: GuardedState.Suspicious,
    currentTimeMillis: Long,
    config: GuardConfig,
    onSubmitPin: (String) -> Unit,
) {
    var pinInput by rememberSaveable(state.deadline) { mutableStateOf("") }
    var attempted by rememberSaveable(state.deadline) { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    fun submit() {
        // The runtime leaves this screen on a correct PIN, so any attempt still shown here was wrong.
        attempted = true
        val candidate = pinInput.trim()
        pinInput = ""
        if (candidate.isNotEmpty()) onSubmitPin(candidate)
    }

    // Only the PIN leaves this prompt.
    SystemBackHandler {}

    ScreenColumn(centered = true) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = "Trigger detected", style = MaterialTheme.typography.h4)
            Hint(state.reason.description)
        }
        CaptionedCountdownDial(
            deadlineMillis = state.deadline,
            totalMillis = config.graceMillis,
            currentTimeMillis = currentTimeMillis,
            caption = "until the siren starts",
            tone = Tone.DANGER,
        )
        PinField(
            value = pinInput,
            onValueChange = { pinInput = it },
            label = "Disarm PIN",
            onDone = ::submit,
            isError = attempted,
            modifier = Modifier.focusRequester(focusRequester),
        )
        // The column composes its content during layout, so an effect outside it would run before the field exists.
        LaunchedEffect(state.deadline) { focusRequester.requestFocus() }
        if (attempted) ErrorText("Incorrect PIN. The countdown continues.")
        PrimaryButton(text = "Disarm", onClick = ::submit)
    }
}
