package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

private val LanMirrorLightScheme = lightColorScheme(
    primary = LanMirrorColors.Mint,
    onPrimary = LanMirrorColors.Ink,
    primaryContainer = LanMirrorColors.MintSoft,
    onPrimaryContainer = LanMirrorColors.Ink,
    secondary = LanMirrorColors.Ink,
    onSecondary = LanMirrorColors.White,
    secondaryContainer = LanMirrorColors.AmberSurface,
    onSecondaryContainer = LanMirrorColors.TextPrimary,
    tertiary = LanMirrorColors.Amber,
    onTertiary = LanMirrorColors.Ink,
    background = LanMirrorColors.Paper,
    onBackground = LanMirrorColors.TextPrimary,
    surface = LanMirrorColors.White,
    onSurface = LanMirrorColors.TextPrimary,
    surfaceVariant = LanMirrorColors.Paper,
    onSurfaceVariant = LanMirrorColors.TextMuted,
    outline = LanMirrorColors.Line,
    error = LanMirrorColors.ErrorDot,
    onError = LanMirrorColors.White
)

@Composable
fun LanMirrorTheme(
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(
            colorScheme = LanMirrorLightScheme,
            typography = LanMirrorTypography,
            content = content
        )
    }
}
