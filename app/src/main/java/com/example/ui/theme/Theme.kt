package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val CyberVaultDarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = OnElectricCyan,
    primaryContainer = ElectricCyanContainer,
    onPrimaryContainer = OnElectricCyanContainer,
    secondary = CobaltPulse,
    onSecondary = OnCobaltPulse,
    secondaryContainer = CobaltPulseContainer,
    onSecondaryContainer = OnCobaltPulseContainer,
    tertiary = IsolationEmerald,
    onTertiary = OnIsolationEmerald,
    tertiaryContainer = IsolationEmeraldContainer,
    onTertiaryContainer = OnIsolationEmeraldContainer,
    error = AlertCrimson,
    onError = OnAlertCrimson,
    errorContainer = AlertCrimsonContainer,
    onErrorContainer = OnAlertCrimsonContainer,
    background = VaultObsidian,
    onBackground = VaultTextPrimary,
    surface = VaultSlate,
    onSurface = VaultTextPrimary,
    surfaceVariant = VaultSurfaceElevated,
    onSurfaceVariant = VaultTextSecondary,
    surfaceContainerLowest = VaultObsidian,
    surfaceContainerLow = VaultSlate,
    surfaceContainer = VaultSurfaceElevated,
    surfaceContainerHigh = VaultSurfaceHighest,
    outline = VaultOutline,
    outlineVariant = VaultOutlineBright
)

val JVirtuShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun JVirtuTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = CyberVaultDarkColorScheme,
        typography = JVirtuTypography,
        shapes = JVirtuShapes,
        content = content
    )
}
