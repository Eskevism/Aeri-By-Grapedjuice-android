package com.example.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.util.ArrayDeque
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt

/**
 * Real-time audio DSP for Media3/ExoPlayer, ported 1:1 from upstream `ytm-rs/src/audio/`:
 * - `eq.rs`: 10-band peaking EQ with Välimäki/Liski least-squares fitting, headroom
 *   computation (`headroom_db`), denormal-safe biquads and a glide state machine
 *   (level down -> filters move -> settle -> level up) so changes never click.
 * - `stereo.rs`: Bauer/libbs2b crossfeed presets, mono fold-down and constant-power
 *   balance with glide and idle bypass.
 * - `reverb.rs`: Freeverb (8 damped combs + 4 all-passes per side, spread 23).
 * - `limiter.rs`: look-ahead brick-wall limiter at -1 dBFS (0.891), 2 ms look-ahead,
 *   100 ms release, monotonic peak deque and `boost()` support.
 * - `spectrum.rs`: 24-band log-spaced spectrum analyzer (40 Hz..16 kHz, 1024-frame
 *   windows, fast attack / slow release smoothing).
 */
@OptIn(UnstableApi::class)
class AeriAudioProcessor : BaseAudioProcessor() {
  private var sampleRate = 48_000.0
  private var channelCount = 2
  private var isFloatPcm = false
  private var seenVersion = -1

  private var eq = EqEngine(48_000.0, 2)
  private var stereo = StereoEngine(48_000)
  private var reverb = ReverbEngine(48_000)
  private var limiter = LimiterEngine(48_000, 2, true)
  private var spectrum = SpectrumEngine(48_000, 2)
  private var frameBuf = DoubleArray(2)

  override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
    if (
      inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
      inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
    ) {
      throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
    }
    sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(1).toDouble()
    channelCount = inputAudioFormat.channelCount.coerceAtLeast(1)
    isFloatPcm = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
    eq = EqEngine(sampleRate, channelCount)
    stereo = StereoEngine(inputAudioFormat.sampleRate.coerceAtLeast(1))
    reverb = ReverbEngine(inputAudioFormat.sampleRate.coerceAtLeast(1))
    limiter = LimiterEngine(inputAudioFormat.sampleRate, channelCount, true)
    spectrum = SpectrumEngine(inputAudioFormat.sampleRate, channelCount)
    frameBuf = DoubleArray(channelCount)
    seenVersion = -1
    syncParams(snap = true)
    return inputAudioFormat
  }

  override fun onFlush() {
    resetEngines()
    seenVersion = -1
    syncParams(snap = true)
  }

  override fun onReset() {
    resetEngines()
    seenVersion = -1
  }

  private fun resetEngines() {
    eq.resetState()
    stereo.resetDelays()
    reverb.resetDelays()
    limiter.reset()
    spectrum.reset()
    AudioFxStore.clearSpectrum()
  }

  override fun queueInput(inputBuffer: ByteBuffer) {
    val currentVersion = AudioFxStore.version.get()
    if (currentVersion != seenVersion) {
      syncParams(snap = false)
    }

    val remaining = inputBuffer.remaining()
    if (remaining == 0) return

    val out = replaceOutputBuffer(remaining)
    val chCount = channelCount
    val frame = frameBuf

    if (isFloatPcm) {
      val frameBytes = chCount * 4
      val frames = remaining / frameBytes
      for (f in 0 until frames) {
        for (c in 0 until chCount) frame[c] = inputBuffer.float.toDouble()
        processFrame(frame)
        for (c in 0 until chCount) {
          out.putFloat(frame[c].coerceIn(-1.0, 1.0).toFloat())
        }
      }
      while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
    } else {
      val frameBytes = chCount * 2
      val frames = remaining / frameBytes
      for (f in 0 until frames) {
        for (c in 0 until chCount) frame[c] = inputBuffer.short.toDouble() / 32768.0
        processFrame(frame)
        for (c in 0 until chCount) {
          val s = (frame[c].coerceIn(-1.0, 1.0) * 32767.0).roundToInt().toShort()
          out.putShort(s)
        }
      }
      while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
    }
    out.flip()
  }

  private fun processFrame(frame: DoubleArray) {
    // 1. Equalizer (all channels).
    eq.processFrame(frame)

    // 2. Stereo crossfeed / mono / balance (front left+right only).
    stereo.processFrame(frame)

    // 3. Freeverb (front pair).
    reverb.processFrame(frame)

    // 4. Look-ahead limiter. A stage that boosts (balance, crossfeed) asks it to stay
    //    on until those peaks are out of the look-ahead.
    if (stereo.boosts()) limiter.boost()
    for (c in frame.indices) {
      frame[c] = limiter.process(frame[c], c)
    }

    // 5. Spectrum analyzer on the final signal.
    spectrum.pushFrame(frame)
  }

  private fun syncParams(snap: Boolean) {
    seenVersion = AudioFxStore.version.get()
    val s = AudioFxStore.settings.value
    eq.readSettings(seenVersion, s, snap)
    stereo.setSettings(s.crossfeed, s.forceMono, s.balance, snap)
    reverb.setSettings(s.reverbAmount, s.reverbRoom, snap)
    // The limiter is always on (like upstream): it holds peaks at -1 dBFS and changes
    // nothing below the ceiling. `noClip` only adds the EQ's headroom attenuation.
    limiter.setEnabled(true)
  }
}

