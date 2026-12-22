package com.example.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Per-line romanization and translation (port upstream `translate.rs`). */
data class LyricsExtras(
  val roman: List<String?>,
  val trans: List<String?>,
)

object LyricsExtrasClient {
  private const val UNISON_TRANSLATE = "https://unison.betterlyrics.org/translate"
  private const val BATCH_SEPARATOR = "\n\n;\n\n"
  private val ENDPOINTS = listOf(
    "https://translate.googleapis.com/translate_a/single" to "gtx",
    "https://clients5.google.com/translate_a/single" to "dict-chrome-ex",
  )
  private val jsonType = "application/json; charset=utf-8".toMediaType()
  private val http = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .build()

  /** The device language as a translation target, with Java's `in` mapped to `id`. */
  fun targetLanguage(): String {
    val lang = Locale.getDefault().language.lowercase()
    return when {
      lang.isBlank() -> "id"
      lang == "in" -> "id"
      else -> lang
    }
  }

  private fun nonLatin(s: String): Boolean = s.any { it.code > 0x024F }

  private fun sameLang(a: String, b: String): Boolean {
    val x = a.lowercase().substringBefore('-').let { if (it == "in") "id" else it }
    val y = b.lowercase().substringBefore('-').let { if (it == "in") "id" else it }
    return x == y
  }

  private fun safeName(s: String): String =
    s.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)

  private fun dir(context: Context): File =
    File(context.applicationContext.filesDir, "lyrics_extras").apply { if (!exists()) mkdirs() }

  suspend fun extras(
    context: Context,
    cacheKey: String,
    lines: List<String>,
    target: String,
    translate: Boolean,
  ): LyricsExtras? = withContext(Dispatchers.IO) {
    val suffix = if (translate) "" else "_roman_only"
    val file = File(dir(context), "${safeName("${cacheKey}_$target$suffix")}.json")
    val hash = lines.joinToString("\n").hashCode()
    load(file, hash, lines.size)?.let { return@withContext it }

    val uniq = ArrayList<String>()
    for (raw in lines) {
      val l = raw.trim()
      if (l.isNotEmpty() && l != "♪" && l !in uniq) uniq.add(l)
    }
    if (uniq.isEmpty()) return@withContext null
    val roman = arrayOfNulls<String>(uniq.size)
    val trans = arrayOfNulls<String>(uniq.size)
    var complete = true

    // Unison answers translation and romanization for every line in one request.
    try {
      val body = JSONObject().put("lines", JSONArray(uniq)).put("to", target)
      val req = Request.Builder()
        .url(UNISON_TRANSLATE)
        .post(body.toString().toRequestBody(jsonType))
        .build()
      val text = http.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) error("HTTP ${resp.code}")
        resp.body?.string().orEmpty()
      }
      val rows = JSONObject(text).optJSONArray("lines")
      if (rows != null && rows.length() == uniq.size) {
        for (i in 0 until rows.length()) {
          val r = rows.optJSONObject(i) ?: continue
          if (r.optBoolean("needsTranslation", true)) {
            val t = r.optString("translation").trim()
            if (t.isNotEmpty() && !t.equals(uniq[i], ignoreCase = true)) trans[i] = t
          }
          val ro = r.optString("romanization").trim()
          if (ro.isNotEmpty() && nonLatin(uniq[i]) && !ro.equals(uniq[i], ignoreCase = true)) {
            roman[i] = ro
          }
        }
      }
    } catch (_: Throwable) {
      // Fall back to Google below.
    }

    val needTrans = (0 until uniq.size).filter { trans[it] == null }
    if (translate && needTrans.isNotEmpty()) {
      val order = needTrans.sortedBy { if (nonLatin(uniq[it])) 0 else 1 }
      val texts = order.map { uniq[it] }
      try {
        val out = googleTranslate(texts, target)
        for (k in order.indices) {
          val t = out.getOrNull(k)?.trim()
          if (!t.isNullOrEmpty() && !t.equals(uniq[order[k]], ignoreCase = true)) {
            trans[order[k]] = t
          }
        }
      } catch (_: Throwable) {
        complete = false
      }
    }

    fun pick(table: Array<String?>, line: String): String? {
      val trimmed = line.trim()
      val idx = uniq.indexOf(trimmed)
      return if (idx >= 0) table[idx] else null
    }
    val result = LyricsExtras(
      roman = lines.map { pick(roman, it) },
      trans = lines.map { pick(trans, it) },
    )
    if (complete) store(file, result, hash)
    result
  }

  private fun load(file: File, hash: Int, len: Int): LyricsExtras? {
    if (!file.isFile) return null
    return runCatching {
      val o = JSONObject(file.readText())
      if (o.optInt("lines_hash") != hash || o.optInt("len") != len) return null
      val r = o.optJSONArray("roman")
      val t = o.optJSONArray("trans")
      val roman = List(len) { i -> if (r != null && !r.isNull(i)) r.optString(i) else null }
      val trans = List(len) { i -> if (t != null && !t.isNull(i)) t.optString(i) else null }
      LyricsExtras(roman, trans)
    }.getOrNull()
  }

  private fun store(file: File, e: LyricsExtras, hash: Int) {
    runCatching {
      val o = JSONObject()
        .put("lines_hash", hash)
        .put("len", e.trans.size)
        .put("roman", JSONArray(e.roman.map { it ?: JSONObject.NULL }))
        .put("trans", JSONArray(e.trans.map { it ?: JSONObject.NULL }))
      file.writeText(o.toString())
    }
  }

  private fun googleTranslate(lines: List<String>, target: String): List<String?> {
    var lastError: Throwable? = null
    for ((url, client) in ENDPOINTS) {
      try {
        val q = lines.joinToString(BATCH_SEPARATOR)
        val form = FormBody.Builder().add("q", q).build()
        val req = Request.Builder()
          .url("$url?client=$client&sl=auto&tl=$target&dt=t")
          .post(form)
          .build()
        val text = http.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) error("HTTP ${resp.code}")
          resp.body?.string().orEmpty()
        }
        val v = JSONArray(text)
        val parts = v.optJSONArray(0) ?: return emptyList()
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
          val seg = parts.optJSONArray(i) ?: continue
          sb.append(seg.optString(0))
        }
        var out = sb.toString().split(BATCH_SEPARATOR)
        if (out.size < lines.size) {
          val semi = sb.toString().split(';').map { it.trim() }.filter { it.isNotEmpty() }
          val nl = sb.toString().lines().map { it.trim() }.filter { it.isNotEmpty() }
          out = when {
            semi.size == lines.size -> semi
            nl.size == lines.size -> nl
            out.size == 1 && lines.size > 1 -> return emptyList()
            else -> out
          }
        }
        return (0 until lines.size).map { i -> out.getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() } }
      } catch (t: Throwable) {
        lastError = t
      }
    }
    throw lastError ?: IllegalStateException("translation failed")
  }
}
