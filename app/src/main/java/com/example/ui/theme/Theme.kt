package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val PrismDarkColorScheme = darkColorScheme(
    primary = PrismCyan,
    onPrimary = PrismObsidian,
    primaryContainer = PrismCyanMuted,
    onPrimaryContainer = PrismCyan,
    secondary = PrismViolet,
    onSecondary = Color.White,
    secondaryContainer = PrismVioletMuted,
    onSecondaryContainer = Color(0xFFD8B4FE),
    tertiary = PrismEmerald,
    onTertiary = PrismObsidian,
    tertiaryContainer = PrismEmeraldMuted,
    onTertiaryContainer = PrismEmerald,
    background = PrismObsidian,
    onBackground = PrismTextPrimary,
    surface = PrismObsidianSurface,
    onSurface = PrismTextPrimary,
    surfaceVariant = PrismObsidianElevated,
    onSurfaceVariant = PrismTextSecondary,
    outline = PrismObsidianBorder,
    outlineVariant = Color(0xFF1E293B),
    error = PrismCoral,
    onError = Color.White,
    errorContainer = PrismCoralMuted,
    onErrorContainer = PrismCoral
)

private val PrismLightColorScheme = lightColorScheme(
    primary = PrismLightCyan,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDF3FF),
    onPrimaryContainer = Color(0xFF003554),
    secondary = PrismLightViolet,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEDE9FE),
    onSecondaryContainer = Color(0xFF4C1D95),
    tertiary = Color(0xFF059669),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD1FAE5),
    onTertiaryContainer = Color(0xFF065F46),
    background = PrismLightBg,
    onBackground = PrismLightTextPrimary,
    surface = PrismLightSurface,
    onSurface = PrismLightTextPrimary,
    surfaceVariant = PrismLightElevated,
    onSurfaceVariant = PrismLightTextSecondary,
    outline = PrismLightBorder,
    outlineVariant = Color(0xFFE2E8F0),
    error = Color(0xFFE11D48),
    onError = Color.White,
    errorContainer = Color(0xFFFFE4E6),
    onErrorContainer = Color(0xFF9F1239)
)

val PrismShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun PrismTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) PrismDarkColorScheme else PrismLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = PrismShapes,
        content = content
    )
}
