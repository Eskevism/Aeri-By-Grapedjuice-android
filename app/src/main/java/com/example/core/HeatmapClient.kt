package com.example.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Port Android dari `heatmap.rs` upstream: grafik "Most replayed" YouTube yang
 * diambil dari youtube.com WEB `next` (YouTube Music tidak membawanya), lalu
 * dibentuk ulang (kurangi tren menurun dengan falling-fit, buang lonjakan awal,
 * blur ringan) dan diinterpolasi monotone cubic (Fritsch–Carlson).
 */
data class Heatmap(
  val points: List<Float>,
  val secs: Float,
  val peak: Float?,
) {
  fun fits(secs: Float): Boolean = kotlin.math.abs(this.secs - secs) <= maxOf(secs * 0.05f, 5f)

  /** Tinggi grafik pada posisi `t` (0..1) memakai kubik monotonik tanpa overshoot. */
  fun at(t: Float): Float {
    val p = points
    val n = p.size
    if (n < 2) return p.firstOrNull() ?: 0f
    val x = (t.coerceIn(0f, 1f) * n - 0.5f).coerceIn(0f, (n - 1).toFloat())
    val i = x.toInt().coerceAtMost(n - 2)
    val u = x - i
    fun slope(k: Int): Float {
      val a = p[(k - 1).coerceAtLeast(0)]
      val b = p[(k + 1).coerceAtMost(n - 1)]
      val l = p[k] - a
      val r = b - p[k]
      return if (l * r <= 0f) 0f else 2f * l * r / (l + r)
    }
    val y0 = p[i]
    val y1 = p[i + 1]
    val m0 = slope(i)
    val m1 = slope(i + 1)
    val u2 = u * u
    val u3 = u2 * u
    val y = (2f * u3 - 3f * u2 + 1f) * y0 +
      (u3 - 2f * u2 + u) * m0 +
      (-2f * u3 + 3f * u2) * y1 +
      (u3 - u2) * m1
    return y.coerceIn(0f, 1f)
  }
}

object HeatmapClient {
  private const val YOUTUBE = "https://www.youtube.com"
  private const val VERSION = "2.20251120.01.00"
  private const val UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
  private const val KEEP = 0.15f
  private const val PEAK_MIN = 0.03f

  private val http = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .build()
  private val jsonType = "application/json; charset=utf-8".toMediaType()

  suspend fun fetch(videoId: String): Heatmap? = withContext(Dispatchers.IO) {
    try {
      val body = JSONObject()
        .put(
          "context",
          JSONObject().put(
            "client",
            JSONObject()
              .put("clientName", "WEB")
              .put("clientVersion", VERSION)
              .put("hl", "en")
              .put("gl", "US"),
          ),
        )
        .put("videoId", videoId)
        .toString()
      val req = Request.Builder()
        .url("$YOUTUBE/youtubei/v1/next?prettyPrint=false")
        .header("User-Agent", UA)
        .header("Origin", YOUTUBE)
        .header("Referer", "$YOUTUBE/")
        .header("X-YouTube-Client-Name", "1")
        .header("X-YouTube-Client-Version", VERSION)
        .post(body.toRequestBody(jsonType))
        .build()
      val text = http.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@withContext null
        resp.body?.string().orEmpty()
      }
      parse(JSONObject(text))
    } catch (_: Throwable) {
      null
    }
  }

  private fun parse(v: JSONObject): Heatmap? {
    val mutations = v.optJSONObject("frameworkUpdates")
      ?.optJSONObject("entityBatchUpdate")
      ?.optJSONArray("mutations")
      ?: return null
    var list: JSONObject? = null
    for (i in 0 until mutations.length()) {
      val m = mutations.optJSONObject(i) ?: continue
      val ml = m.optJSONObject("payload")
        ?.optJSONObject("macroMarkersListEntity")
        ?.optJSONObject("markersList")
        ?: continue
      if (ml.optString("markerType") == "MARKER_TYPE_HEATMAP") {
        list = ml
        break
      }
    }
    val markers = list?.optJSONArray("markers") ?: return null
    if (markers.length() == 0) return null
    fun num(o: JSONObject, key: String): Double? {
      if (!o.has(key) || o.isNull(key)) return null
      val raw = o.opt(key)
      return when (raw) {
        is Number -> raw.toDouble()
        is String -> raw.toDoubleOrNull()
        else -> null
      }
    }
    val raw = ArrayList<Float>(markers.length())
    for (i in 0 until markers.length()) {
      val m = markers.optJSONObject(i) ?: continue
      raw.add((num(m, "intensityScoreNormalized") ?: 0.0).toFloat())
    }
    val last = markers.optJSONObject(markers.length() - 1) ?: return null
    val endMs = (num(last, "startMillis") ?: return null) + (num(last, "durationMillis") ?: return null)
    return shape(raw, (endMs / 1000.0).toFloat())
  }

  private fun shape(raw: List<Float>, secs: Float): Heatmap? {
    val n = raw.size
    if (n < 8 || !secs.isFinite() || secs <= 0f || raw.any { !it.isFinite() }) return null
    val y = raw.toMutableList()
    val start = minOf(y[2], y[3])
    for (i in 0..2) y[i] = start
    val blurred = List(n) { i ->
      (y[(i - 1).coerceAtLeast(0)] + 2f * y[i] + y[(i + 1).coerceAtMost(n - 1)]) / 4f
    }
    val base = fallingFit(blurred)
    val over = List(n) { i -> blurred[i] - base[i] }
    val mixed = List(n) { i -> over[i] + KEEP * blurred[i] }
    val lo = mixed.min()
    val hi = mixed.max()
    val span = maxOf(hi - lo, 0.15f)
    val points = mixed.map { ((it - lo) / span).coerceIn(0f, 1f) }
    var peakIdx = -1
    var best = Float.NEGATIVE_INFINITY
    for (i in 0 until n - 4) {
      if (over[i] > best) {
        best = over[i]
        peakIdx = i
      }
    }
    val peak = if (peakIdx >= 0 && best >= PEAK_MIN) (peakIdx + 0.5f) / n else null
    return Heatmap(points = points, secs = secs, peak = peak)
  }

  /** Pool adjacent violators: fit terdekat yang tidak pernah naik. */
  private fun fallingFit(y: List<Float>): List<Float> {
    val sums = ArrayList<Float>()
    val counts = ArrayList<Int>()
    for (v in y) {
      sums.add(v)
      counts.add(1)
      while (sums.size >= 2) {
        val a = sums.size - 2
        val b = sums.size - 1
        if (sums[a] / counts[a] >= sums[b] / counts[b]) break
        val s = sums[a] + sums[b]
        val c = counts[a] + counts[b]
        sums.removeAt(b)
        counts.removeAt(b)
        sums[a] = s
        counts[a] = c
      }
    }
    val out = ArrayList<Float>(y.size)
    for (i in sums.indices) {
      val avg = sums[i] / counts[i]
      repeat(counts[i]) { out.add(avg) }
    }
    return out
  }
}
