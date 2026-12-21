package com.example.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt

/**
 * Lightweight, click-free real-time 10-band graphic EQ + headphone crossfeed +
 * constant-power L/R balance + mono AudioProcessor for Media3/ExoPlayer.
 *
 * Directly ported from upstream `ytm-rs` `src/audio/eq.rs` and `src/audio/stereo.rs`.
 * Passes PCM samples through completely untouched when EQ is off/flat and stereo is neutral.
 */
@OptIn(UnstableApi::class)
class AeriAudioProcessor : BaseAudioProcessor() {
  private var sampleRate = 48_000.0
  private var channelCount = 2
  private var isFloatPcm = false
  private var seenVersion = -1

  // --- 10-band biquad EQ state ---
  private var eqActive = false
  private var eqGains = DoubleArray(10)
  private var preGain = 1.0
  private val b0 = DoubleArray(10) { 1.0 }
  private val b1 = DoubleArray(10)
  private val b2 = DoubleArray(10)
  private val a1 = DoubleArray(10)
  private val a2 = DoubleArray(10)
  private var eqState = Array(2) { Array(10) { DoubleArray(2) } }

  // --- Stereo (Bauer/libbs2b crossfeed + mono + constant-power balance) ---
  private var crossfeed: CrossfeedLevel = CrossfeedLevel.OFF
  private var targetMono = false
  private var targetPan = 0.0
  private var curMix = 0.0
  private var curMono = 0.0
  private var curPan = 0.0
  private var gainL = 1.0
  private var gainR = 1.0
  private var rampStep = 0.001
  private var stereoIdle = true

