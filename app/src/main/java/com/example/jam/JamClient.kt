package com.example.jam

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import uniffi.ytm_core.Track
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Room code helpers ported from upstream `jam.rs` (no 0/O/1/I/L). */
object JamCodes {
  const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
  const val CODE_LEN = 6
  const val SERVER = "wss://jam.aerimusic.app"

  fun shareLink(code: String): String = "https://aerimusic.app/jam/?c=$code"

  fun newCode(): String {
    var n = System.nanoTime() xor (System.currentTimeMillis() shl 13) xor (Math.random().toLong() * 1_000_003L)
    val sb = StringBuilder()
    repeat(CODE_LEN) {
      val idx = ((n % ALPHABET.length + ALPHABET.length) % ALPHABET.length).toInt()
      sb.append(ALPHABET[idx])
      n = n / ALPHABET.length
    }
    return sb.toString()
  }

  fun normalize(code: String): String? {
    val trimmed = code.filterNot { it.isWhitespace() || it == '-' }.uppercase()
    val key = if (trimmed.length == CODE_LEN + 2 && trimmed.startsWith("JM")) trimmed.substring(2) else trimmed
    return if (key.length == CODE_LEN && key.all { it in ALPHABET }) key else null
  }
}

data class JamMember(val id: String, val name: String)

sealed interface JamCmd {
  data class Add(val track: Track) : JamCmd
  data class Next(val track: Track, val now: Boolean) : JamCmd
  data object Toggle : JamCmd
  data object Skip : JamCmd
  data object Prev : JamCmd
  data class Seek(val posMs: Long) : JamCmd
  data class Jump(val index: Int) : JamCmd
}

sealed interface JamEvent {
  data class Welcome(
    val you: String,
    val host: String,
    val control: Boolean,
    val queue: Boolean,
    val members: List<JamMember>,
  ) : JamEvent
  data class Members(val host: String, val members: List<JamMember>) : JamEvent
  data class Control(val on: Boolean, val queue: Boolean) : JamEvent
  data class State(
    val queue: List<Track>,
    val index: Int,
    val videoId: String,
    val posMs: Long,
    val playing: Boolean,
    val ageMs: Long,
  ) : JamEvent
  data class Tick(
    val videoId: String,
    val posMs: Long,
    val playing: Boolean,
    val ageMs: Long,
  ) : JamEvent
  data class Req(val from: String, val name: String, val cmd: JamCmd) : JamEvent
  data class Notice(val text: String) : JamEvent
  data class Closed(val reason: String) : JamEvent
  data object Reconnecting : JamEvent
}