// ---------------------------------------------------------------------------------------
// eq.rs
// ---------------------------------------------------------------------------------------

private class EqCoefs(
  val b0: Double = 1.0,
  val b1: Double = 0.0,
  val b2: Double = 0.0,
  val a1: Double = 0.0,
  val a2: Double = 0.0,
) {
  /** |H|^2 at `phi` = 4 sin^2(w/2), in the form that stays accurate down low. */
  fun power(phi: Double): Double {
    fun half(b0: Double, b1: Double, b2: Double): Double {
      val sum = b0 + b1 + b2
      return sum * sum - phi * (b0 * b1 + b1 * b2 + 4.0 * b0 * b2) + phi * phi * b0 * b2
    }
    return half(b0, b1, b2) / half(1.0, a1, a2)
  }

  companion object {
    val IDENTITY = EqCoefs()
  }
}

private object EqMath {
  val BANDS = doubleArrayOf(31.25, 62.5, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)
  const val MAX_DB = 12.0
  const val Q = 1.0
  const val PROTOTYPE_DB = 17.0
  const val SLIDER_WEIGHT = 30.0
  const val CAP = 3.0 * MAX_DB

  fun bandsAt(rate: Double): Int = BANDS.count { it < rate * 0.45 }

  fun design(i: Int, db: Double, rate: Double): EqCoefs {
    if (i >= bandsAt(rate)) return EqCoefs.IDENTITY
    val a = 10.0.pow(db / 40.0)
    val w0 = 2.0 * PI * BANDS[i] / rate
    val sinW = sin(w0)
    val cosW = cos(w0)
    val alpha = if (sinW == 0.0) {
      0.0
    } else {
      sinW * sinh(asinh(1.0 / (2.0 * Q)) * w0 / sinW)
    }
    val a0 = 1.0 + alpha / a
    return EqCoefs(
      b0 = (1.0 + alpha * a) / a0,
      b1 = -2.0 * cosW / a0,
      b2 = (1.0 - alpha * a) / a0,
      a1 = -2.0 * cosW / a0,
      a2 = (1.0 - alpha / a) / a0,
    )
  }

  fun designAll(gains: DoubleArray, rate: Double): Array<EqCoefs> =
    Array(10) { i -> design(i, gains[i], rate) }

  fun phi(f: Double, rate: Double): Double {
    val s = sin(PI * f / rate)
    return 4.0 * s * s
  }

  fun curveDb(coefs: Array<EqCoefs>, f: Double, rate: Double): Double {
    val phi = phi(f, rate)
    var product = 1.0
    for (c in coefs) product *= c.power(phi)
    return 10.0 * log10(product)
  }

