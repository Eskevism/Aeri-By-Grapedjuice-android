package com.example.playback

import android.media.audiofx.LoudnessEnhancer
import kotlin.math.roundToInt

/**
 * Applies YouTube Music `loudness_db` (relative to -14 LUFS) using Android's
 * platform `LoudnessEnhancer`. Clamps positive boost conservatively to prevent clipping.
 */
class LoudnessController {
  private var enhancer: LoudnessEnhancer? = null
  private var attachedSessionId: Int = 0

  fun attach(audioSessionId: Int) {
    if (audioSessionId <= 0 || audioSessionId == attachedSessionId) return
    release()
    attachedSessionId = audioSessionId
    enhancer = runCatching {
      LoudnessEnhancer(audioSessionId).apply { enabled = true }
    }.getOrNull()
  }

  fun applyLoudnessDb(loudnessDb: Float?) {
    val target = enhancer ?: return
    if (loudnessDb == null) {
      target.setTargetGain(0)
      return
    }
    // Upstream stores loudness relative to -14 LUFS; attenuate loud tracks, gentle boost max +6 dB.
    val adjustmentDb = (-loudnessDb).coerceIn(-12f, 6f)
    val millibels = (adjustmentDb * 100f).roundToInt()
    runCatching { target.setTargetGain(millibels) }
  }

  fun release() {
    runCatching { enhancer?.release() }
    enhancer = null
    attachedSessionId = 0
  }
}