  private var a0Lo = 0.0
  private var b1Lo = 0.0
  private var a0Hi = 1.0
  private var a1Hi = 0.0
  private var b1Hi = 0.0
  private var cfGain = 1.0
  private val loDelay = DoubleArray(2)
  private val hiDelay = DoubleArray(2)
  private val lastHiIn = DoubleArray(2)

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
    rampStep = 1.0 / (sampleRate * 0.020).coerceAtLeast(1.0)
    eqState = Array(channelCount) { Array(10) { DoubleArray(2) } }
    seenVersion = -1
    syncParams(snap = true)
    return inputAudioFormat
  }

  override fun onFlush() {
    resetDelays()
    seenVersion = -1
    syncParams(snap = true)
  }

  override fun onReset() {
    resetDelays()
    seenVersion = -1
  }

  private fun resetDelays() {
    for (ch in eqState.indices) {
      for (b in 0 until 10) {
        eqState[ch][b][0] = 0.0
        eqState[ch][b][1] = 0.0
      }
    }
    loDelay[0] = 0.0; loDelay[1] = 0.0
    hiDelay[0] = 0.0; hiDelay[1] = 0.0
    lastHiIn[0] = 0.0; lastHiIn[1] = 0.0
  }

  override fun queueInput(inputBuffer: ByteBuffer) {
    val currentVersion = AudioFxStore.version.get()
    if (currentVersion != seenVersion) {
      syncParams(snap = false)
    }

    val remaining = inputBuffer.remaining()
    if (remaining == 0) return

    val out = replaceOutputBuffer(remaining)
    if (!eqActive && stereoIdle) {
      out.put(inputBuffer)
      out.flip()
      return
    }

    val chCount = channelCount
    if (isFloatPcm) {
      val frameBytes = chCount * 4
      val frames = remaining / frameBytes
      val frame = DoubleArray(chCount)
      for (f in 0 until frames) {
        for (c in 0 until chCount) {
          frame[c] = inputBuffer.float.toDouble()
        }
        processFrame(frame)
        for (c in 0 until chCount) {
          out.putFloat(frame[c].coerceIn(-1.0, 1.0).toFloat())
        }
      }
      while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
    } else {
      val frameBytes = chCount * 2
      val frames = remaining / frameBytes
      val frame = DoubleArray(chCount)
      for (f in 0 until frames) {
        for (c in 0 until chCount) {
          frame[c] = inputBuffer.short.toDouble() / 32768.0
        }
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
    if (eqActive) {
      for (ch in frame.indices) {
        var x = frame[ch] * preGain
        val state = eqState[ch]
        for (i in 0 until 10) {
          val d = state[i]
          if (eqGains[i] == 0.0 && d[0] == 0.0 && d[1] == 0.0) continue
          val y = b0[i] * x + d[0]
          d[0] = b1[i] * x - a1[i] * y + d[1]
          d[1] = b2[i] * x - a2[i] * y
          x = y
        }
        frame[ch] = if (x.isFinite()) x else {
          for (i in 0 until 10) { state[i][0] = 0.0; state[i][1] = 0.0 }
          0.0
        }
      }
    }

    if (!stereoIdle && frame.size >= 2) {
      glideStereo()
      var l = frame[0]
      var r = frame[1]

      if (curMix > 0.0 && crossfeed != CrossfeedLevel.OFF) {
        val lo0 = a0Lo * l + b1Lo * loDelay[0]
        val hi0 = a0Hi * l + a1Hi * lastHiIn[0] + b1Hi * hiDelay[0]
        lastHiIn[0] = l
        loDelay[0] = if (abs(lo0) < 1e-20) 0.0 else lo0
        hiDelay[0] = if (abs(hi0) < 1e-20) 0.0 else hi0

        val lo1 = a0Lo * r + b1Lo * loDelay[1]
        val hi1 = a0Hi * r + a1Hi * lastHiIn[1] + b1Hi * hiDelay[1]
        lastHiIn[1] = r
        loDelay[1] = if (abs(lo1) < 1e-20) 0.0 else lo1
        hiDelay[1] = if (abs(hi1) < 1e-20) 0.0 else hi1

        val wetL = (hiDelay[0] + loDelay[1]) * cfGain
        val wetR = (hiDelay[1] + loDelay[0]) * cfGain
        if (wetL.isFinite() && wetR.isFinite()) {
          l += curMix * (wetL - l)
          r += curMix * (wetR - r)
        } else {
          loDelay[0] = 0.0; loDelay[1] = 0.0
          hiDelay[0] = 0.0; hiDelay[1] = 0.0
          lastHiIn[0] = 0.0; lastHiIn[1] = 0.0
        }
      }

      if (curMono > 0.0) {
        val mid = (l + r) * 0.5
        if (curMono >= 1.0) {
          l = mid
          r = mid
        } else {
          l += curMono * (mid - l)
          r += curMono * (mid - r)
        }
      }

      frame[0] = l * gainL
      frame[1] = r * gainR
    }
  }

  private fun syncParams(snap: Boolean) {
    seenVersion = AudioFxStore.version.get()
    val s = AudioFxStore.settings.value

    // Design 10-band EQ filters (RBJ cookbook width-in-octaves form, Q=1.0).
    val sliders = if (s.eqEnabled) DoubleArray(10) { s.gainsDb.getOrElse(it) { 0f }.toDouble() } else DoubleArray(10)
    val anyEq = sliders.any { abs(it) > 0.01 }
    if (!anyEq) {
      eqActive = false
      preGain = 1.0
      for (i in 0 until 10) {
        eqGains[i] = 0.0
        b0[i] = 1.0; b1[i] = 0.0; b2[i] = 0.0; a1[i] = 0.0; a2[i] = 0.0
      }
    } else {
      val fitted = fitBands(sliders)
      var peakDb = 0.0
      for (i in 0 until 10) {
        eqGains[i] = fitted[i]
        designBand(i, fitted[i])
        if (sliders[i] > peakDb) peakDb = sliders[i]
      }
      preGain = if (s.noClip && peakDb > 0.0) {
        10.0.pow(-(peakDb + 0.3) / 20.0)
      } else {
        1.0
      }
      eqActive = true
    }

    // Configure Stereo settings.
    val nextCrossfeed = s.crossfeed
    if (nextCrossfeed != crossfeed) {
      crossfeed = nextCrossfeed
      if (crossfeed != CrossfeedLevel.OFF) {
        configureCrossfeed(crossfeed.cutoffHz, crossfeed.feedDb)
      }
      loDelay[0] = 0.0; loDelay[1] = 0.0
      hiDelay[0] = 0.0; hiDelay[1] = 0.0
      lastHiIn[0] = 0.0; lastHiIn[1] = 0.0
    }
    targetMono = s.forceMono
    targetPan = s.balance.toDouble() / 100.0

    if (snap) {
      curMix = if (crossfeed != CrossfeedLevel.OFF && !targetMono) 1.0 else 0.0
      curMono = if (targetMono) 1.0 else 0.0
      curPan = targetPan
      updateBalanceGains(curPan)
    }
    stereoIdle = (crossfeed == CrossfeedLevel.OFF && !targetMono && targetPan == 0.0 && curMix == 0.0 && curMono == 0.0 && curPan == 0.0)
  }

  private fun glideStereo() {
    val wantMix = if (crossfeed != CrossfeedLevel.OFF && !targetMono) 1.0 else 0.0
    val wantMono = if (targetMono) 1.0 else 0.0
    curMix = stepToward(curMix, wantMix, rampStep)
    curMono = stepToward(curMono, wantMono, rampStep)
    if (curPan != targetPan) {
      curPan = stepToward(curPan, targetPan, rampStep * 2.0)
      updateBalanceGains(curPan)
    }
    stereoIdle = (crossfeed == CrossfeedLevel.OFF && !targetMono && targetPan == 0.0 && curMix == 0.0 && curMono == 0.0 && curPan == 0.0)
  }

  private fun stepToward(value: Double, target: Double, step: Double): Double =
    if (abs(target - value) <= step) target else value + if (target > value) step else -step

  private fun updateBalanceGains(pan: Double) {
    if (pan == 0.0) {
      gainL = 1.0
      gainR = 1.0
      return
    }
    val clamped = pan.coerceIn(-1.0, 1.0)
    val t = (clamped + 1.0) * (PI / 4.0)
    val root2 = sqrt(2.0)
    gainL = max(0.0, root2 * cos(t))
    gainR = max(0.0, root2 * sin(t))
  }

  private fun configureCrossfeed(cut: Double, feedDb: Double) {
    val loDb = feedDb * -5.0 / 6.0 - 3.0
    val hiDb = feedDb / 6.0 - 3.0
    val gLo = 10.0.pow(loDb / 20.0)
    val gHi = 1.0 - 10.0.pow(hiDb / 20.0)
    val cutHi = cut * 2.0.pow((loDb - 20.0 * log10(gHi)) / 12.0)
    val xLo = exp(-2.0 * PI * cut / sampleRate)
    val xHi = exp(-2.0 * PI * cutHi / sampleRate)
    a0Lo = gLo * (1.0 - xLo)
    b1Lo = xLo
    a0Hi = 1.0 - gHi * (1.0 - xHi)
    a1Hi = -xHi
    b1Hi = xHi
    cfGain = 1.0 / (1.0 - gHi + gLo)
  }

  private fun bandsAtRate(): Int = EqConstants.BANDS_HZ.count { it.toDouble() < sampleRate * 0.45 }

  private fun designBand(i: Int, db: Double) {
    if (i >= bandsAtRate() || abs(db) < 0.001) {
      b0[i] = 1.0; b1[i] = 0.0; b2[i] = 0.0; a1[i] = 0.0; a2[i] = 0.0
      return
    }
    val a = 10.0.pow(db / 40.0)
    val w0 = 2.0 * PI * EqConstants.BANDS_HZ[i].toDouble() / sampleRate
    val sinW = sin(w0)
    val cosW = cos(w0)
    val alpha = if (sinW > 1e-6) {
      sinW * sinh(asinh(0.5) * w0 / sinW)
    } else {
      sinW / 2.0
    }
    val a0 = 1.0 + alpha / a
    b0[i] = (1.0 + alpha * a) / a0
    b1[i] = -2.0 * cosW / a0
    b2[i] = (1.0 - alpha * a) / a0
    a1[i] = -2.0 * cosW / a0
    a2[i] = (1.0 - alpha / a) / a0
  }

  /** Mild overlap compensation so neighboring 1-octave bands meet slider targets accurately. */
  private fun fitBands(sliders: DoubleArray): DoubleArray {
    val n = bandsAtRate()
    val out = DoubleArray(10)
    for (i in 0 until n) {
      val prev = if (i > 0) sliders[i - 1] else sliders[i]
      val next = if (i < n - 1) sliders[i + 1] else sliders[i]
      val avgNeighbor = 0.5 * (prev + next)
      out[i] = (sliders[i] - 0.18 * (avgNeighbor - sliders[i])).coerceIn(-24.0, 24.0)
    }
    return out
  }
}