  /** Least-squares graphic-EQ fit (Välimäki & Liski 2017). */
  fun fit(sliders: DoubleArray, rate: Double): DoubleArray {
    val n = bandsAt(rate)
    if (sliders.all { it == 0.0 } || n == 0) return DoubleArray(10)
    val at = DoubleArray(10) { PROTOTYPE_DB }
    val out = DoubleArray(10)
    for (round in 0 until 3) {
      val a = Array(10) { DoubleArray(10) }
      val b = DoubleArray(10)
      val coefs = Array(10) { m -> design(m, at[m], rate) }
      val points = 2 * n - 1
      for (k in 0 until points) {
        val i = k / 2
        val j = (k + 1) / 2
        val f = sqrt(BANDS[i] * BANDS[j])
        val t = (sliders[i] + sliders[j]) / 2.0
        val w = if (k % 2 == 0) SLIDER_WEIGHT else 1.0
        val phi = phi(f, rate)
        val row = DoubleArray(10)
        for (m in 0 until n) {
          row[m] = 10.0 * log10(coefs[m].power(phi)) / at[m]
        }
        for (i2 in 0 until n) {
          b[i2] += w * row[i2] * t
          for (j2 in 0 until n) {
            a[i2][j2] += w * row[i2] * row[j2]
          }
        }
      }
      val x = solve(a, b, n)
      for (m in 0 until n) {
        out[m] = x[m].coerceIn(-CAP, CAP)
        at[m] = abs(x[m]).coerceIn(1.0, CAP)
      }
    }
    return out
  }

  /** `a x = b` for the first `n` rows by elimination with partial pivoting. */
  private fun solve(aIn: Array<DoubleArray>, bIn: DoubleArray, n: Int): DoubleArray {
    val a = Array(10) { i -> aIn[i].copyOf() }
    val b = bIn.copyOf()
    for (c in 0 until n) {
      var p = c
      for (i in c + 1 until n) {
        if (abs(a[i][c]) > abs(a[p][c])) p = i
      }
      val tmpRow = a[c]; a[c] = a[p]; a[p] = tmpRow
      val tmpB = b[c]; b[c] = b[p]; b[p] = tmpB
      for (r in c + 1 until n) {
        val k = a[r][c] / a[c][c]
        for (x in c until n) a[r][x] -= k * a[c][x]
        b[r] -= k * b[c]
      }
    }
    val x = DoubleArray(10)
    for (c in n - 1 downTo 0) {
      var sum = b[c]
      for (j in c + 1 until n) sum -= a[c][j] * x[j]
      x[c] = sum / a[c][c]
    }
    return x
  }

  /** How far to turn everything down so the loudest point of the curve stays under 0 dB. */
  fun headroomDb(gains: DoubleArray, rate: Double): Double {
    val coefs = designAll(gains, rate)
    fun db(f: Double): Double = curveDb(coefs, f, rate)
    val grid = DoubleArray(241) { k -> 10.0 * (rate / 20.0).pow(k / 240.0) }
    fun around(k: Int): Double {
      var lo = grid[if (k > 0) k - 1 else 0]
      var hi = grid[min(k + 1, 240)]
      repeat(40) {
        val a = lo + (hi - lo) / 3.0
        val b = hi - (hi - lo) / 3.0
        if (db(a) < db(b)) lo = a else hi = b
      }
      return max(db(lo), db(grid[k]))
    }
    val dbs = DoubleArray(241) { k -> db(grid[k]) }
    var peak = max(db(0.0), 0.0)
    for (k in 0..240) {
      val risingInto = k == 0 || dbs[k - 1] < dbs[k]
      val fallsAfter = k == 240 || dbs[k + 1] <= dbs[k]
      if (risingInto && fallsAfter) {
        peak = max(peak, around(k))
      }
      peak = max(peak, dbs[k])
    }
    return if (peak > 0.0) -(peak + 0.1) else 0.0
  }

  fun lerp(a: Double, b: Double, t: Double): Double = if (t >= 1.0) b else a + (b - a) * t
}

private class EqEngine(private val rate: Double, channels: Int) {
  private val block: Long = max((rate / BLOCKS_PER_SEC).roundToLong(), 1L)
  private var seen = 0
  private var from = DoubleArray(10)
  private var fromPre = 0.0
  private var target = DoubleArray(10)
  private var targetPre = 0.0
  private var floor = 0.0
  private var down = 0L
  private var moving = 0L
  private var step = 0L
  private var steps = 0L
  private var gains = DoubleArray(10)
  private var pre = 0.0
  private var preGain = 1.0
  private var preRamp = 0.0
  private var coefs = Array(10) { EqCoefs.IDENTITY }
  private val state = Array(channels.coerceAtLeast(1)) { Array(10) { DoubleArray(2) } }
  private var frame = 0L
  private var active = false

  init {
    snapshotCurrent()
  }

