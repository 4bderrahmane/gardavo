package com.gardavo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.Card
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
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
    val remainingMillis = (state.deadline - currentTimeMillis).coerceAtLeast(0L)
    val totalMillis = config.graceMillis.coerceAtLeast(1L)
    val progress = (remainingMillis.toFloat() / totalMillis.toFloat()).coerceIn(0f, 1f)

    var pinInput by rememberSaveable(state.deadline) { mutableStateOf("") }
    var showPin by rememberSaveable { mutableStateOf(false) }
    var attemptedWrongPin by rememberSaveable(state.deadline) { mutableStateOf(false) }

    Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
            elevation = 8.dp,
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "Trigger Detected — Enter PIN",
                    style = MaterialTheme.typography.h5,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colors.error,
                )
                Text(
                    text = "Reason: ${state.reason.description()}",
                    style = MaterialTheme.typography.subtitle1,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "Siren starts in ${formatRemainingSeconds(remainingMillis)}",
                    style = MaterialTheme.typography.h4,
                    fontWeight = FontWeight.Bold,
                )
                LinearProgressIndicator(
                    progress = progress,
                    color = MaterialTheme.colors.error,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { pinInput = it },
                    label = { Text("Disarm PIN") },
                    singleLine = true,
                    visualTransformation =
                        if (showPin) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                    trailingIcon = {
                        TextButton(onClick = { showPin = !showPin }) {
                            Text(if (showPin) "Hide" else "Show")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (attemptedWrongPin) {
                    Text(
                        text = "Incorrect PIN — the grace countdown has not been extended.",
                        color = MaterialTheme.colors.error,
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                    )
                }
                Button(
                    onClick = {
                        val candidate = pinInput.trim()
                        if (candidate.isNotEmpty()) {
                            attemptedWrongPin = true
                            pinInput = ""
                            onSubmitPin(candidate)
                        } else {
                            attemptedWrongPin = true
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Disarm Guard")
                }
            }
        }
    }
}
