package com.ahuman.assistant.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// A restrained, premium palette: deep evergreen + warm paper, no gradients.
private val Evergreen = Color(0xFF134E3A)
private val EvergreenLight = Color(0xFF1F6F5C)
private val EvergreenContainer = Color(0xFFCDE8DC)
private val OnEvergreenContainer = Color(0xFF0A2E22)
private val Paper = Color(0xFFF7F5EF)
private val PaperSurface = Color(0xFFFFFDF8)
private val Ink = Color(0xFF16211D)
private val InkMuted = Color(0xFF5A6862)
private val OutlineSoft = Color(0xFFC9D1CC)
private val Amber = Color(0xFFB4690E)
private val AmberContainer = Color(0xFFFFE3C2)

private val LightColors = lightColorScheme(
    primary = Evergreen,
    onPrimary = Color.White,
    primaryContainer = EvergreenContainer,
    onPrimaryContainer = OnEvergreenContainer,
    secondary = Color(0xFF4B6359),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6E6DC),
    onSecondaryContainer = Color(0xFF0E211A),
    tertiary = Amber,
    onTertiary = Color.White,
    tertiaryContainer = AmberContainer,
    onTertiaryContainer = Color(0xFF3A2200),
    background = Paper,
    onBackground = Ink,
    surface = PaperSurface,
    onSurface = Ink,
    surfaceVariant = Color(0xFFE7ECE7),
    onSurfaceVariant = InkMuted,
    outline = OutlineSoft,
    outlineVariant = Color(0xFFDCE3DE),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8FD3B8),
    onPrimary = Color(0xFF003825),
    primaryContainer = Color(0xFF1A4F3E),
    onPrimaryContainer = Color(0xFFCDE8DC),
    secondary = Color(0xFFB2CCC0),
    onSecondary = Color(0xFF1D352C),
    secondaryContainer = Color(0xFF334B42),
    onSecondaryContainer = Color(0xFFCDE8DC),
    tertiary = Color(0xFFF2BD7B),
    onTertiary = Color(0xFF432B00),
    tertiaryContainer = Color(0xFF5F4100),
    onTertiaryContainer = Color(0xFFFFE3C2),
    background = Color(0xFF0F1512),
    onBackground = Color(0xFFE3EAE5),
    surface = Color(0xFF141B18),
    onSurface = Color(0xFFE3EAE5),
    surfaceVariant = Color(0xFF26302B),
    onSurfaceVariant = Color(0xFFB9C5BF),
    outline = Color(0xFF44514A),
    outlineVariant = Color(0xFF2C3833),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
)

private val AppTypography = Typography(
    headlineMedium = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
)

@Composable
fun AHumanTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = AppTypography,
        content = content,
    )
}
