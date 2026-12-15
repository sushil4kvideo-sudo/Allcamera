package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val CreamBrownLightColorScheme = lightColorScheme(
    primary = EspressoBrown,
    onPrimary = EspressoOnPrimary,
    primaryContainer = LatteContainer,
    onPrimaryContainer = EspressoOnContainer,
    secondary = SageOliveSecondary,
    onSecondary = SageOnSecondary,
    secondaryContainer = SageContainer,
    onSecondaryContainer = SageOnContainer,
    tertiary = CaramelTertiary,
    onTertiary = CaramelOnTertiary,
    tertiaryContainer = CaramelContainer,
    onTertiaryContainer = CaramelOnContainer,
    background = CreamBackground,
    onBackground = EspressoInk,
    surface = WarmCardWhite,
    onSurface = EspressoInk,
    surfaceVariant = OatSurface,
    onSurfaceVariant = CocoaMuted,
    surfaceContainerLow = CreamBackground,
    surfaceContainer = OatSurface,
    surfaceContainerHigh = OatSurfaceHigh,
    outline = LatteBorder,
    outlineVariant = LatteDivider,
    error = TerracottaError,
    onError = Color.White,
    errorContainer = TerracottaContainer,
    onErrorContainer = TerracottaOnContainer
)

private val EspressoDarkColorScheme = darkColorScheme(
    primary = WarmLattePrimaryDark,
    onPrimary = WarmLatteOnPrimaryDark,
    primaryContainer = WarmLatteContainerDark,
    onPrimaryContainer = WarmLatteOnContainerDark,
    secondary = SageSecondaryDark,
    onSecondary = SageOnSecondaryDark,
    secondaryContainer = SageContainerDark,
    onSecondaryContainer = SageOnContainerDark,
    tertiary = CaramelTertiaryDark,
    onTertiary = CaramelOnTertiaryDark,
    tertiaryContainer = CaramelContainerDark,
    onTertiaryContainer = CaramelOnContainerDark,
    background = DarkEspressoBg,
    onBackground = CreamTextDark,
    surface = DarkRoastSurface,
    onSurface = CreamTextDark,
    surfaceVariant = DarkRoastSurfaceVariant,
    onSurfaceVariant = LatteTextMutedDark,
    surfaceContainerHigh = DarkRoastSurfaceHigh,
    outline = DarkCocoaOutline,
    error = CoralErrorDark,
    onError = Color(0xFF420A07),
    errorContainer = CoralContainerDark,
    onErrorContainer = CoralOnContainerDark
)

val DroidSpaceShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun DroidSpaceTheme(
    darkTheme: Boolean = false,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> EspressoDarkColorScheme
        else -> CreamBrownLightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = DroidSpaceTypography,
        shapes = DroidSpaceShapes,
        content = content
    )
}
