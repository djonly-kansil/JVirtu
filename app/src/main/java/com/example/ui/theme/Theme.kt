package com.example.ui.theme

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

private val JVirtuDarkColorScheme = darkColorScheme(
  primary = SkyPrimary,
  onPrimary = SkyOnPrimary,
  primaryContainer = SkyContainer,
  onPrimaryContainer = SkyOnContainer,
  secondary = SlateSecondary,
  onSecondary = SlateOnSecondary,
  secondaryContainer = SlateContainer,
  onSecondaryContainer = SlateOnContainer,
  tertiary = IndigoTertiary,
  onTertiary = IndigoOnTertiary,
  background = ObsidianBg,
  onBackground = TextPrimary,
  surface = ConsoleSurface,
  onSurface = TextPrimary,
  surfaceVariant = ConsoleSurfaceHigh,
  onSurfaceVariant = TextSecondary,
  surfaceContainerLow = ConsoleSurface,
  surfaceContainer = ConsoleSurfaceHigh,
  surfaceContainerHigh = ConsoleSurfaceHighest,
  outline = ConsoleOutline,
  outlineVariant = ConsoleOutlineSubtle,
  error = StatusBlocked,
)

@Composable
fun JVirtuTheme(
  dynamicAccent: Boolean = false,
  content: @Composable () -> Unit,
) {
  val context = LocalContext.current
  val colorScheme = if (dynamicAccent && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    val dyn = dynamicDarkColorScheme(context)
    JVirtuDarkColorScheme.copy(
      primary = dyn.primary,
      onPrimary = dyn.onPrimary,
      primaryContainer = dyn.primaryContainer,
      onPrimaryContainer = dyn.onPrimaryContainer,
      tertiary = dyn.tertiary,
    )
  } else {
    JVirtuDarkColorScheme
  }

  MaterialTheme(
    colorScheme = colorScheme,
    typography = Typography,
    content = content,
  )
}
