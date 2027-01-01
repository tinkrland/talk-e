package com.talke.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val Ink = Color(0xFF0C0D10)
private val Raised = Color(0xFF14161B)
private val Line = Color(0xFF23262E)
private val Mint = Color(0xFF7EE0C1)
private val MintDim = Color(0xFF2F6F5E)
private val Chalk = Color(0xFFE7E9EE)
private val Muted = Color(0xFF8B909D)
private val Alarm = Color(0xFFFF7A7A)

private val darkScheme = darkColorScheme(
    primary = Mint,
    onPrimary = Color(0xFF07110D),
    primaryContainer = MintDim,
    onPrimaryContainer = Chalk,
    secondary = Muted,
    background = Ink,
    onBackground = Chalk,
    surface = Raised,
    onSurface = Chalk,
    surfaceVariant = Color(0xFF1A1D23),
    onSurfaceVariant = Muted,
    outline = Line,
    error = Alarm,
)

private val lightScheme = lightColorScheme(
    primary = Color(0xFF1C7A63),
    onPrimary = Color.White,
    background = Color(0xFFF7F8FA),
    onBackground = Color(0xFF14161B),
    surface = Color.White,
    onSurface = Color(0xFF14161B),
)

private val talkeTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        letterSpacing = 0.8.sp,
    ),
)

@Composable
fun TalkeTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) darkScheme else lightScheme,
        typography = talkeTypography,
        content = content,
    )
}