  private fun snapshotCurrent() {
    // A stream opened mid-song starts at the settings, not gliding up to them.
    step = steps
    gains = target.copyOf()
    pre = targetPre
    preGain = 10.0.pow(pre / 20.0)
    preRamp = 0.0
    coefs = EqMath.designAll(gains, rate)
    active = gains.any { it != 0.0 } || pre != 0.0
  }

  fun resetState() {
    for (c in state.indices) {
      for (b in 0 until 10) {
        state[c][b][0] = 0.0
        state[c][b][1] = 0.0
      }
    }
    frame = 0
  }

  fun readSettings(version: Int, s: AudioFxSettings, snap: Boolean) {
    read(version, s)
    if (snap) snapshotCurrent()
  }

  private fun read(version: Int, s: AudioFxSettings) {
    seen = version
    val sliders = if (s.eqEnabled) {
      DoubleArray(10) { i -> s.gainsDb.getOrElse(i) { 0f }.toDouble().coerceIn(-EqMath.MAX_DB, EqMath.MAX_DB) }
    } else {
      DoubleArray(10)
    }
    val noClip = s.noClip
    target = EqMath.fit(sliders, rate)
    targetPre = if (noClip) EqMath.headroomDb(target, rate) else 0.0
    from = gains.copyOf()
    fromPre = pre
    var far = 0.0
    for (i in 0 until 10) far = max(far, abs(target[i] - from[i]))
    floor = min(fromPre, targetPre)
    if (noClip) {
      var minPartway = targetPre
      for (k in 1..7) {
        val midway = DoubleArray(10) { i -> EqMath.lerp(from[i], target[i], k / 8.0) }
        minPartway = min(minPartway, EqMath.headroomDb(midway, rate))
      }
      val room = minPartway - min(far * 0.06, 1.0)
      floor = min(floor, room)
    }
    fun dbSteps(db: Double): Long = ceil(db / STEP_DB).toLong().coerceAtLeast(0L)
    down = dbSteps(fromPre - floor)
    moving = ceil(far / MOVE_DB).toLong().coerceAtLeast(0L)
    step = 0
    steps = down + moving + SETTLE + dbSteps(targetPre - floor)
  }

  private fun update(version: Int?, settings: AudioFxSettings?) {
    if (preRamp != 0.0) {
      preGain = 10.0.pow(pre / 20.0)
      preRamp = 0.0
    }
    if (version != null && settings != null && version != seen) {
      read(version, settings)
    }
    if (step < steps) {
      step += 1
      fun along(start: Long, len: Long): Double =
        if (step >= start + len) 1.0 else max(step - start, 0L).toDouble() / max(len, 1L).toDouble()
      val t = along(down, moving)
      for (i in 0 until 10) {
        val g = EqMath.lerp(from[i], target[i], t)
        if (g != gains[i]) {
          gains[i] = g
          coefs[i] = EqMath.design(i, g, rate)
        }
      }
      val preNow = if (step <= down) {
        EqMath.lerp(fromPre, floor, along(0, down))
      } else {
        EqMath.lerp(
          floor,
          targetPre,
          along(down + moving + SETTLE, steps - down - moving - SETTLE),
        )
      }
      if (preNow != pre) {
        pre = preNow
        preRamp = (10.0.pow(pre / 20.0) - preGain) / block.toDouble()
      }
      active = true
    }
    if (active) {
      var ringing = false
      for (chState in state) {
        for (band in chState) {
          for (k in 0 until 2) {
            if (abs(band[k]) < 1e-20) band[k] = 0.0
            if (abs(band[k]) > 1e-9) ringing = true
          }
        }
      }
      if (!ringing && step == steps && pre == 0.0 && preRamp == 0.0 && gains.all { it == 0.0 }) {
        active = false
        for (chState in state) {
          for (band in chState) {
            band[0] = 0.0
            band[1] = 0.0
          }
        }
      }
    }
  }

  fun processFrame(frameIn: DoubleArray) {
    for (ch in frameIn.indices) {
      if (ch == 0) {
        if (frame % block == 0L) {
          update(null, null)
        }
        frame += 1
        preGain += preRamp
      }
      if (!active) continue
      if (ch >= state.size) continue
      val chState = state[ch]
      var x = frameIn[ch] * preGain
      for (i in 0 until 10) {
        val d = chState[i]
        if (gains[i] == 0.0 && d[0] == 0.0 && d[1] == 0.0) continue
        val c = coefs[i]
        // Transposed direct form II.
        val y = c.b0 * x + d[0]
        d[0] = c.b1 * x - c.a1 * y + d[1]
        d[1] = c.b2 * x - c.a2 * y
        x = y
      }
      if (!x.isFinite()) {
        for (band in chState) {
          band[0] = 0.0
          band[1] = 0.0
        }
        frameIn[ch] = 0.0
      } else {
        frameIn[ch] = x
      }
    }
  }

