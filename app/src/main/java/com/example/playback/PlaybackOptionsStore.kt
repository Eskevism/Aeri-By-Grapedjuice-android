package com.example.playback

import android.content.Context
import android.content.SharedPreferences

/** Playback transition options shared by the service and the UI. */
object PlaybackOptionsStore {
  private const val PREFS = "aeri_playback_options"
  private const val KEY_CROSSFADE_MS = "crossfade_ms"
  private const val KEY_GAPLESS = "gapless"

  private lateinit var prefs: SharedPreferences
  private var loaded = false

  fun init(context: Context) {
    if (loaded) return
    prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    loaded = true
  }

  /** Crossfade duration in milliseconds; 0 turns it off. */
  fun crossfadeMs(): Long = if (loaded) prefs.getLong(KEY_CROSSFADE_MS, 0L) else 0L

  fun setCrossfadeMs(ms: Long) {
    if (loaded) prefs.edit().putLong(KEY_CROSSFADE_MS, ms.coerceIn(0L, 12_000L)).apply()
  }

  fun gapless(): Boolean = if (loaded) prefs.getBoolean(KEY_GAPLESS, true) else true

  fun setGapless(on: Boolean) {
    if (loaded) prefs.edit().putBoolean(KEY_GAPLESS, on).apply()
  }
}
