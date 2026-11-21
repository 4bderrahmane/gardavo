package com.gardavo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Colors
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Shapes
import androidx.compose.material.Surface
import androidx.compose.material.Typography
import androidx.compose.material.darkColors
import androidx.compose.material.lightColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gardavo.platform.ComposeSystemThemeSource
import com.gardavo.platform.SystemThemeSource
import com.gardavo.resources.Res
import com.gardavo.resources.lora_bold
import com.gardavo.resources.lora_medium
import com.gardavo.resources.lora_regular
import com.gardavo.resources.lora_semibold
import com.gardavo.session.Appearance
import org.jetbrains.compose.resources.Font

/** Semantic colors for one appearance. Status colors are reserved for state, never decoration. */
@Immutable
internal data class GardavoColors(
    val background: Color,
    val border: Color,
    val text: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val onDanger: Color,
)

private val LightPalette =
    GardavoColors(
        background = Color(0xFFFAF9F6),
        border = Color(0xFFE3E1DB),
        text = Color(0xFF1C1B19),
        textSecondary = Color(0xFF55534E),
        textMuted = Color(0xFF8A8780),
        success = Color(0xFF2E7D4F),
        warning = Color(0xFFA86200),
        danger = Color(0xFFC0362C),
        onDanger = Color(0xFFFFFFFF),
    )

private val DarkPalette =
    GardavoColors(
        background = Color(0xFF141413),
        border = Color(0xFF2E2D2A),
        text = Color(0xFFECEAE5),
        textSecondary = Color(0xFFA9A69F),
        textMuted = Color(0xFF75726B),
        success = Color(0xFF6BBF8A),
        warning = Color(0xFFE2A54A),
        danger = Color(0xFFE5675E),
        onDanger = Color(0xFFFFFFFF),
    )

private val LocalGardavoColors = staticCompositionLocalOf { LightPalette }

internal object GardavoTheme {
    val colors: GardavoColors
        @Composable
        @ReadOnlyComposable
        get() = LocalGardavoColors.current
}

private fun GardavoColors.toMaterial(dark: Boolean): Colors {
    // Ink on paper: the primary colour is the text colour, so focus rings and buttons stay monochrome.
    val base = if (dark) darkColors() else lightColors()
    return base.copy(
        primary = text,
        primaryVariant = text,
        secondary = text,
        secondaryVariant = text,
        background = background,
        surface = background,
        error = danger,
        onPrimary = background,
        onSecondary = background,
        onBackground = text,
        onSurface = text,
        onError = onDanger,
    )
}

private val GardavoShapes =
    Shapes(
        small = RoundedCornerShape(6.dp),
        medium = RoundedCornerShape(8.dp),
        large = RoundedCornerShape(8.dp),
    )

private fun gardavoTypography(lora: FontFamily): Typography =
    Typography(
        defaultFontFamily = lora,
        h3 = TextStyle(fontWeight = FontWeight.Medium, fontSize = 40.sp, lineHeight = 46.sp, letterSpacing = (-0.5).sp),
        h4 = TextStyle(fontWeight = FontWeight.Medium, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.3).sp),
        h5 = TextStyle(fontWeight = FontWeight.Medium, fontSize = 22.sp, lineHeight = 28.sp),
        h6 = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 24.sp),
        subtitle1 = TextStyle(fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 24.sp),
        subtitle2 = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
        body1 = TextStyle(fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
        body2 = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 21.sp),
        button = TextStyle(fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp),
        caption = TextStyle(fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp),
        overline = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp),
    )

/** Large figures for countdowns. Tabular digits keep the number from shifting as it changes. */
internal val CountdownTextStyle =
    TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 64.sp,
        lineHeight = 72.sp,
        letterSpacing = (-1).sp,
        fontFeatureSettings = "tnum, lnum",
    )

internal val CodeTextStyle =
    TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 13.sp,
        lineHeight = 19.sp,
    )

fun Appearance.isDark(systemPrefersDark: Boolean): Boolean =
    when (this) {
        Appearance.SYSTEM -> systemPrefersDark
        Appearance.LIGHT -> false
        Appearance.DARK -> true
    }

/** Resolves the owner's choice, following [systemTheme] when it can tell and Compose's own reading otherwise. */
@Composable
fun Appearance.isDark(systemTheme: SystemThemeSource = ComposeSystemThemeSource): Boolean {
    val reported by systemTheme.prefersDark.collectAsState()
    return isDark(systemPrefersDark = reported ?: isSystemInDarkTheme())
}

@Composable
fun GardavoTheme(
    modifier: Modifier = Modifier,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkPalette else LightPalette
    val lora =
        FontFamily(
            Font(Res.font.lora_regular, FontWeight.Normal),
            Font(Res.font.lora_medium, FontWeight.Medium),
            Font(Res.font.lora_semibold, FontWeight.SemiBold),
            Font(Res.font.lora_bold, FontWeight.Bold),
        )

    CompositionLocalProvider(LocalGardavoColors provides palette) {
        MaterialTheme(
            colors = remember(palette) { palette.toMaterial(darkTheme) },
            typography = remember(lora) { gardavoTypography(lora) },
            shapes = GardavoShapes,
        ) {
            Surface(modifier = modifier, color = palette.background, contentColor = palette.text) {
                // Edge-to-edge Android windows can overlap the system bars, cutout, and keyboard.
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .background(palette.background)
                            .windowInsetsPadding(WindowInsets.safeDrawing),
                ) {
                    content()
                }
            }
        }
    }
}

/** Deep red that keeps white text readable in both appearances. */
private val AlarmRed = Color(0xFFB42318)

@Composable
internal fun AlarmSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val white = GardavoTheme.colors.onDanger
    val alarm =
        GardavoTheme.colors.copy(
            background = AlarmRed,
            border = white.copy(alpha = 0.4f),
            text = white,
            textSecondary = white.copy(alpha = 0.85f),
            textMuted = white.copy(alpha = 0.65f),
            warning = white,
            danger = white,
            onDanger = AlarmRed,
        )
    CompositionLocalProvider(LocalGardavoColors provides alarm) {
        MaterialTheme(colors = remember(alarm) { alarm.toMaterial(dark = true) }) {
            Surface(modifier = modifier.fillMaxSize(), color = alarm.background, contentColor = alarm.text) {
                content()
            }
        }
    }
}