  companion object {
    const val BLOCKS_PER_SEC = 1500.0
    const val STEP_DB = 0.25
    const val MOVE_DB = 0.05
    const val SETTLE = 75L
  }
}

// ---------------------------------------------------------------------------------------
// stereo.rs
// ---------------------------------------------------------------------------------------

private class CrossfeedCoefs(cut: Double, feedDb: Double, rate: Double) {
  val a0Lo: Double
  val b1Lo: Double
  val a0Hi: Double
  val a1Hi: Double
  val b1Hi: Double
  val gain: Double

  init {
    val loDb = feedDb * -5.0 / 6.0 - 3.0
    val hiDb = feedDb / 6.0 - 3.0
    val gLo = 10.0.pow(loDb / 20.0)
    val gHi = 1.0 - 10.0.pow(hiDb / 20.0)
    val cutHi = cut * 2.0.pow((loDb - 20.0 * log10(gHi)) / 12.0)
    val xLo = exp(-2.0 * PI * cut / rate)
    val xHi = exp(-2.0 * PI * cutHi / rate)
    a0Lo = gLo * (1.0 - xLo)
    b1Lo = xLo
    a0Hi = 1.0 - gHi * (1.0 - xHi)
    a1Hi = -xHi
    b1Hi = xHi
    gain = 1.0 / (1.0 - gHi + gLo)
  }
}

private class StereoEngine(rateHz: Int) {
  private val rate: Double = rateHz.coerceAtLeast(1).toDouble()
  private val step: Double = 1.0 / max(rate * RAMP_MS / 1000.0, 1.0)
  private var wantCrossfeed: CrossfeedLevel = CrossfeedLevel.OFF
  private var wantMono = false
  private var wantBalance = 0
  private var crossfeed: CrossfeedLevel = CrossfeedLevel.OFF
  private var coefs: CrossfeedCoefs? = null
  private val lo = DoubleArray(2)
  private val hi = DoubleArray(2)
  private val last = DoubleArray(2)
  private var mix = 0.0
  private var mono = 0.0
  private var pan = 0.0
  private val gains = doubleArrayOf(1.0, 1.0)
  private var idle = false

  fun resetDelays() {
    lo.fill(0.0); hi.fill(0.0); last.fill(0.0)
  }

  fun setSettings(crossfeed: CrossfeedLevel, mono: Boolean, balance: Int, snap: Boolean) {
    if (wantCrossfeed != crossfeed || wantMono != mono || wantBalance != balance) {
      wantCrossfeed = crossfeed
      wantMono = mono
      wantBalance = balance.coerceIn(-100, 100)
      idle = false
    }
    if (snap) {
      read()
      setCrossfeed()
      val (m, mo, p) = targets()
      mix = m; this.mono = mo; pan = p
      updateGains()
      glide()
    }
  }

  private fun read() {
    idle = false
  }

  private fun setCrossfeed() {
    crossfeed = wantCrossfeed
    coefs = when (crossfeed) {
      CrossfeedLevel.OFF -> null
      else -> CrossfeedCoefs(crossfeed.cutoffHz, crossfeed.feedDb, rate)
    }
    resetDelays()
  }

  private fun targets(): Triple<Double, Double, Double> {
    val mixTarget = coefs != null && crossfeed == wantCrossfeed && !wantMono
    return Triple(
      if (mixTarget) 1.0 else 0.0,
      if (wantMono) 1.0 else 0.0,
      wantBalance / 100.0,
    )
  }

  fun boosts(): Boolean = !idle && (mix > 0.0 || pan != 0.0)

  private fun updateGains() {
    if (pan == 0.0) {
      gains[0] = 1.0; gains[1] = 1.0
      return
    }
    val t = (pan.coerceIn(-1.0, 1.0) + 1.0) * (PI / 4.0)
    gains[0] = max(0.0, sqrt(2.0) * cos(t))
    gains[1] = sqrt(2.0) * sin(t)
  }

