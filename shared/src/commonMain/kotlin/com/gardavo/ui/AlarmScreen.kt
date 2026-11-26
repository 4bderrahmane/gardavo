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
import com.gardavo.engine.Role
import com.gardavo.engine.TriggerReason

@Composable
fun AlarmScreen(
    role: Role = Role.GUARDED,
    reason: TriggerReason = TriggerReason.INPUT,
    audioAvailable: Boolean = true,
    peerConnected: Boolean = true,
    onSubmitPin: (String) -> Unit = {},
    onRequestDisarm: () -> Unit = {},
    canDisarmPeer: Boolean = true,
) {
    // Only the alarm's own controls leave it, so back cannot hide a siren that is still sounding.
    SystemBackHandler {}

    AlarmSurface {
        ScreenColumn(centered = true) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text = ALARM_TITLE, style = MaterialTheme.typography.h3)
                Text(text = reason.description(), style = MaterialTheme.typography.body1)
                if (!audioAvailable) Hint("No audio output on this device. The alarm is visual only.")
            }
            when (role) {
                Role.GUARDED -> GuardedAlarmActions(reason = reason, onSubmitPin = onSubmitPin)
                Role.WATCHER -> WatcherAlarmActions(peerConnected, canDisarmPeer, onRequestDisarm)
            }
        }
    }
}

@Composable
private fun GuardedAlarmActions(
    reason: TriggerReason,
    onSubmitPin: (String) -> Unit,
) {
    var pinInput by rememberSaveable(reason) { mutableStateOf("") }
    var attempted by rememberSaveable(reason) { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(reason) {
        runCatching { focusRequester.requestFocus() }
    }

    fun submit() {
        // The runtime leaves this screen on a correct PIN, so any attempt still shown here was wrong.
        attempted = true
        val candidate = pinInput.trim()
        pinInput = ""
        if (candidate.isNotEmpty()) onSubmitPin(candidate)
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PinField(
            value = pinInput,
            onValueChange = { pinInput = it },
            label = "Disarm PIN",
            onDone = ::submit,
            modifier = Modifier.focusRequester(focusRequester),
        )
        if (attempted) Hint("Incorrect PIN. The alarm is still on.")
        PrimaryButton(text = "Disarm and silence", onClick = ::submit)
    }
}

@Composable
private fun WatcherAlarmActions(
    peerConnected: Boolean,
    canDisarmPeer: Boolean,
    onRequestDisarm: () -> Unit,
) {
    val (explanation, action) =
        when {
            !canDisarmPeer -> {
                "The manual heartbeat timer ran out before the guard announced a session." to "Silence"
            }

            peerConnected -> {
                "This silences the watcher and sends an encrypted disarm request to the guard." to
                    "Silence and disarm guard"
            }

            else -> {
                "The guard is unreachable. This silences the watcher; the disarm stays unconfirmed until " +
                    "the guard answers." to "Silence and request disarm"
            }
        }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Hint(explanation)
        PrimaryButton(text = action, onClick = onRequestDisarm)
    }
}

internal const val ALARM_TITLE = "Alarm"
