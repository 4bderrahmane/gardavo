package com.gardavo.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

internal enum class Tone {
    NEUTRAL,
    SUCCESS,
    WARNING,
    DANGER,
}

@Composable
internal fun Tone.color(): Color = when (this) {
    Tone.NEUTRAL -> GardavoTheme.colors.text
    Tone.SUCCESS -> GardavoTheme.colors.success
    Tone.WARNING -> GardavoTheme.colors.warning
    Tone.DANGER -> GardavoTheme.colors.danger
}

@Composable
internal fun Tone.inkColor(): Color = if (this == Tone.WARNING || this == Tone.DANGER) color() else GardavoTheme.colors.text
