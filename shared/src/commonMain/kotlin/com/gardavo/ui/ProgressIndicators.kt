package com.gardavo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
internal fun ThinProgress(
    progress: Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    LinearProgressIndicator(
        progress = progress.coerceIn(0f, 1f),
        color = color,
        backgroundColor = GardavoTheme.colors.border,
        modifier = modifier.fillMaxWidth().height(2.dp),
    )
}

@Composable
internal fun CountdownDisplay(
    remainingMillis: Long,
    progress: Float,
    caption: String,
    tone: Tone = Tone.NEUTRAL,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = formatRemainingSeconds(remainingMillis),
            style = MaterialTheme.typography.h3.merge(COUNTDOWN_TEXT_STYLE),
            color = tone.color(),
        )
        ThinProgress(progress = progress, color = tone.color())
        Hint(text = caption, textAlign = TextAlign.Center)
    }
}
