package com.example.playback

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger

/**
 * Exact 10-band EQ frequencies, presets, stereo crossfeed, reverb, tempo/pitch, and
 * spectrum state ported from upstream `ytm-rs` (`src/audio/eq.rs`, `stereo.rs`,
 * `reverb.rs`, `tempo.rs`, `spectrum.rs`).
 */
object EqConstants {
  val BANDS_HZ = floatArrayOf(
    31.25f, 62.5f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f,
  )
  val BAND_LABELS = listOf(
    "31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k",
  )
  const val MAX_DB = 12f
  const val SPECTRUM_BARS = 24
}

data class EqPreset(
  val name: String,
  val gainsDb: List<Float>,
)

val EQ_PRESETS: List<EqPreset> = listOf(
  EqPreset("Flat", listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
  EqPreset("Bass boost", listOf(6f, 5f, 4f, 2f, 0.5f, 0f, 0f, 0f, 0f, 0f)),
  EqPreset("Treble boost", listOf(0f, 0f, 0f, 0f, 0f, 0.5f, 2f, 4f, 5f, 6f)),
  EqPreset("Vocal", listOf(-2f, -2f, -1f, 0f, 2f, 3f, 3f, 2f, 0f, -1f)),
  EqPreset("Rock", listOf(4f, 3f, 2f, 0f, -1f, -1f, 1f, 2f, 3f, 4f)),
  EqPreset("Pop", listOf(-1f, 1f, 2f, 3f, 2f, 0f, -1f, -1f, 1f, 1f)),
  EqPreset("Electronic", listOf(5f, 4f, 1f, 0f, -2f, 0f, 1f, 2f, 4f, 5f)),
  EqPreset("Acoustic", listOf(3f, 3f, 2f, 1f, 1f, 1f, 2f, 3f, 2f, 2f)),
  EqPreset("Classical", listOf(3f, 2f, 1f, 0f, 0f, 0f, -1f, 1f, 2f, 3f)),
  EqPreset("Late night", listOf(5f, 4f, 2f, 0f, 0f, 0f, 0f, 1f, 3f, 4f)),
)

enum class CrossfeedLevel(
  val key: String,
  val label: String,
  val cutoffHz: Double,
  val feedDb: Double,
) {
  OFF("off", "Mati", 0.0, 0.0),
  LIGHT("light", "Ringan", 650.0, 9.5),
  MEDIUM("medium", "Sedang", 700.0, 6.0),
  STRONG("strong", "Kuat", 700.0, 4.5);

  companion object {
    fun fromKey(key: String?): CrossfeedLevel =
      entries.firstOrNull { it.key == key } ?: OFF
  }
}

enum class ReverbRoomPreset(
  val key: String,
  val label: String,
  val feedback: Double,
  val damp: Double,
) {
  ROOM("room", "Ruangan", 0.80, 0.35),
  HALL("hall", "Aula", 0.88, 0.25),
  BIG_HALL("big_hall", "Aula Besar", 0.93, 0.20);

  companion object {
    fun fromKey(key: String?): ReverbRoomPreset =
      entries.firstOrNull { it.key == key } ?: ROOM
  }
}

data class AudioFxSettings(
  val eqEnabled: Boolean = false,
  val gainsDb: List<Float> = List(10) { 0f },
  val noClip: Boolean = true,
  val crossfeed: CrossfeedLevel = CrossfeedLevel.OFF,
  val forceMono: Boolean = false,
  /** -100 (all left) to +100 (all right). */
  val balance: Int = 0,
  /** Playback speed multiplier, 0.5x..2.0x. */
  val speed: Float = 1.0f,
  /** Keep pitch while changing speed (time-stretch). */
  val keepPitch: Boolean = true,
  /** Transpose in semitones, -12..+12. */
  val pitchSemitones: Int = 0,
  /** Reverb mix amount, 0..100. */
  val reverbAmount: Int = 0,
  val reverbRoom: ReverbRoomPreset = ReverbRoomPreset.ROOM,
) {
  val activePresetName: String?
    get() = EQ_PRESETS.firstOrNull { preset ->
      preset.gainsDb.indices.all { i ->
        kotlin.math.abs(preset.gainsDb[i] - gainsDb.getOrElse(i) { 0f }) < 0.05f
      }
    }?.name
}

/**
 * Lock-free shared parameter holder + SharedPreferences persistence for
 * the DSP processor inside `PlaybackService`, plus the live spectrum bars.
 */
object AudioFxStore {
  private const val PREFS_NAME = "aeri_audio_fx"
  private const val KEY_EQ_ENABLED = "eq_enabled"
  private const val KEY_EQ_GAINS = "eq_gains"
  private const val KEY_EQ_NO_CLIP = "eq_no_clip"
  private const val KEY_CROSSFEED = "stereo_crossfeed"
  private const val KEY_MONO = "stereo_mono"
  private const val KEY_BALANCE = "stereo_balance"
  private const val KEY_SPEED = "tempo_speed"
  private const val KEY_KEEP_PITCH = "tempo_keep_pitch"
  private const val KEY_PITCH_SEMITONES = "tempo_pitch_semitones"
  private const val KEY_REVERB_AMOUNT = "reverb_amount"
  private const val KEY_REVERB_ROOM = "reverb_room"

  private val _settings = MutableStateFlow(AudioFxSettings())
  val settings: StateFlow<AudioFxSettings> = _settings.asStateFlow()

  private val _spectrum = MutableStateFlow(FloatArray(EqConstants.SPECTRUM_BARS))
  val spectrum: StateFlow<FloatArray> = _spectrum.asStateFlow()

  val version = AtomicInteger(1)

  @Volatile
  private var appContext: Context? = null

  fun init(context: Context) {
    if (appContext != null) return
    val ctx = context.applicationContext
    appContext = ctx
    val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val rawGains = prefs.getString(KEY_EQ_GAINS, null)
    val gains = rawGains
      ?.split(",")
      ?.mapNotNull { it.toFloatOrNull()?.coerceIn(-EqConstants.MAX_DB, EqConstants.MAX_DB) }
      ?.takeIf { it.size == 10 }
      ?: List(10) { 0f }

    _settings.value = AudioFxSettings(
      eqEnabled = prefs.getBoolean(KEY_EQ_ENABLED, false),
      gainsDb = gains,
      noClip = prefs.getBoolean(KEY_EQ_NO_CLIP, true),
      crossfeed = CrossfeedLevel.fromKey(prefs.getString(KEY_CROSSFEED, CrossfeedLevel.OFF.key)),
      forceMono = prefs.getBoolean(KEY_MONO, false),
      balance = prefs.getInt(KEY_BALANCE, 0).coerceIn(-100, 100),
      speed = prefs.getFloat(KEY_SPEED, 1.0f).coerceIn(0.5f, 2.0f),
      keepPitch = prefs.getBoolean(KEY_KEEP_PITCH, true),
      pitchSemitones = prefs.getInt(KEY_PITCH_SEMITONES, 0).coerceIn(-12, 12),
      reverbAmount = prefs.getInt(KEY_REVERB_AMOUNT, 0).coerceIn(0, 100),
      reverbRoom = ReverbRoomPreset.fromKey(prefs.getString(KEY_REVERB_ROOM, ReverbRoomPreset.ROOM.key)),
    )
    version.incrementAndGet()
  }

  fun update(transform: (AudioFxSettings) -> AudioFxSettings) {
    val next = transform(_settings.value).let { s ->
      s.copy(
        gainsDb = List(10) { i -> s.gainsDb.getOrElse(i) { 0f }.coerceIn(-EqConstants.MAX_DB, EqConstants.MAX_DB) },
        balance = s.balance.coerceIn(-100, 100),
        speed = s.speed.coerceIn(0.5f, 2.0f),
        pitchSemitones = s.pitchSemitones.coerceIn(-12, 12),
        reverbAmount = s.reverbAmount.coerceIn(0, 100),
      )
    }
    _settings.value = next
    version.incrementAndGet()
    persist(next)
  }

  fun setEqEnabled(enabled: Boolean) = update { it.copy(eqEnabled = enabled) }

  fun setNoClip(enabled: Boolean) = update { it.copy(noClip = enabled) }

  fun applyPreset(preset: EqPreset) = update {
    it.copy(
      eqEnabled = if (preset.name == "Flat") it.eqEnabled else true,
      gainsDb = preset.gainsDb.toList(),
    )
  }

  fun setBandGain(index: Int, db: Float) = update { current ->
    val next = current.gainsDb.toMutableList()
    if (index in next.indices) {
      next[index] = db.coerceIn(-EqConstants.MAX_DB, EqConstants.MAX_DB)
    }
    current.copy(eqEnabled = true, gainsDb = next)
  }

  fun setCrossfeed(level: CrossfeedLevel) = update { it.copy(crossfeed = level) }

  fun setForceMono(mono: Boolean) = update { it.copy(forceMono = mono) }

  fun setBalance(balance: Int) = update { it.copy(balance = balance.coerceIn(-100, 100)) }

  fun setSpeed(speed: Float) = update { it.copy(speed = speed.coerceIn(0.5f, 2.0f)) }

  fun setKeepPitch(keep: Boolean) = update { it.copy(keepPitch = keep) }

  fun setPitchSemitones(semitones: Int) = update {
    it.copy(pitchSemitones = semitones.coerceIn(-12, 12))
  }

  fun setReverbAmount(amount: Int) = update { it.copy(reverbAmount = amount.coerceIn(0, 100)) }

  fun setReverbRoom(room: ReverbRoomPreset) = update { it.copy(reverbRoom = room) }

  fun resetAll() = update { AudioFxSettings() }

  /** Called from the audio thread roughly every 40 ms. */
  fun publishSpectrum(bars: FloatArray) {
    _spectrum.value = bars
  }

  fun clearSpectrum() {
    _spectrum.value = FloatArray(EqConstants.SPECTRUM_BARS)
  }

  private fun persist(s: AudioFxSettings) {
    val prefs = appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) ?: return
    prefs.edit()
      .putBoolean(KEY_EQ_ENABLED, s.eqEnabled)
      .putString(KEY_EQ_GAINS, s.gainsDb.joinToString(",") { "%.2f".format(java.util.Locale.US, it) })
      .putBoolean(KEY_EQ_NO_CLIP, s.noClip)
      .putString(KEY_CROSSFEED, s.crossfeed.key)
      .putBoolean(KEY_MONO, s.forceMono)
      .putInt(KEY_BALANCE, s.balance)
      .putFloat(KEY_SPEED, s.speed)
      .putBoolean(KEY_KEEP_PITCH, s.keepPitch)
      .putInt(KEY_PITCH_SEMITONES, s.pitchSemitones)
      .putInt(KEY_REVERB_AMOUNT, s.reverbAmount)
      .putString(KEY_REVERB_ROOM, s.reverbRoom.key)
      .apply()
  }
}
