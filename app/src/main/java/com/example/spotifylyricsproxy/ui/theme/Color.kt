package com.example.spotifylyricsproxy.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Acoustic teal/indigo Material 3 fallback palettes for API < 31 or when dynamic color is off.
val BrandLightColorScheme = lightColorScheme(
    primary = Color(0xFF006A5E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF9DF2E2),
    onPrimaryContainer = Color(0xFF00201B),
    secondary = Color(0xFF4A635E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCCE8E2),
    onSecondaryContainer = Color(0xFF06201C),
    tertiary = Color(0xFF436278),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC8E6FF),
    onTertiaryContainer = Color(0xFF001E30),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    surface = Color(0xFFF6FAF8),
    onSurface = Color(0xFF171D1C),
    onSurfaceVariant = Color(0xFF3F4946),
    surfaceDim = Color(0xFFD6DBD9),
    surfaceBright = Color(0xFFF6FAF8),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF0F5F3),
    surfaceContainer = Color(0xFFEAEFED),
    surfaceContainerHigh = Color(0xFFE4E9E7),
    surfaceContainerHighest = Color(0xFFDFE4E2),
    outline = Color(0xFF6F7976),
    outlineVariant = Color(0xFFBEC9C5),
    inverseSurface = Color(0xFF2C3230),
    inverseOnSurface = Color(0xFFEDF2F0),
    inversePrimary = Color(0xFF81D5C6),
    scrim = Color(0xFF000000)
)

val BrandDarkColorScheme = darkColorScheme(
    primary = Color(0xFF81D5C6),
    onPrimary = Color(0xFF003730),
    primaryContainer = Color(0xFF005046),
    onPrimaryContainer = Color(0xFF9DF2E2),
    secondary = Color(0xFFB1CCC6),
    onSecondary = Color(0xFF1C3530),
    secondaryContainer = Color(0xFF334B46),
    onSecondaryContainer = Color(0xFFCCE8E2),
    tertiary = Color(0xFFACC9E4),
    onTertiary = Color(0xFF123348),
    tertiaryContainer = Color(0xFF2B4A60),
    onTertiaryContainer = Color(0xFFC8E6FF),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    surface = Color(0xFF0F1413),
    onSurface = Color(0xFFDFE4E2),
    onSurfaceVariant = Color(0xFFBEC9C5),
    surfaceDim = Color(0xFF0F1413),
    surfaceBright = Color(0xFF343A39),
    surfaceContainerLowest = Color(0xFF0A0F0E),
    surfaceContainerLow = Color(0xFF171D1C),
    surfaceContainer = Color(0xFF1B2120),
    surfaceContainerHigh = Color(0xFF252B2A),
    surfaceContainerHighest = Color(0xFF303635),
    outline = Color(0xFF899390),
    outlineVariant = Color(0xFF3F4946),
    inverseSurface = Color(0xFFDFE4E2),
    inverseOnSurface = Color(0xFF2C3230),
    inversePrimary = Color(0xFF006A5E),
    scrim = Color(0xFF000000)
)

@Immutable
data class ExtendedColors(
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val info: Color,
    val onInfo: Color,
    val infoContainer: Color,
    val onInfoContainer: Color
)

val LightExtendedColors = ExtendedColors(
    success = Color(0xFF146C2E),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFFC4EED0),
    onSuccessContainer = Color(0xFF072711),
    warning = Color(0xFF9A5700),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFFDDB8),
    onWarningContainer = Color(0xFF321A00),
    info = Color(0xFF1A6585),
    onInfo = Color(0xFFFFFFFF),
    infoContainer = Color(0xFFC4E7FF),
    onInfoContainer = Color(0xFF001E2C)
)

val DarkExtendedColors = ExtendedColors(
    success = Color(0xFF8AE2A4),
    onSuccess = Color(0xFF003917),
    successContainer = Color(0xFF005324),
    onSuccessContainer = Color(0xFFA6F9BC),
    warning = Color(0xFFFFB96C),
    onWarning = Color(0xFF4B2800),
    warningContainer = Color(0xFF6B3B00),
    onWarningContainer = Color(0xFFFFDDB8),
    info = Color(0xFF8FCFF2),
    onInfo = Color(0xFF00344A),
    infoContainer = Color(0xFF004C6A),
    onInfoContainer = Color(0xFFC4E7FF)
)

val LocalExtendedColors = staticCompositionLocalOf { DarkExtendedColors }
