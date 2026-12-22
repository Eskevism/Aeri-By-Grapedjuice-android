package com.example.ui.theme

import android.content.Context
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Font choices offered in Appearance settings (port of upstream theme font weights). */
enum class FontChoice(val key: String, val label: String) {
  SYSTEM("system", "Sistem"),
  POPPINS("poppins", "Poppins"),
  BEBAS("bebas", "Bebas Neue"),
  SERIF("serif", "Serif"),
  MONO("mono", "Monospace");

  companion object {
    fun fromKey(key: String?): FontChoice = entries.firstOrNull { it.key == key } ?: SYSTEM
  }
}

enum class ThemeMode(val key: String, val label: String) {
  SYSTEM("system", "Ikuti Sistem"),
  DARK("dark", "Gelap"),
  LIGHT("light", "Terang");

  companion object {
    fun fromKey(key: String?): ThemeMode = entries.firstOrNull { it.key == key } ?: DARK
  }
}

data class AccentPreset(val label: String, val argb: Long)

val ACCENT_PRESETS: List<AccentPreset> = listOf(
  AccentPreset("Aeri Coral", 0xFFFF4E45),
  AccentPreset("Rose", 0xFFF43F7F),
  AccentPreset("Violet", 0xFF8B5CF6),
  AccentPreset("Azure", 0xFF3B82F6),
  AccentPreset("Emerald", 0xFF10B981),
  AccentPreset("Amber", 0xFFF59E0B),
  AccentPreset("Cyan", 0xFF06B6D4),
  AccentPreset("Slate", 0xFF94A3B8),
)

/** User appearance settings persisted in SharedPreferences (upstream `theme_store.rs`). */
data class ThemeSettings(
  val accentArgb: Long = 0xFFFF4E45,
  val mode: ThemeMode = ThemeMode.DARK,
  val font: FontChoice = FontChoice.SYSTEM,
  val fontScale: Float = 1.0f,
  val cornerDp: Int = 16,
)

object ThemeStore {
  private const val PREFS_NAME = "aeri_theme"
  private const val KEY_ACCENT = "accent_argb"
  private const val KEY_MODE = "theme_mode"
  private const val KEY_FONT = "font_choice"
  private const val KEY_SCALE = "font_scale"
  private const val KEY_CORNER = "corner_dp"

  private val _settings = MutableStateFlow(ThemeSettings())
  val settings: StateFlow<ThemeSettings> = _settings.asStateFlow()

  @Volatile
  private var appContext: Context? = null

  fun init(context: Context) {
    if (appContext != null) return
    val ctx = context.applicationContext
    appContext = ctx
    val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    _settings.value = ThemeSettings(
      accentArgb = prefs.getLong(KEY_ACCENT, 0xFFFF4E45),
      mode = ThemeMode.fromKey(prefs.getString(KEY_MODE, ThemeMode.DARK.key)),
      font = FontChoice.fromKey(prefs.getString(KEY_FONT, FontChoice.SYSTEM.key)),
      fontScale = prefs.getFloat(KEY_SCALE, 1.0f).coerceIn(0.85f, 1.3f),
      cornerDp = prefs.getInt(KEY_CORNER, 16).coerceIn(4, 28),
    )
  }

  fun update(transform: (ThemeSettings) -> ThemeSettings) {
    val next = transform(_settings.value).let { s ->
      s.copy(
        fontScale = s.fontScale.coerceIn(0.85f, 1.3f),
        cornerDp = s.cornerDp.coerceIn(4, 28),
      )
    }
    _settings.value = next
    persist(next)
  }

  fun setAccent(argb: Long) = update { it.copy(accentArgb = argb) }
  fun setMode(mode: ThemeMode) = update { it.copy(mode = mode) }
  fun setFont(font: FontChoice) = update { it.copy(font = font) }
  fun setFontScale(scale: Float) = update { it.copy(fontScale = scale) }
  fun setCornerDp(dp: Int) = update { it.copy(cornerDp = dp) }
  fun reset() = update { ThemeSettings() }

  private fun persist(s: ThemeSettings) {
    val prefs = appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) ?: return
    prefs.edit()
      .putLong(KEY_ACCENT, s.accentArgb)
      .putString(KEY_MODE, s.mode.key)
      .putString(KEY_FONT, s.font.key)
      .putFloat(KEY_SCALE, s.fontScale)
      .putInt(KEY_CORNER, s.cornerDp)
      .apply()
  }
}

fun fontFamilyFor(choice: FontChoice): FontFamily = when (choice) {
  FontChoice.SYSTEM -> FontFamily.Default
  FontChoice.POPPINS -> FontFamily(
    Font(R.font.poppins_regular, FontWeight.Normal),
    Font(R.font.poppins_medium, FontWeight.Medium),
    Font(R.font.poppins_semibold, FontWeight.SemiBold),
    Font(R.font.poppins_bold, FontWeight.Bold),
  )
  FontChoice.BEBAS -> FontFamily(Font(R.font.bebas_neue, FontWeight.Normal))
  FontChoice.SERIF -> FontFamily.Serif
  FontChoice.MONO -> FontFamily.Monospace
}

/** Builds Material 3 typography using the chosen font family and scale factor. */
fun aeriTypography(choice: FontChoice, scale: Float): Typography {
  val family = fontFamilyFor(choice)
  fun TextStyle.styled(): TextStyle = copy(
    fontFamily = family,
    fontSize = fontSize * scale,
    lineHeight = if (lineHeight != TextUnit.Unspecified) lineHeight * scale else lineHeight,
  )
  val base = Typography()
  return Typography(
    displayLarge = base.displayLarge.styled(),
    displayMedium = base.displayMedium.styled(),
    displaySmall = base.displaySmall.styled(),
    headlineLarge = base.headlineLarge.styled(),
    headlineMedium = base.headlineMedium.styled(),
    headlineSmall = base.headlineSmall.styled(),
    titleLarge = base.titleLarge.styled(),
    titleMedium = base.titleMedium.styled(),
    titleSmall = base.titleSmall.styled(),
    bodyLarge = base.bodyLarge.styled(),
    bodyMedium = base.bodyMedium.styled(),
    bodySmall = base.bodySmall.styled(),
    labelLarge = base.labelLarge.styled(),
    labelMedium = base.labelMedium.styled(),
    labelSmall = base.labelSmall.styled(),
  )
}
