package com.example.scrobble

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import uniffi.ytm_core.Track
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.TreeMap
import java.util.concurrent.TimeUnit

/**
 * Port Android dari `scrobble_store.rs`, `listenbrainz.rs`, dan `lastfm.rs` upstream:
 * "now playing" saat lagu mulai dan scrobble setelah setengah durasi atau 4 menit
 * (lagu < 30 detik tidak dihitung). Antrean offline disimpan di SharedPreferences
 * dan dikirim ulang saat koneksi/akun tersedia.
 */
object ScrobbleManager {
  private const val PREFS = "aeri_scrobble"
  private const val LB_ROOT = "https://api.listenbrainz.org/1/"
  private const val LF_ROOT = "https://ws.audioscrobbler.com/2.0/"
  private const val MIN_TRACK_MS = 30_000L
  private const val FOUR_MIN_MS = 240_000L

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val http = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .build()
  private val jsonType = "application/json; charset=utf-8".toMediaType()

  private lateinit var prefs: android.content.SharedPreferences

  private val _listenBrainzUser = MutableStateFlow<String?>(null)
  val listenBrainzUser: StateFlow<String?> = _listenBrainzUser.asStateFlow()
  private val _lastFmUser = MutableStateFlow<String?>(null)
  val lastFmUser: StateFlow<String?> = _lastFmUser.asStateFlow()
  private val _lastFmAuthUrl = MutableStateFlow<String?>(null)
  val lastFmAuthUrl: StateFlow<String?> = _lastFmAuthUrl.asStateFlow()
  private val _status = MutableStateFlow<String?>(null)
  val status: StateFlow<String?> = _status.asStateFlow()

  private var lbToken: String? = null
  private var lbServer: String? = null
  private var lfKey: String? = null
  private var lfSecret: String? = null
  private var lfSessionKey: String? = null
  private var lfAuthToken: String? = null

  @Volatile private var currentSignature: String? = null
  @Volatile private var scrobbled = false

  fun init(context: Context) {
    if (::prefs.isInitialized) return
    prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    lbToken = prefs.getString("lb_token", null)
    lbServer = prefs.getString("lb_server", null)
    _listenBrainzUser.value = prefs.getString("lb_user", null)
    lfKey = prefs.getString("lf_key", null)
    lfSecret = prefs.getString("lf_secret", null)
    lfSessionKey = prefs.getString("lf_session", null)
    _lastFmUser.value = prefs.getString("lf_user", null)
    if (lbToken.isNullOrBlank()) _listenBrainzUser.value = null
    if (lfSessionKey.isNullOrBlank()) _lastFmUser.value = null
  }

  fun clearStatus() {
    _status.value = null
  }

  // ---------- ListenBrainz ----------