/** WebSocket client for the Jam relay (port of upstream `jam.rs`). */
class JamClient(
  val code: String,
  private val create: Boolean,
  private val name: String,
  server: String = JamCodes.SERVER,
) {
  private val serverBase = server.trimEnd('/')
  private val client = OkHttpClient.Builder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(0, TimeUnit.MILLISECONDS)
    .pingInterval(20, TimeUnit.SECONDS)
    .build()
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val _events = MutableSharedFlow<JamEvent>(extraBufferCapacity = 64)
  val events = _events.asSharedFlow()

  private var ws: WebSocket? = null
  private var userLeft = false
  private var isCreate = create
  private var retries = 0
  private var sessionStartedAt = 0L
  private val offsetMs = AtomicLong(0L)

  fun connect() {
    scope.launch { open(isCreate) }
  }

  private fun open(createNow: Boolean) {
    val url = serverBase.toHttpUrlOrNull()?.newBuilder()
      ?.addPathSegment("jam")
      ?.addPathSegment(code)
      ?.addQueryParameter("create", if (createNow) "1" else "0")
      ?.addQueryParameter("name", name)
      ?.addQueryParameter("v", "1")
      ?.build()
    if (url == null) {
      emit(JamEvent.Closed("Alamat server Jam tidak valid."))
      return
    }
    sessionStartedAt = System.currentTimeMillis()
    val request = Request.Builder().url(url).build()
    ws = client.newWebSocket(request, listener)
  }

  private fun emit(e: JamEvent) {
    _events.tryEmit(e)
    if (e is JamEvent.Welcome) {
      scope.launch {
        repeat(5) {
          sendRaw(JSONObject().put("t", "ping").put("c", System.currentTimeMillis()).toString())
          delay(200)
        }
      }
    }
  }

  private fun sendRaw(text: String) {
    ws?.send(text)
  }

  fun sendState(queue: List<Track>, index: Int, videoId: String, posMs: Long, playing: Boolean) {
    val arr = JSONArray()
    queue.forEach { arr.put(trackToJson(it)) }
    val msg = JSONObject()
      .put("t", "state")
      .put("queue", arr)
      .put("index", index)
      .put("by", JSONObject())
      .put("owner", JSONObject())
      .put("vid", videoId)
      .put("pos", posMs)
      .put("playing", playing)
    sendRaw(msg.toString())
  }

  fun sendTick(videoId: String, posMs: Long, playing: Boolean) {
    val msg = JSONObject()
      .put("t", "tick")
      .put("vid", videoId)
      .put("pos", posMs)
      .put("playing", playing)
    sendRaw(msg.toString())
  }

  fun setControl(on: Boolean, queue: Boolean) {
    sendRaw(JSONObject().put("t", "control").put("on", on).put("queue", queue).toString())
  }

  fun request(cmd: JamCmd) {
    val cmdJson = JSONObject()
    when (cmd) {
      is JamCmd.Add -> {
        cmdJson.put("k", "add").put("track", trackToJson(cmd.track))
      }
      is JamCmd.Next -> {
        cmdJson.put("k", "next").put("track", trackToJson(cmd.track)).put("now", cmd.now)
      }
      JamCmd.Toggle -> cmdJson.put("k", "toggle")
      JamCmd.Skip -> cmdJson.put("k", "skip")
      JamCmd.Prev -> cmdJson.put("k", "prev")
      is JamCmd.Seek -> cmdJson.put("k", "seek").put("pos", cmd.posMs)
      is JamCmd.Jump -> cmdJson.put("k", "jump").put("index", cmd.index)
    }
    sendRaw(JSONObject().put("t", "req").put("cmd", cmdJson).toString())
  }

  fun end() {
    sendRaw(JSONObject().put("t", "end").toString())
  }

  fun leave() {
    userLeft = true
    runCatching { sendRaw(JSONObject().put("t", "bye").toString()) }
    runCatching { ws?.close(1000, "bye") }
    ws = null
    scope.cancel()
  }

  private val listener = object : WebSocketListener() {
    override fun onMessage(webSocket: WebSocket, text: String) {
      handleMessage(text)
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
      if (userLeft) return
      webSocket.close(1000, null)
    }

    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
      if (userLeft) return
      handleDrop(reason.ifBlank { "ditutup server" })
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
      if (userLeft) return
      handleDrop(t.message ?: "jaringan")
    }
  }

  private fun handleDrop(reason: String) {
    if (System.currentTimeMillis() - sessionStartedAt > 120_000L) retries = 0
    retries += 1
    if (retries > 6) {
      emit(JamEvent.Closed("Koneksi Jam terputus: $reason"))
      return
    }
    isCreate = false
    emit(JamEvent.Reconnecting)
    scope.launch {
      delay(2_000L * retries)
      if (!userLeft) open(false)
    }
  }

  private fun handleMessage(text: String) {
    if (text == "pong") return
    val m = runCatching { JSONObject(text) }.getOrNull() ?: return
    when (m.optString("t")) {
      "welcome" -> {
        offsetMs.set(m.optLong("now", System.currentTimeMillis()) - System.currentTimeMillis())
        emit(
          JamEvent.Welcome(
            you = m.optString("you"),
            host = m.optString("host"),
            control = m.optBoolean("control", false),
            queue = m.optBoolean("queue", true),
            members = parseMembers(m.optJSONArray("members")),
          ),
        )
        m.optJSONObject("state")?.let { s ->
          parseState(s)?.let { emit(it) }
        }
        m.optJSONObject("tick")?.let { t ->
          parseTick(t)?.let { emit(it) }
        }
      }
      "members" -> emit(
        JamEvent.Members(
          host = m.optString("host"),
          members = parseMembers(m.optJSONArray("members")),
        ),
      )
      "control" -> emit(
        JamEvent.Control(
          on = m.optBoolean("on", false),
          queue = m.optBoolean("queue", true),
        ),
      )
      "state" -> parseState(m)?.let { emit(it) }
      "tick" -> parseTick(m)?.let { emit(it) }
      "req" -> parseCmd(m.optJSONObject("cmd"))?.let { cmd ->
        emit(JamEvent.Req(m.optString("from"), m.optString("name"), cmd))
      }
      "pong" -> {
        if (!m.isNull("c") && !m.isNull("s")) {
          val c = m.optLong("c")
          val s = m.optLong("s")
          val rtt = System.currentTimeMillis() - c
          if (rtt in 0 until 10_000L) {
            offsetMs.set(s - (c + rtt / 2))
          }
        }
      }
      "error" -> {
        val code = m.optString("code")
        val msg = m.optString("msg")
        val friendly = when (code) {
          "not_found" -> "Room Jam tidak ditemukan."
          "taken" -> "Kode room sudah dipakai. Coba lagi."
          "full" -> "Room Jam penuh."
          "denied" -> when {
            msg.contains("adding", ignoreCase = true) -> "Host mematikan tambah lagu."
            msg.contains("playback", ignoreCase = true) -> "Hanya host yang bisa mengontrol pemutaran."
            else -> "Tidak diizinkan di room ini."
          }
          "rate" -> "Terlalu cepat, tunggu sebentar."
          else -> msg.ifBlank { code }
        }
        if (code == "denied" || code == "rate") {
          emit(JamEvent.Notice(friendly))
        } else {
          emit(JamEvent.Closed(friendly))
        }
      }
      "ended" -> emit(JamEvent.Closed("Host mengakhiri room Jam."))
    }
  }

  private fun parseMembers(arr: JSONArray?): List<JamMember> {
    if (arr == null) return emptyList()
    val out = ArrayList<JamMember>()
    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      out.add(JamMember(o.optString("id"), o.optString("name")))
    }
    return out
  }

  private fun localAge(ts: Long): Long =
    (System.currentTimeMillis() + offsetMs.get() - ts).coerceIn(0L, 60_000L)

  private fun parseState(m: JSONObject): JamEvent.State? {
    val queueArr = m.optJSONArray("queue") ?: return null
    val queue = ArrayList<Track>(queueArr.length())
    for (i in 0 until queueArr.length()) {
      val t = queueArr.optJSONObject(i) ?: continue
      queue.add(trackFromJson(t))
    }
    val ts = m.optLong("ts", System.currentTimeMillis() + offsetMs.get())
    return JamEvent.State(
      queue = queue,
      index = m.optInt("index", 0),
      videoId = m.optString("vid"),
      posMs = m.optLong("pos", 0L),
      playing = m.optBoolean("playing", false),
      ageMs = localAge(ts),
    )
  }

  private fun parseTick(m: JSONObject): JamEvent.Tick? {
    if (!m.has("vid") || !m.has("pos")) return null
    val ts = m.optLong("ts", System.currentTimeMillis() + offsetMs.get())
    return JamEvent.Tick(
      videoId = m.optString("vid"),
      posMs = m.optLong("pos", 0L),
      playing = m.optBoolean("playing", false),
      ageMs = localAge(ts),
    )
  }

  private fun parseCmd(cmd: JSONObject?): JamCmd? {
    if (cmd == null) return null
    return when (cmd.optString("k")) {
      "add" -> cmd.optJSONObject("track")?.let { JamCmd.Add(trackFromJson(it)) }
      "next" -> cmd.optJSONObject("track")?.let {
        JamCmd.Next(trackFromJson(it), cmd.optBoolean("now", false))
      }
      "toggle" -> JamCmd.Toggle
      "skip" -> JamCmd.Skip
      "prev" -> JamCmd.Prev
      "seek" -> JamCmd.Seek(cmd.optLong("pos", 0L))
      "jump" -> JamCmd.Jump(cmd.optInt("index", 0))
      else -> null
    }
  }
}

