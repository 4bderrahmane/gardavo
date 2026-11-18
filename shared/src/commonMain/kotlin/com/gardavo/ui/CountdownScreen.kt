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
import androidx.compose.material.Card
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedState

/** Shows the time until the runtime's arming deadline and lets the owner cancel the countdown. */
@Composable
fun CountdownScreen(
    state: GuardedState.Arming,
    currentTimeMillis: Long,
    config: GuardConfig,
    onCancelArming: () -> Unit,
) {
    val remainingMillis = (state.endsAt - currentTimeMillis).coerceAtLeast(0L)
    val totalMillis = config.countdownMillis.coerceAtLeast(1L)
    val progress = (remainingMillis.toFloat() / totalMillis.toFloat()).coerceIn(0f, 1f)

    Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
            elevation = 6.dp,
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "Arming Guard",
                    style = MaterialTheme.typography.h5,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colors.primary,
                )
                Text(
                    text = formatRemainingSeconds(remainingMillis),
                    style = MaterialTheme.typography.h3,
                    fontWeight = FontWeight.Bold,
                )
                LinearProgressIndicator(
                    progress = progress,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text =
                        if (state.snapshotRequested) {
                            "Capturing baseline power and peripheral snapshot…"
                        } else {
                            "Step away from the device before the countdown reaches zero."
                        },
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                )
                if (!state.snapshotRequested) {
                    OutlinedButton(
                        onClick = onCancelArming,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Cancel Countdown")
                    }
                }
            }
        }
    }
}