  private fun glide() {
    if (mix == 0.0 && crossfeed != wantCrossfeed) setCrossfeed()
    val (wantMix, wantMonoV, wantPan) = targets()
    mix = stepToward(mix, wantMix, step)
    mono = stepToward(mono, wantMonoV, step)
    if (pan != wantPan) {
      pan = stepToward(pan, wantPan, step * 2.0)
      updateGains()
    }
    if (mix == 0.0) resetDelays()
    val neutral = wantCrossfeed == CrossfeedLevel.OFF && !wantMono && wantBalance == 0
    idle = neutral && coefs == null && mono == 0.0 && pan == 0.0
  }

  private fun stepToward(v: Double, to: Double, by: Double): Double =
    if (abs(to - v) <= by) to else v + (if (to > v) by else -by)

  private fun crossfeed(c: CrossfeedCoefs, x0: Double, x1: Double): Pair<Double, Double>? {
    val x = doubleArrayOf(x0, x1)
    for (i in 0 until 2) {
      val v = x[i]
      lo[i] = c.a0Lo * v + c.b1Lo * lo[i]
      hi[i] = c.a0Hi * v + c.a1Hi * last[i] + c.b1Hi * hi[i]
      last[i] = v
      if (abs(lo[i]) < 1e-20) lo[i] = 0.0
      if (abs(hi[i]) < 1e-20) hi[i] = 0.0
    }
    val out0 = (hi[0] + lo[1]) * c.gain
    val out1 = (hi[1] + lo[0]) * c.gain
    if (!out0.isFinite() || !out1.isFinite()) {
      resetDelays()
      return null
    }
    return out0 to out1
  }

  fun processFrame(frame: DoubleArray) {
    if (idle || frame.size < 2) return
    glide()
    var l = frame[0]
    var r = frame[1]
    val c = coefs
    if (mix > 0.0 && c != null) {
      val wet = crossfeed(c, l, r)
      if (wet != null) {
        l += mix * (wet.first - l)
        r += mix * (wet.second - r)
      }
    }
    if (mono > 0.0) {
      val mid = (l + r) / 2.0
      if (mono == 1.0) {
        l = mid; r = mid
      } else {
        l += mono * (mid - l)
        r += mono * (mid - r)
      }
    }
    frame[0] = l * gains[0]
    frame[1] = r * gains[1]
  }

  companion object {
    const val RAMP_MS = 20.0
  }
}

// ---------------------------------------------------------------------------------------
// reverb.rs
// ---------------------------------------------------------------------------------------

private class ReverbCombLine(len: Int) {
  val line = DoubleArray(len.coerceAtLeast(1))
  var at = 0
  var store = 0.0

  fun run(input: Double, feedback: Double, damp: Double): Double {
    val out = line[at]
    store = out + (store - out) * damp
    line[at] = input + store * feedback
    at = if (at + 1 == line.size) 0 else at + 1
    return out
  }
}

private class ReverbAllpassLine(len: Int) {
  val line = DoubleArray(len.coerceAtLeast(1))
  var at = 0

  fun run(input: Double): Double {
    val delayed = line[at]
    line[at] = input + delayed * 0.5
    at = if (at + 1 == line.size) 0 else at + 1
    return delayed - input
  }
}

private class ReverbSide(scale: Double, spread: Int) {
  private val combs: Array<ReverbCombLine>
  private val allpasses: Array<ReverbAllpassLine>

  init {
    val combLens = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
    val apLens = intArrayOf(556, 441, 341, 225)
    fun scaled(n: Int): Int = ((n + spread) * scale).roundToInt().coerceAtLeast(1)
    combs = Array(combLens.size) { i -> ReverbCombLine(scaled(combLens[i])) }
    allpasses = Array(apLens.size) { i -> ReverbAllpassLine(scaled(apLens[i])) }
  }

  fun run(input: Double, feedback: Double, damp: Double): Double {
    var wet = 0.0
    for (c in combs) wet += c.run(input, feedback, damp)
    for (a in allpasses) wet = a.run(wet)
    return wet
  }
}

private class ReverbEngine(private val rate: Int) {
  private val scale = rate.coerceAtLeast(1) / 44_100.0
  private val step = (MAX_WET / max(rate * RAMP_MS / 1000.0, 1.0))
  private var wantAmount = 0
  private var room = ReverbRoomPreset.ROOM
  private var wantMix = 0.0
  private var mix = 0.0
  private var feedback = 0.80
  private var damp = 0.35
  private var sides: Array<ReverbSide>? = null