fun trackToJson(t: Track): JSONObject {
  val o = JSONObject()
    .put("id", t.videoId)
    .put("title", t.title)
    .put("explicit", t.explicit)
  val artists = JSONArray()
  artists.put(
    JSONObject()
      .put("name", t.artist)
      .apply { if (!t.artistId.isNullOrBlank()) put("id", t.artistId) },
  )
  o.put("artists", artists)
  if (!t.album.isNullOrBlank()) {
    o.put(
      "album",
      JSONObject()
        .put("name", t.album)
        .apply { if (!t.albumId.isNullOrBlank()) put("id", t.albumId) },
    )
  }
  t.durationSecs?.let { o.put("duration", it) }
  t.thumbnailUrl?.takeIf { it.isNotBlank() }?.let { url ->
    o.put(
      "thumbs",
      JSONArray().put(JSONObject().put("url", url).put("width", 180).put("height", 180)),
    )
  }
  if (t.isVideo) o.put("video", true)
  return o
}

fun trackFromJson(o: JSONObject): Track {
  val artists = o.optJSONArray("artists")
  val firstArtist = if (artists != null && artists.length() > 0) artists.optJSONObject(0) else null
  val album = o.optJSONObject("album")
  val thumbs = o.optJSONArray("thumbs")
  val thumb = if (thumbs != null && thumbs.length() > 0) thumbs.optJSONObject(0)?.optString("url") else null
  val duration = if (o.has("duration") && !o.isNull("duration")) o.optInt("duration").takeIf { it > 0 } else null
  val albumName = album?.optString("name")?.takeIf { it.isNotBlank() && it != "null" }
  val albumId = album?.optString("id")?.takeIf { it.isNotBlank() && it != "null" }
  val artistId = firstArtist?.optString("id")?.takeIf { it.isNotBlank() && it != "null" }
  return Track(
    videoId = o.optString("id"),
    title = o.optString("title"),
    artist = firstArtist?.optString("name")?.takeIf { it.isNotBlank() } ?: "",
    artistId = artistId,
    album = albumName,
    albumId = albumId,
    durationSecs = duration?.toUInt(),
    thumbnailUrl = thumb?.takeIf { it.isNotBlank() && it != "null" },
    explicit = o.optBoolean("explicit", false),
    isVideo = o.optBoolean("video", false) || o.optBoolean("music_video", false),
  )
}
