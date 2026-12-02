package com.gardavo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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

    BoxWithConstraints {
        val compact = maxHeight < FULL_PROMPT_HEIGHT
        ScreenColumn(centered = true) {
            if (compact) {
                CompactTriggerCountdown(state, currentTimeMillis, config)
            } else {
                TriggerCountdown(state, currentTimeMillis, config)
            }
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
}

@Composable
private fun TriggerCountdown(
    state: GuardedState.Suspicious,
    currentTimeMillis: Long,
    config: GuardConfig,
) {
    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = TITLE, style = MaterialTheme.typography.h4)
            Hint(state.reason.description)
        }
        CaptionedCountdownDial(
            deadlineMillis = state.deadline,
            totalMillis = config.graceMillis,
            currentTimeMillis = currentTimeMillis,
            caption = "until the siren starts",
            tone = Tone.DANGER,
        )
    }
}

@Composable
private fun CompactTriggerCountdown(
    state: GuardedState.Suspicious,
    currentTimeMillis: Long,
    config: GuardConfig,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CountdownDial(
            deadlineMillis = state.deadline,
            totalMillis = config.graceMillis,
            currentTimeMillis = currentTimeMillis,
            tone = Tone.DANGER,
            size = COMPACT_DIAL_SIZE,
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = TITLE, style = MaterialTheme.typography.h5)
            Hint(state.reason.description)
            Hint("The siren starts at zero.")
        }
    }
}

private const val TITLE = "Trigger detected"

/** The height the full-size prompt needs, with the line that reports a wrong PIN. */
private val FULL_PROMPT_HEIGHT = 620.dp
private val COMPACT_DIAL_SIZE = 96.dp
