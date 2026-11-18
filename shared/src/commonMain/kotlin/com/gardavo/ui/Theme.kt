package com.gardavo.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.darkColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

private val GardavoColors =
    darkColors(
        primary = Color(0xFF38BDF8),
        primaryVariant = Color(0xFF0284C7),
        secondary = Color(0xFF34D399),
        secondaryVariant = Color(0xFF059669),
        background = Color(0xFF0F172A),
        surface = Color(0xFF1E293B),
        error = Color(0xFFF87171),
        onPrimary = Color(0xFF082F49),
        onSecondary = Color(0xFF022C22),
        onBackground = Color(0xFFF8FAFC),
        onSurface = Color(0xFFF1F5F9),
        onError = Color(0xFF450A0A),
    )

/** Applies the app palette and safe drawing insets on both platforms. */
@Composable
fun GardavoTheme(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    MaterialTheme(colors = GardavoColors) {
        Surface(
            modifier = modifier,
            color = MaterialTheme.colors.background,
            contentColor = MaterialTheme.colors.onBackground,
        ) {
            // Edge-to-edge Android windows can overlap the system bars, cutout, and keyboard.
            Box(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                content()
            }
        }
    }
}
