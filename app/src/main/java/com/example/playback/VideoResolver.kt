package com.example.playback

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Progressive muxed video stream (video + audio in one MP4) for video mode. */
data class ResolvedVideo(
  val videoId: String,
  val url: String,
  val userAgent: String,
  val mimeType: String,
  val width: Int,
  val height: Int,
  val itag: Int,
)

/**
 * Resolves a YouTube Music video (muxed progressive MP4 with audio) for the
 * full-screen video player. Tries the iOS and Android InnerTube clients, prefers
 * the highest progressive stream up to 720p, and returns null when YouTube only
 * offers separate audio/video tracks.
 */
object VideoResolver {
  private data class Client(
    val name: String,
    val id: String,
    val version: String,
    val ua: String,
    val model: String,
    val os: String,
    val osVersion: String,
  )

  private val IOS = Client(
    name = "IOS",
    id = "5",
    version = "19.45.4",
    ua = "com.google.ios.youtube/19.45.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
    model = "iPhone16,2",
    os = "iPhone",
    osVersion = "18.3.2.22D82",
  )

  private val ANDROID = Client(
    name = "ANDROID",
    id = "3",
    version = "19.44.38",
    ua = "com.google.android.youtube/19.44.38 (Linux; U; Android 11) gzip",
    model = "Pixel 7",
    os = "Android",
    osVersion = "11",
  )

  private val http = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .build()
  private val jsonType = "application/json; charset=utf-8".toMediaType()

  suspend fun resolve(videoId: String): ResolvedVideo? = withContext(Dispatchers.IO) {
    for (client in listOf(IOS, ANDROID)) {
      val result = runCatching { resolveWith(client, videoId) }.getOrNull()
      if (result != null) return@withContext result
    }
    null
  }

  private fun resolveWith(client: Client, videoId: String): ResolvedVideo? {
    val body = JSONObject()
      .put(
        "context",
        JSONObject().put(
          "client",
          JSONObject()
            .put("clientName", client.name)
            .put("clientVersion", client.version)
            .put("deviceMake", "Apple")
            .put("deviceModel", client.model)
            .put("userAgent", client.ua)
            .put("osName", client.os)
            .put("osVersion", client.osVersion)
            .put("hl", "en")
            .put("gl", "US"),
        ),
      )
      .put("videoId", videoId)
      .put("contentCheckOk", true)
      .put("racyCheckOk", true)
      .toString()
    val req = Request.Builder()
      .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
      .header("User-Agent", client.ua)
      .header("X-YouTube-Client-Name", client.id)
      .header("X-YouTube-Client-Version", client.version)
      .header("Origin", "https://www.youtube.com")
      .post(body.toRequestBody(jsonType))
      .build()
    val text = http.newCall(req).execute().use { resp ->
      if (!resp.isSuccessful) return null
      resp.body?.string().orEmpty()
    }
    val json = JSONObject(text)
    val status = json.optJSONObject("playabilityStatus")?.optString("status")
    if (status != "OK") return null
    val formats = json.optJSONObject("streamingData")?.optJSONArray("formats") ?: return null
    var best: ResolvedVideo? = null
    var bestScore = -1
    for (i in 0 until formats.length()) {
      val f = formats.optJSONObject(i) ?: continue
      val url = f.optString("url")
      if (url.isBlank()) continue
      val mime = f.optString("mimeType")
      if (!mime.startsWith("video/mp4")) continue
      val height = f.optInt("height", 0)
      if (height <= 0 || height > 720) continue
      val bitrate = f.optInt("bitrate", 0)
      val score = height * 1_000_000 + bitrate
      if (score > bestScore) {
        bestScore = score
        best = ResolvedVideo(
          videoId = videoId,
          url = url,
          userAgent = client.ua,
          mimeType = mime.substringBefore(';').trim().ifBlank { "video/mp4" },
          width = f.optInt("width", 0),
          height = height,
          itag = f.optInt("itag", 0),
        )
      }
    }
    return best
  }
}
