package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val AeriDarkColorScheme = darkColorScheme(
  primary = CoralPrimary,
  onPrimary = OnCoralPrimary,
  primaryContainer = CoralPrimaryContainer,
  onPrimaryContainer = OnCoralContainer,
  secondary = MistSecondary,
  secondaryContainer = MistSecondaryContainer,
  tertiary = AmberTertiary,
  background = ObsidianBg,
  onBackground = TextPrimaryDark,
  surface = ObsidianSurface,
  onSurface = TextPrimaryDark,
  surfaceVariant = ObsidianSurfaceHigh,
  onSurfaceVariant = TextSecondaryDark,
  outline = ObsidianOutline,
)

private val AeriLightColorScheme = lightColorScheme(
  primary = CoralPrimaryLight,
  onPrimary = OnCoralPrimary,
  primaryContainer = CoralContainerLight,
  onPrimaryContainer = CoralPrimaryContainer,
  secondary = TextSecondaryLight,
  tertiary = AmberTertiary,
  background = LightBg,
  onBackground = TextPrimaryLight,
  surface = LightSurface,
  onSurface = TextPrimaryLight,
  surfaceVariant = LightSurfaceHigh,
  onSurfaceVariant = TextSecondaryLight,
  outline = LightOutline,
)

private val AeriShapes = Shapes(
  small = RoundedCornerShape(10.dp),
  medium = RoundedCornerShape(16.dp),
  large = RoundedCornerShape(24.dp),
)

@Composable
fun MyApplicationTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  // Default to Aeri's signature obsidian & coral palette rather than generic wallpaper hues
  dynamicColor: Boolean = false,
  content: @Composable () -> Unit,
) {
  val colorScheme = when {
    dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
      val context = LocalContext.current
      if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    darkTheme -> AeriDarkColorScheme
    else -> AeriLightColorScheme
  }

  MaterialTheme(
    colorScheme = colorScheme,
    typography = Typography,
    shapes = AeriShapes,
    content = content,
  )
}