  fun connectListenBrainz(server: String, token: String) {
    scope.launch {
      try {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) {
          _status.value = "Token ListenBrainz kosong."
          return@launch
        }
        val root = apiRoot(server) ?: return@launch
        val req = Request.Builder()
          .url("${root}validate-token")
          .header("Authorization", "Token $cleanToken")
          .get()
          .build()
        val body = http.newCall(req).execute().use { it.body?.string().orEmpty() }
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (json == null) {
          _status.value = "Alamat server bukan API ListenBrainz."
          return@launch
        }
        if (!json.optBoolean("valid", false)) {
          _status.value = "Token ListenBrainz ditolak."
          return@launch
        }
        val name = json.optString("user_name", "pengguna")
        val owner = if (root == LB_ROOT) name else "$name ${root.trimEnd('/')}"
        val oldOwner = prefs.getString("lb_owner", null)
        val queue = if (oldOwner == owner) prefs.getString("lb_queue", "[]") else "[]"
        lbToken = cleanToken
        lbServer = root
        prefs.edit()
          .putString("lb_token", cleanToken)
          .putString("lb_server", root)
          .putString("lb_user", name)
          .putString("lb_owner", owner)
          .putString("lb_queue", queue)
          .apply()
        _listenBrainzUser.value = name
        _status.value = "ListenBrainz terhubung sebagai $name"
        flushListenBrainz()
      } catch (t: Throwable) {
        _status.value = "ListenBrainz gagal: ${t.message ?: "jaringan"}"
      }
    }
  }

  fun disconnectListenBrainz() {
    lbToken = null
    lbServer = null
    prefs.edit().remove("lb_token").remove("lb_user").remove("lb_owner").remove("lb_queue").apply()
    _listenBrainzUser.value = null
    _status.value = "ListenBrainz diputuskan."
  }

  private fun apiRoot(input: String): String? {
    val trimmed = input.trim().trimEnd('/')
    if (trimmed.isEmpty()) return LB_ROOT
    val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
    val root = "$withScheme/"
    val ok = root.startsWith("http://") || root.startsWith("https://")
    if (!ok) {
      _status.value = "Alamat server ListenBrainz tidak valid."
      return null
    }
    return if (root == LB_ROOT) LB_ROOT else root
  }

  private fun flushListenBrainz() {
    val token = lbToken ?: return
    val root = lbServer ?: LB_ROOT
    scope.launch {
      try {
        val queue = JSONArray(prefs.getString("lb_queue", "[]"))
        if (queue.length() == 0) return@launch
        val batchArr = JSONArray()
        val count = minOf(queue.length(), 100)
        for (i in 0 until count) batchArr.put(queue.getJSONObject(i))
        val single = count == 1
        val payload = JSONArray()
        for (i in 0 until count) {
          val l = batchArr.getJSONObject(i)
          payload.put(
            JSONObject()
              .put("listened_at", l.getLong("timestamp"))
              .put("track_metadata", lbMetadata(l)),
          )
        }
        val body = JSONObject()
          .put("listen_type", if (single) "single" else "import")
          .put("payload", payload)
        val req = Request.Builder()
          .url("${root}submit-listens")
          .header("Authorization", "Token $token")
          .post(body.toString().toRequestBody(jsonType))
          .build()
        val code = http.newCall(req).execute().use { it.code }
        when {
          code in 200..299 -> {
            val rest = JSONArray()
            for (i in count until queue.length()) rest.put(queue.getJSONObject(i))
            prefs.edit().putString("lb_queue", rest.toString()).apply()
          }
          code == 401 -> disconnectListenBrainz()
          code == 400 -> {
            val rest = JSONArray()
            for (i in count until queue.length()) rest.put(queue.getJSONObject(i))
            prefs.edit().putString("lb_queue", rest.toString()).apply()
          }
          else -> Unit
        }
      } catch (t: Throwable) {
        // Offline: keep the queue for next time.
      }
    }
  }

  private fun lbMetadata(l: JSONObject): JSONObject {
    val info = JSONObject()
      .put("media_player", "Aeri")
      .put("submission_client", "Aeri")
      .put("submission_client_version", "0.5.0")
      .put("music_service", "music.youtube.com")
      .put("music_service_name", "YouTube Music")
    val vid = l.optString("video_id")
    if (vid.isNotEmpty()) info.put("origin_url", "https://music.youtube.com/watch?v=$vid")
    val dur = l.optInt("duration", -1)
    if (dur > 0) info.put("duration_ms", dur.toLong() * 1000L)
    val meta = JSONObject()
      .put("artist_name", l.getString("artist"))
      .put("track_name", l.getString("track"))
      .put("additional_info", info)
    val album = l.optString("album")
    if (album.isNotEmpty()) meta.put("release_name", album)
    return meta
  }

  // ---------- Last.fm ----------

  fun setLastFmApi(key: String, secret: String) {
    lfKey = key.trim()
    lfSecret = secret.trim()
    prefs.edit().putString("lf_key", lfKey).putString("lf_secret", lfSecret).apply()
  }

  fun connectLastFm() {
    val key = lfKey
    val secret = lfSecret
    if (key.isNullOrBlank() || secret.isNullOrBlank()) {
      _status.value = "Isi API key dan secret Last.fm dulu."
      return
    }
    scope.launch {
      try {
        val params = TreeMap<String, String>()
        params["method"] = "auth.getToken"
        params["api_key"] = key
        val sig = lastFmSignature(params, secret)
        val query = params.entries.joinToString("&") { (k, v) -> "$k=${enc(v)}" } +
          "&api_sig=$sig&format=json"
        val req = Request.Builder().url("$LF_ROOT?$query").get().build()
        val body = http.newCall(req).execute().use { it.body?.string().orEmpty() }
        val token = JSONObject(body).optString("token")
        if (token.isBlank()) {
          _status.value = "Last.fm: token tidak didapat."
          return@launch
        }
        lfAuthToken = token
        val url = "https://www.last.fm/api/auth/?api_key=${enc(key)}&token=${enc(token)}"
        _lastFmAuthUrl.value = url
        _status.value = "Izinkan Aeri di halaman Last.fm, lalu tekan Selesaikan."
      } catch (t: Throwable) {
        _status.value = "Last.fm gagal: ${t.message ?: "jaringan"}"
      }
    }
  }

  fun completeLastFm() {
    val key = lfKey
    val secret = lfSecret
    val token = lfAuthToken
    if (key.isNullOrBlank() || secret.isNullOrBlank() || token.isNullOrBlank()) {
      _status.value = "Mulai hubungkan Last.fm dulu."
      return
    }
    scope.launch {
      try {
        val params = TreeMap<String, String>()
        params["method"] = "auth.getSession"
        params["api_key"] = key
        params["token"] = token
        val sig = lastFmSignature(params, secret)
        val query = params.entries.joinToString("&") { (k, v) -> "$k=${enc(v)}" } +
          "&api_sig=$sig&format=json"
        val req = Request.Builder().url("$LF_ROOT?$query").get().build()
        val body = http.newCall(req).execute().use { it.body?.string().orEmpty() }
        val json = JSONObject(body)
        val err = json.optInt("error", 0)
        if (err == 14) {
          _status.value = "Belum diizinkan di Last.fm. Tekan Selesaikan lagi."
          return@launch
        }
        if (err != 0) {
          _status.value = "Last.fm error $err: ${json.optString("message")}"
          return@launch
        }
        val session = json.optJSONObject("session")
        val name = session?.optString("name").orEmpty()
        val sk = session?.optString("key").orEmpty()
        if (name.isBlank() || sk.isBlank()) {
          _status.value = "Last.fm: sesi tidak lengkap."
          return@launch
        }
        val oldOwner = prefs.getString("lf_owner", null)
        val queue = if (oldOwner == name) prefs.getString("lf_queue", "[]") else "[]"
        lfSessionKey = sk
        _lastFmAuthUrl.value = null
        prefs.edit()
          .putString("lf_session", sk)
          .putString("lf_user", name)
          .putString("lf_owner", name)
          .putString("lf_queue", queue)
          .apply()
        _lastFmUser.value = name
        _status.value = "Last.fm terhubung sebagai $name"
        flushLastFm()
      } catch (t: Throwable) {
        _status.value = "Last.fm gagal: ${t.message ?: "jaringan"}"
      }
    }
  }

  fun disconnectLastFm() {
    lfSessionKey = null
    lfAuthToken = null
    _lastFmAuthUrl.value = null
    prefs.edit().remove("lf_session").remove("lf_user").remove("lf_owner").remove("lf_queue").apply()
    _lastFmUser.value = null
    _status.value = "Last.fm diputuskan."
  }

  private fun flushLastFm() {
    val sk = lfSessionKey ?: return
    val key = lfKey ?: return
    val secret = lfSecret ?: return
    scope.launch {
      try {
        val queue = JSONArray(prefs.getString("lf_queue", "[]"))
        if (queue.length() == 0) return@launch
        val count = minOf(queue.length(), 50)
        val params = TreeMap<String, String>()
        params["method"] = "track.scrobble"
        params["api_key"] = key
        params["sk"] = sk
        for (i in 0 until count) {
          val s = queue.getJSONObject(i)
          params["artist[$i]"] = s.getString("artist")
          params["track[$i]"] = s.getString("track")
          params["timestamp[$i]"] = s.getLong("timestamp").toString()
          val album = s.optString("album")
          if (album.isNotEmpty()) params["album[$i]"] = album
          val dur = s.optInt("duration", -1)
          if (dur > 0) params["duration[$i]"] = dur.toString()
        }
        val sig = lastFmSignature(params, secret)
        val form = FormBody.Builder()
        params.forEach { (k, v) -> form.add(k, v) }
        form.add("api_sig", sig)
        form.add("format", "json")
        val req = Request.Builder().url(LF_ROOT).post(form.build()).build()
        val body = http.newCall(req).execute().use { it.body?.string().orEmpty() }
        val json = runCatching { JSONObject(body) }.getOrNull()
        val err = json?.optInt("error", 0) ?: 0
        if (err == 9) {
          lfSessionKey = null
          prefs.edit().remove("lf_session").remove("lf_user").remove("lf_owner").apply()
          _lastFmUser.value = null
          _status.value = "Sesi Last.fm tidak berlaku lagi."
          return@launch
        }
        if (err == 0) {
          val rest = JSONArray()
          for (i in count until queue.length()) rest.put(queue.getJSONObject(i))
          prefs.edit().putString("lf_queue", rest.toString()).apply()
        }
      } catch (t: Throwable) {
        // Offline: keep for later.
      }
    }
  }

  private fun lastFmSignature(params: Map<String, String>, secret: String): String {
    val md = MessageDigest.getInstance("MD5")
    params.toSortedMap().forEach { (k, v) ->
      md.update(k.toByteArray(Charsets.UTF_8))
      md.update(v.toByteArray(Charsets.UTF_8))
    }
    md.update(secret.toByteArray(Charsets.UTF_8))
    return md.digest().joinToString("") { "%02x".format(it) }
  }

  private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

  // ---------- Playback hooks ----------

  private fun signatureOf(track: Track, timestamp: Long): String =
    "${track.videoId}|${track.title}|${track.artist}|$timestamp"

  /** Called when a track actually starts playing. */
  fun onTrackStarted(track: Track) {
    if (!::prefs.isInitialized) return
    val ts = System.currentTimeMillis() / 1000L
    currentSignature = signatureOf(track, ts)
    scrobbled = false
    val durationSecs = track.durationSecs ?: 0
    scope.launch {
      if (!lbToken.isNullOrBlank()) {
        sendListenBrainzNowPlaying(track)
      }
      if (!lfSessionKey.isNullOrBlank()) {
        sendLastFmNowPlaying(track)
      }
    }
  }

  /** Called during playback; scrobbles once when half the song or 4 min is heard. */
  fun onProgress(track: Track?, heardMs: Long, durationMs: Long) {
    if (!::prefs.isInitialized) return
    if (track == null || scrobbled) return
    if (lbToken.isNullOrBlank() && lfSessionKey.isNullOrBlank()) return
    val durSecs: Long = track.durationSecs?.toLong() ?: 0L
    val knownDurMs: Long = when {
      durationMs > 0L -> durationMs
      durSecs > 0L -> durSecs * 1000L
      else -> 0L
    }
    if (knownDurMs in 1 until MIN_TRACK_MS) return
    val threshold = if (knownDurMs > 0) minOf(knownDurMs / 2, FOUR_MIN_MS) else FOUR_MIN_MS
    if (heardMs < threshold) return
    val sig = currentSignature ?: return
    if (scrobbled) return
    scrobbled = true
    val ts = (System.currentTimeMillis() / 1000L) - (heardMs / 1000L)
    val entry = JSONObject()
      .put("artist", track.artist)
      .put("track", track.title)
      .put("album", track.album ?: "")
      .put("duration", (knownDurMs / 1000L).toInt())
      .put("timestamp", ts)
      .put("video_id", track.videoId)
    if (sig.isEmpty()) return
    scope.launch {
      if (!lbToken.isNullOrBlank()) {
        val queue = JSONArray(prefs.getString("lb_queue", "[]"))
        queue.put(entry)
        prefs.edit().putString("lb_queue", queue.toString()).apply()
        flushListenBrainz()
      }
      if (!lfSessionKey.isNullOrBlank()) {
        val queue = JSONArray(prefs.getString("lf_queue", "[]"))
        queue.put(entry)
        prefs.edit().putString("lf_queue", queue.toString()).apply()
        flushLastFm()
      }
    }
  }

  private fun sendListenBrainzNowPlaying(track: Track) {
    val token = lbToken ?: return
    val root = lbServer ?: LB_ROOT
    try {
      val l = JSONObject()
        .put("artist", track.artist)
        .put("track", track.title)
        .put("album", track.album ?: "")
        .put("duration", track.durationSecs ?: 0)
        .put("timestamp", System.currentTimeMillis() / 1000L)
        .put("video_id", track.videoId)
      val body = JSONObject()
        .put("listen_type", "playing_now")
        .put(
          "payload",
          JSONArray().put(JSONObject().put("track_metadata", lbMetadata(l))),
        )
      val req = Request.Builder()
        .url("${root}submit-listens")
        .header("Authorization", "Token $token")
        .post(body.toString().toRequestBody(jsonType))
        .build()
      http.newCall(req).execute().close()
    } catch (_: Throwable) {
    }
  }

  private fun sendLastFmNowPlaying(track: Track) {
    val sk = lfSessionKey ?: return
    val key = lfKey ?: return
    val secret = lfSecret ?: return
    try {
      val params = TreeMap<String, String>()
      params["method"] = "track.updateNowPlaying"
      params["api_key"] = key
      params["sk"] = sk
      params["artist"] = track.artist
      params["track"] = track.title
      track.album?.takeIf { it.isNotBlank() }?.let { params["album"] = it }
      track.durationSecs?.takeIf { it > 0u }?.let { params["duration"] = it.toString() }
      val sig = lastFmSignature(params, secret)
      val form = FormBody.Builder()
      params.forEach { (k, v) -> form.add(k, v) }
      form.add("api_sig", sig)
      form.add("format", "json")
      val req = Request.Builder().url(LF_ROOT).post(form.build()).build()
      http.newCall(req).execute().close()
    } catch (_: Throwable) {
    }
  }
}