  fun resetDelays() {
    sides = null
  }

  fun setSettings(amount: Int, room: ReverbRoomPreset, snap: Boolean) {
    wantAmount = amount.coerceIn(0, 100)
    this.room = room
    wantMix = wantAmount / 100.0 * MAX_WET
    feedback = room.feedback
    damp = room.damp
    if (snap) {
      mix = wantMix
      if (mix == 0.0) sides = null
    }
  }

  /** Adds the room to the frame. */
  fun processFrame(frame: DoubleArray) {
    if (mix != wantMix) {
      mix = if (mix < wantMix) min(mix + step, wantMix) else max(mix - step, wantMix)
    }
    if (mix == 0.0) {
      sides = null
      return
    }
    if (frame.isEmpty()) return
    if (frame.size == 1) {
      val m = frame[0]
      val input = (m + m) * INPUT_GAIN + NOT_DENORMAL
      val s = sides ?: arrayOf(ReverbSide(scale, 0), ReverbSide(scale, SPREAD)).also { sides = it }
      val wet = (s[0].run(input, feedback, damp) + s[1].run(input, feedback, damp)) * 0.5
      val dry = 1.0 - DRY_DIP * mix / MAX_WET
      frame[0] = m * dry + mix * wet
      return
    }
    val l = frame[0]
    val r = frame[1]
    val input = (l + r) * INPUT_GAIN + NOT_DENORMAL
    val s = sides ?: arrayOf(ReverbSide(scale, 0), ReverbSide(scale, SPREAD)).also { sides = it }
    val wetL = s[0].run(input, feedback, damp)
    val wetR = s[1].run(input, feedback, damp)
    val dry = 1.0 - DRY_DIP * mix / MAX_WET
    frame[0] = l * dry + mix * wetL
    frame[1] = r * dry + mix * wetR
  }

  companion object {
    const val SPREAD = 23
    const val INPUT_GAIN = 0.015
    const val NOT_DENORMAL = 1e-20
    const val MAX_WET = 0.6
    const val DRY_DIP = 0.25
    const val RAMP_MS = 50.0
  }
}

// ---------------------------------------------------------------------------------------
// limiter.rs
// ---------------------------------------------------------------------------------------

private class LimiterEngine(sampleRate: Int, channels: Int, initiallyOn: Boolean) {
  private var on = initiallyOn
  private var boostUntil = 0L
  private val channels = channels.coerceAtLeast(1)
  private val lookahead: Long = max(sampleRate.coerceAtLeast(8000).toLong() * LOOKAHEAD_MS / 1000L, 2L)
  private val delay = DoubleArray((lookahead * this.channels).toInt())
  private var at = 0
  private val peaks = ArrayDeque<Peak>()
  private var frame = 0L
  private var peak = 0.0
  private var idle = false
  private var gain = 1.0
  private val attack = 1.0 - exp(-6.0 / (lookahead - 1).toDouble())
  private val release = 1.0 - exp(-1000.0 / (RELEASE_MS * sampleRate.coerceAtLeast(1).toDouble()))

  private class Peak(val frame: Long, val value: Double)

  fun setEnabled(enabled: Boolean) {
    on = enabled
  }

  fun reset() {
    delay.fill(0.0)
    at = 0
    peaks.clear()
    frame = 0
    peak = 0.0
    idle = false
    gain = 1.0
    boostUntil = 0
  }

  fun boost() {
    boostUntil = frame + lookahead + 1
  }

  private fun active(): Boolean = frame < boostUntil || on

  fun process(s: Double, channel: Int): Double {
    if (channel == 0 && idle && active()) rebuildPeaks()
    val out = delay[at]
    delay[at] = s
    at = (at + 1) % delay.size
    if (!idle) peak = max(peak, abs(s))
    if (channel + 1 >= channels) endFrame()
    return (out * gain).coerceIn(-1.0, 1.0)
  }

  private fun endFrame() {
    if (idle) {
      frame += 1
      return
    }
    val p = peak
    peak = 0.0
    pushPeak(frame, p)
    while (peaks.isNotEmpty() && peaks.peekFirst().frame + lookahead <= frame) peaks.removeFirst()
    frame += 1
    val active = active()
    val loudest = if (peaks.isEmpty()) 0.0 else peaks.peekFirst().value
    val want = if (active && loudest > CEILING) CEILING / loudest else 1.0
    val k = if (want < gain) attack else release
    var next = gain + (want - gain) * k
    if (want == 1.0 && abs(next - gain) < 1e-12) next = 1.0
    if (want == 1.0 && next > 0.99999) next = 1.0
    gain = next
    if (!active && gain == 1.0) {
      idle = true
      peaks.clear()
    }
  }

