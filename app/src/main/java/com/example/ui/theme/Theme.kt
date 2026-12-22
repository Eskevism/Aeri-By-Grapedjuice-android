package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private fun darkScheme(accent: Color) = darkColorScheme(
  primary = accent,
  onPrimary = Color.White,
  primaryContainer = lerp(ObsidianSurface, accent, 0.30f),
  onPrimaryContainer = lerp(Color.White, accent, 0.20f),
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

private fun lightScheme(accent: Color) = lightColorScheme(
  primary = lerp(accent, Color.Black, 0.15f),
  onPrimary = Color.White,
  primaryContainer = lerp(LightSurface, accent, 0.20f),
  onPrimaryContainer = lerp(TextPrimaryLight, accent, 0.55f),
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

@Composable
fun MyApplicationTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  dynamicColor: Boolean = false,
  settings: ThemeSettings? = null,
  content: @Composable () -> Unit,
) {
  val stored by ThemeStore.settings.collectAsStateWithLifecycle()
  val current = settings ?: stored
  val dark = when (current.mode) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> darkTheme
  }
  val accent = Color(current.accentArgb)
  val colorScheme = if (dark) darkScheme(accent) else lightScheme(accent)
  val radius = current.cornerDp
  val shapes = Shapes(
    small = RoundedCornerShape((radius - 6).coerceAtLeast(4).dp),
    medium = RoundedCornerShape(radius.dp),
    large = RoundedCornerShape((radius + 8).dp),
  )

  MaterialTheme(
    colorScheme = colorScheme,
    typography = aeriTypography(current.font, current.fontScale),
    shapes = shapes,
    content = content,
  )
}
