package com.gardavo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
internal fun Hint(
    text: String,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.body2,
        color = GardavoTheme.colors.textSecondary,
        textAlign = textAlign,
    )
}

@Composable
internal fun StatusLine(text: String, tone: Tone) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(tone)
        Text(
            text = text,
            style = MaterialTheme.typography.body2,
            color = if (tone == Tone.DANGER || tone == Tone.WARNING) tone.color() else GardavoTheme.colors.text,
        )
    }
}

@Composable
internal fun StatusDot(tone: Tone) {
    val color = if (tone == Tone.NEUTRAL) GardavoTheme.colors.textMuted else tone.color()
    Spacer(
        modifier = Modifier
            .size(7.dp)
            .clip(CircleShape)
            .background(color),
    )
}

@Composable
internal fun ErrorText(
    text: String,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.body2,
        color = GardavoTheme.colors.danger,
        textAlign = textAlign,
    )
}