  private fun pushPeak(f: Long, p: Double) {
    while (peaks.isNotEmpty() && peaks.peekLast().value <= p) peaks.removeLast()
    peaks.addLast(Peak(f, p))
  }

  private fun rebuildPeaks() {
    idle = false
    peaks.clear()
    val len = delay.size
    for (k in 0 until lookahead) {
      val f = frame + k - lookahead
      if (f < 0) continue
      val start = at + k.toInt() * channels
      var p = 0.0
      for (c in 0 until channels) {
        p = max(p, abs(delay[(start + c) % len]))
      }
      pushPeak(f, p)
    }
  }

  companion object {
    const val CEILING = 0.891
    const val LOOKAHEAD_MS = 2L
    const val RELEASE_MS = 100.0
  }
}

// ---------------------------------------------------------------------------------------
// spectrum.rs
// ---------------------------------------------------------------------------------------

private class SpectrumEngine(sampleRate: Int, channels: Int) {
  private val barCount = EqConstants.SPECTRUM_BARS
  private val channels = channels.coerceAtLeast(1)
  private val b0 = DoubleArray(barCount)
  private val a1 = DoubleArray(barCount)
  private val a2 = DoubleArray(barCount)
  private val x1 = DoubleArray(barCount)
  private val x2 = DoubleArray(barCount)
  private val y1 = DoubleArray(barCount)
  private val y2 = DoubleArray(barCount)
  private val power = DoubleArray(barCount)
  private val shown = DoubleArray(barCount)
  private var frameSum = 0.0
  private var channel = 0
  private var frames = 0
  private var publishTick = 0

  init {
    val rate = sampleRate.coerceAtLeast(8000).toDouble()
    val lowHz = 40.0
    val highHz = min(16_000.0, rate * 0.45)
    val step = (highHz / lowHz).pow(1.0 / (barCount - 1))
    val q = sqrt(step) / (step - 1.0)
    for (i in 0 until barCount) {
      val w = 2.0 * PI * (lowHz * step.pow(i.toDouble())) / rate
      val alpha = sin(w) / (2.0 * q)
      val a0 = 1.0 + alpha
      b0[i] = alpha / a0
      a1[i] = -2.0 * cos(w) / a0
      a2[i] = (1.0 - alpha) / a0
    }
    reset()
  }

  fun reset() {
    x1.fill(0.0); x2.fill(0.0); y1.fill(0.0); y2.fill(0.0)
    power.fill(0.0); shown.fill(0.0)
    frameSum = 0.0; channel = 0; frames = 0
    AudioFxStore.clearSpectrum()
  }

  fun pushFrame(frame: DoubleArray) {
    var s = 0.0
    for (v in frame) s += v
    frameSum += s
    channel += 1
    if (channel < channels) return
    val x = frameSum / channels
    frameSum = 0.0
    channel = 0
    for (i in 0 until barCount) {
      val y = b0[i] * (x - x2[i]) - a1[i] * y1[i] - a2[i] * y2[i]
      val clean = if (abs(y) < 1e-20) 0.0 else y
      x2[i] = x1[i]; x1[i] = x
      y2[i] = y1[i]; y1[i] = clean
      power[i] += clean * clean
    }
    frames += 1
    if (frames < WINDOW) return
    frames = 0
    val bars = FloatArray(barCount)
    for (i in 0 until barCount) {
      val db = 10.0 * log10(max(power[i] / WINDOW * 2.0, 1e-12))
      val v = ((db + FLOOR_DB) / FLOOR_DB).coerceIn(0.0, 1.0)
      val k = if (v > shown[i]) 0.6 else 0.15
      shown[i] += (v - shown[i]) * k
      bars[i] = shown[i].toFloat()
      power[i] = 0.0
    }
    // Publish every second window (~43 ms) to keep Compose state updates light.
    publishTick += 1
    if (publishTick % 2 == 0) AudioFxStore.publishSpectrum(bars)
  }

  companion object {
    const val WINDOW = 1024
    const val FLOOR_DB = 60.0
  }
}
