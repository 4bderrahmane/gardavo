package com.gardavo.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedState

@Composable
fun CountdownScreen(
    state: GuardedState.Arming,
    currentTimeMillis: Long,
    config: GuardConfig,
    onCancelArming: () -> Unit,
) {
    val remainingMillis = (state.endsAt - currentTimeMillis).coerceAtLeast(0L)
    val progress = remainingMillis.toFloat() / config.countdownMillis.coerceAtLeast(1L).toFloat()

    // Back cancels while Cancel is offered. Once the baseline is being recorded, back cannot interrupt arming.
    SystemBackHandler { if (!state.snapshotRequested) onCancelArming() }

    ScreenColumn(centered = true) {
        Text(
            text = "Arming",
            style = MaterialTheme.typography.h4,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        CountdownDisplay(
            remainingMillis = remainingMillis,
            progress = progress,
            caption =
                if (state.snapshotRequested) {
                    "Recording the power and USB baseline…"
                } else {
                    "Step away from the device."
                },
        )
        if (!state.snapshotRequested) {
            SecondaryButton(text = "Cancel", onClick = onCancelArming, modifier = Modifier.fillMaxWidth())
        }
    }
}
