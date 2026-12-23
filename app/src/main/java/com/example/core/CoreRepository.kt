package com.example.core

import android.content.Context
import android.os.Build
import android.os.LocaleList
import android.util.Log
import com.example.security.AndroidSecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import uniffi.ytm_core.ArtistPage
import uniffi.ytm_core.AudioLimiter
import uniffi.ytm_core.AudioQualityPref
import uniffi.ytm_core.AudioReverb
import uniffi.ytm_core.CollectionDetail
import uniffi.ytm_core.CommentsPage
import uniffi.ytm_core.CoreConfig
import uniffi.ytm_core.CoreEvent
import uniffi.ytm_core.CoreException
import uniffi.ytm_core.CoreHandle
import uniffi.ytm_core.CoreStatus
import uniffi.ytm_core.EventListener
import uniffi.ytm_core.ExplorePage
import uniffi.ytm_core.FileTags
import uniffi.ytm_core.HistoryEntry
import uniffi.ytm_core.LibraryPage
import uniffi.ytm_core.LyricsResult
import uniffi.ytm_core.OfflineTrack
import uniffi.ytm_core.ParsedLink
import uniffi.ytm_core.ResolvedAudio
import uniffi.ytm_core.SongComment
import uniffi.ytm_core.ReverbRoom
import uniffi.ytm_core.Shelf
import uniffi.ytm_core.SkipSegment
import uniffi.ytm_core.SongRating
import uniffi.ytm_core.StreamOrigin
import uniffi.ytm_core.TempoControl
import uniffi.ytm_core.TempoState
import uniffi.ytm_core.Track
import java.io.File
import java.util.TimeZone
import java.util.zip.ZipFile

sealed interface CoreState {
  data object Initializing : CoreState
  data class Ready(val status: CoreStatus) : CoreState
  data class NativeMissing(val message: String, val storedSessionPresent: Boolean) : CoreState
  data class Error(val message: String) : CoreState
}

/**
 * Owns the singleton `CoreHandle` lifecycle, Android Keystore secret store,
 * timezone/locale synchronization, IO-dispatched InnerTube calls, and Rust events.
 */
class CoreRepository(context: Context) : EventListener {
  private val appContext = context.applicationContext
  private val secretStore = AndroidSecretStore(appContext)
  private var handle: CoreHandle? = null
  private var lastInitError: String? = null

  private val _state = MutableStateFlow<CoreState>(CoreState.Initializing)
  val state: StateFlow<CoreState> = _state.asStateFlow()

  private val _lastNotice = MutableStateFlow<String?>(null)
  val lastNotice: StateFlow<String?> = _lastNotice.asStateFlow()

  private val _hasSavedSession = MutableStateFlow(
    !secretStore.getSecret(KEY_GOOGLE_SESSION).isNullOrBlank(),
  )
  val hasSavedSession: StateFlow<Boolean> = _hasSavedSession.asStateFlow()

  fun initialize() {
    if (handle != null) return
    val tz = TimeZone.getDefault()
    val offsetMinutes = tz.getOffset(System.currentTimeMillis()) / 60_000
    val locales = LocaleList.getDefault().let { list ->
      (0 until list.size()).map { idx -> list.get(idx).toLanguageTag() }
    }
    val config = CoreConfig(
      dataDir = appContext.filesDir.absolutePath,
      uiLanguage = null,
      systemLocales = locales,
      contentHl = null,
      contentGl = null,
      tzName = tz.id,
      utcOffsetMinutes = offsetMinutes,
      proxyUrl = secretStore.getSecret(KEY_PROXY),
    )

    if (!hasBundledCoreLibrary()) {
      val detail = formatMissingLibrary()
      Log.w(TAG, detail)
      lastInitError = detail
      _state.value = CoreState.NativeMissing(
        message = detail,
        storedSessionPresent = _hasSavedSession.value,
      )
      return
    }

    try {
      val core = CoreHandle(config, secretStore, this)
      handle = core
      lastInitError = null
      val status = core.status()
      _hasSavedSession.value = status.signedIn
      _state.value = CoreState.Ready(status)
    } catch (e: UnsatisfiedLinkError) {
      val detail = formatNativeError(e)
      Log.w(TAG, detail)
      lastInitError = detail
      _state.value = CoreState.NativeMissing(
        message = detail,
        storedSessionPresent = _hasSavedSession.value,
      )
    } catch (t: Throwable) {
      val detail = formatThrowable(t)
      Log.e(TAG, "CoreHandle init failed: $detail", t)
      lastInitError = detail
      _state.value = CoreState.Error(detail)
    }
  }

  private fun hasBundledCoreLibrary(): Boolean {
    val nativeDir = appContext.applicationInfo.nativeLibraryDir
    if (!nativeDir.isNullOrBlank() && File(nativeDir, LIB_FILE_NAME).exists()) {
      return true
    }
    val apkPaths = buildList {
      appContext.applicationInfo.sourceDir?.let(::add)
      appContext.applicationInfo.splitSourceDirs?.forEach(::add)
    }
    return apkPaths.any { path ->
      runCatching {
        ZipFile(path).use { zip ->
          Build.SUPPORTED_ABIS.any { abi ->
            zip.getEntry("lib/$abi/$LIB_FILE_NAME") != null
          }
        }
      }.getOrDefault(false)
    }
  }

  private fun formatMissingLibrary(): String {
    val nativeDir = appContext.applicationInfo.nativeLibraryDir
    val bundled = runCatching {
      File(nativeDir).list()?.sorted()?.joinToString(", ")
    }.getOrNull().orEmpty().ifBlank { "(kosong / tidak terbaca)" }
    val abis = Build.SUPPORTED_ABIS.joinToString(", ")
    return "$LIB_FILE_NAME belum dibundel di build ini (kompilasi Rust lewat GitHub Actions).\nABI HP: $abis\nnativeLibraryDir: $bundled"
  }

  private fun formatNativeError(e: UnsatisfiedLinkError): String {
    val nativeDir = appContext.applicationInfo.nativeLibraryDir
    val bundled = runCatching {
      File(nativeDir).list()?.sorted()?.joinToString(", ")
    }.getOrNull().orEmpty().ifBlank { "(kosong / tidak terbaca)" }
    val abis = Build.SUPPORTED_ABIS.joinToString(", ")
    val cause = e.cause?.let { "\nCause: ${it::class.java.simpleName}: ${it.message}" }.orEmpty()
    return "${e::class.java.simpleName}: ${e.message ?: "(tanpa pesan)"}$cause\nABI HP: $abis\nnativeLibraryDir: $bundled"
  }

  private fun formatThrowable(t: Throwable): String {
    val cause = t.cause?.let { " | cause=${it::class.java.simpleName}: ${it.message}" }.orEmpty()
    return "${t::class.java.simpleName}: ${t.message ?: "(tanpa pesan)"}$cause"
  }

  private fun unavailableCoreError(): IllegalStateException =
    IllegalStateException(
      lastInitError ?: "CoreHandle gagal diinisialisasi tanpa detail error.",
    )

  suspend fun loadHomeShelves(): Result<List<Shelf>> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.homeShelves() }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun searchTracks(query: String): Result<List<Track>> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.searchTracks(query) }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun loadExplore(): Result<ExplorePage> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.explorePage() }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun browseMood(browseId: String, params: String?): Result<List<Shelf>> =
    withContext(Dispatchers.IO) {
      val core = handle ?: return@withContext Result.failure(unavailableCoreError())
      runCatching { core.browseMood(browseId, params) }.recoverCatching { throw friendlyError(it) }
    }

  suspend fun loadLibrary(): Result<LibraryPage> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.libraryPage() }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun openCollection(browseId: String): Result<CollectionDetail> =
    withContext(Dispatchers.IO) {
      val core = handle ?: return@withContext Result.failure(unavailableCoreError())
      runCatching { core.openCollection(browseId) }.recoverCatching { throw friendlyError(it) }
    }

  suspend fun openArtist(browseId: String): Result<ArtistPage> =
    withContext(Dispatchers.IO) {
      val core = handle ?: return@withContext Result.failure(unavailableCoreError())
      runCatching { core.openArtist(browseId) }.recoverCatching { throw friendlyError(it) }
    }

  suspend fun findArtist(name: String): Result<String?> =
    withContext(Dispatchers.IO) {
      val core = handle ?: return@withContext Result.failure(unavailableCoreError())
      runCatching { core.findArtist(name) }.recoverCatching { throw friendlyError(it) }
    }

  suspend fun fetchLyrics(
    videoId: String,
    title: String,
    artist: String,
    album: String?,
    durationSecs: UInt?,
  ): Result<LyricsResult?> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.fetchLyrics(videoId, title, artist, album, durationSecs) }
      .recoverCatching { throw friendlyError(it) }
  }

  suspend fun fetchLyricsFresh(
    videoId: String,
    title: String,
    artist: String,
    album: String?,
    durationSecs: UInt?,
  ): Result<LyricsResult?> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.fetchLyricsUncached(videoId, title, artist, album, durationSecs) }
      .recoverCatching { throw friendlyError(it) }
  }

  suspend fun cachedLyrics(videoId: String): LyricsResult? = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext null
    runCatching { core.cachedLyrics(videoId) }.getOrNull()
  }

  suspend fun clearLyricsCache(): Result<Unit> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.clearLyricsCache() }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun recordPlay(track: Track): Result<Unit> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.recordPlay(track) }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun beginPlay(
    track: Track,
    account: String? = null,
    contextKind: String? = null,
    contextId: String? = null,
  ): Result<ULong> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.beginPlay(track, account, contextKind, contextId) }
      .recoverCatching { throw friendlyError(it) }
  }

  suspend fun updatePlayProgress(playId: ULong, heardMs: ULong): Result<Unit> =
    withContext(Dispatchers.IO) {
      val core = handle ?: return@withContext Result.failure(unavailableCoreError())
      runCatching { core.updatePlayProgress(playId, heardMs) }
        .recoverCatching { throw friendlyError(it) }
    }

  suspend fun finishPlay(playId: ULong, ended: String, heardMs: ULong): Result<Unit> =
    withContext(Dispatchers.IO) {
      val core = handle ?: return@withContext Result.failure(unavailableCoreError())
      runCatching { core.finishPlay(playId, ended, heardMs) }
        .recoverCatching { throw friendlyError(it) }
    }

  suspend fun exportHistoryJsonl(): Result<String> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.exportHistoryJsonl() }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun saveCustomLyrics(videoId: String, lyrics: LyricsResult): Result<Unit> =
    withContext(Dispatchers.IO) {
      val core = handle ?: return@withContext Result.failure(unavailableCoreError())
      runCatching { core.saveCustomLyrics(videoId, lyrics) }.recoverCatching { throw friendlyError(it) }
    }

  suspend fun customLyrics(videoId: String): LyricsResult? = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext null
    runCatching { core.customLyrics(videoId) }.getOrNull()
  }

  suspend fun clearCustomLyrics(videoId: String): Result<Unit> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.clearCustomLyrics(videoId) }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun loadHistory(limit: UInt = 100u): Result<List<HistoryEntry>> =
    withContext(Dispatchers.IO) {
      val core = handle ?: return@withContext Result.success(emptyList())
      runCatching { core.historyEntries(limit) }.recoverCatching { throw friendlyError(it) }
    }

  suspend fun removeHistoryEntry(videoId: String): Result<Unit> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.removeHistoryEntry(videoId) }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun clearHistory(): Result<Unit> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.clearHistory() }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun resolveExternalLink(
    service: String,
    kind: String,
    url: String,
  ): Result<List<Track>> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.resolveExternalLink(service, kind, url) }
      .recoverCatching { throw friendlyError(it) }
  }

  suspend fun rateSong(videoId: String, rating: SongRating): Result<Unit> =
    withContext(Dispatchers.IO) {
      val core = handle ?: return@withContext Result.failure(unavailableCoreError())
      runCatching { core.rateSong(videoId, rating) }.recoverCatching { throw friendlyError(it) }
    }

  suspend fun songRating(videoId: String): Result<SongRating> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.success(SongRating.NONE)
    runCatching { core.songRating(videoId) }.recoverCatching { throw friendlyError(it) }
  }

  fun shuffleTracks(tracks: List<Track>, currentVideoId: String?): List<Track> {
    if (tracks.size <= 1) return tracks
    val core = handle ?: return tracks
    return runCatching { core.shuffleTracks(tracks, currentVideoId) }.getOrDefault(tracks)
  }

  suspend fun relatedShelves(videoId: String): Result<List<Shelf>> =
    withContext(Dispatchers.IO) {
      val core = handle ?: return@withContext Result.failure(unavailableCoreError())
      runCatching { core.relatedShelves(videoId) }.recoverCatching { throw friendlyError(it) }
    }

  suspend fun offlinePlaylists(): Result<List<CollectionDetail>> =
    withContext(Dispatchers.IO) {
      val core = handle ?: return@withContext Result.success(emptyList())
      runCatching { core.offlinePlaylists() }.recoverCatching { throw friendlyError(it) }
    }

  suspend fun removeOfflinePlaylist(id: String): Result<Unit> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.removeOfflinePlaylist(id) }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun clearOfflinePlaylists(): Result<Unit> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.clearOfflinePlaylists() }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun downloadTrack(
    track: Track,
    quality: AudioQualityPref = AudioQualityPref.PLAY,
  ): Result<OfflineTrack> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.downloadTrack(track, quality) }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun offlineTracks(): Result<List<OfflineTrack>> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.success(emptyList())
    runCatching { core.offlineTracks() }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun offlineTrackPath(videoId: String): Result<String?> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.offlineTrackPath(videoId) }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun removeDownload(videoId: String): Result<Unit> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.removeDownload(videoId) }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun clearDownloads(): Result<Unit> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.clearDownloads() }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun exportPlaylistJson(detail: CollectionDetail): Result<String> =
    withContext(Dispatchers.IO) {
      val core = handle ?: return@withContext Result.failure(unavailableCoreError())
      runCatching { core.exportPlaylistJson(detail) }.recoverCatching { throw friendlyError(it) }
    }

  suspend fun exportPlaylistCsv(detail: CollectionDetail): Result<String> =
    withContext(Dispatchers.IO) {
      val core = handle ?: return@withContext Result.failure(unavailableCoreError())
      runCatching { core.exportPlaylistCsv(detail) }.recoverCatching { throw friendlyError(it) }
    }

  suspend fun createPlaylist(title: String, videoIds: List<String>): Result<String> =
    withContext(Dispatchers.IO) {
      val core = handle ?: return@withContext Result.failure(unavailableCoreError())
      runCatching { core.createPlaylist(title, videoIds) }.recoverCatching { throw friendlyError(it) }
    }

  suspend fun addToPlaylist(
    playlistId: String,
    videoIds: List<String>,
    skipDuplicates: Boolean = true,
  ): Result<Unit> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.addToPlaylist(playlistId, videoIds, skipDuplicates) }
      .recoverCatching { throw friendlyError(it) }
  }

  suspend fun songComments(videoId: String): Result<CommentsPage?> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.songComments(videoId) }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun songCommentsMore(videoId: String): Result<CommentsPage> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.songCommentsMore(videoId) }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun readFileTags(filePath: String): Result<FileTags> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.readFileTags(filePath) }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun writeFileTags(
    filePath: String,
    title: String?,
    artist: String?,
    album: String?,
    genre: String?,
    year: String?,
  ): Result<Unit> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.writeFileTags(filePath, title, artist, album, genre, year) }
      .recoverCatching { throw friendlyError(it) }
  }

  suspend fun removeFromPlaylist(playlistId: String, videoIds: List<String>): Result<Unit> =
    withContext(Dispatchers.IO) {
      val core = handle ?: return@withContext Result.failure(unavailableCoreError())
      runCatching { core.removeFromPlaylist(playlistId, videoIds) }
        .recoverCatching { throw friendlyError(it) }
    }

  suspend fun editPlaylist(
    playlistId: String,
    title: String,
    description: String,
    privacy: String? = null,
  ): Result<Unit> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.editPlaylist(playlistId, title, description, privacy) }
      .recoverCatching { throw friendlyError(it) }
  }

  suspend fun deletePlaylist(playlistId: String): Result<Unit> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.deletePlaylist(playlistId) }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun setTempo(
    speed: Float,
    keepPitch: Boolean,
    semitones: Int,
  ): Result<TempoState> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.setTempo(speed, keepPitch, semitones) }
      .recoverCatching { throw friendlyError(it) }
  }

  private var limiter: AudioLimiter? = null
  private var limiterRate: UInt = 0u
  private var limiterChannels: UInt = 0u
  private var reverb: AudioReverb? = null
  private var reverbRate: UInt = 0u
  private var tempoControl: TempoControl? = null

  /** Native Rust limiter wrapper (offline / reference processing). */
  fun processLimiter(
    samples: FloatArray,
    sampleRate: UInt = 48_000u,
    channels: UInt = 2u,
  ): FloatArray {
    return runCatching {
      if (limiter == null || limiterRate != sampleRate || limiterChannels != channels) {
        limiter?.close()
        limiter = AudioLimiter(sampleRate, channels)
        limiterRate = sampleRate
        limiterChannels = channels
      }
      val engine = limiter!!
      engine.setEnabled(true)
      engine.processInterleaved(samples.toList()).toFloatArray()
    }.getOrDefault(samples)
  }

  /** Native Rust Freeverb wrapper (offline / reference processing). */
  fun processReverb(
    amount: UInt,
    room: ReverbRoom,
    samples: FloatArray,
    sampleRate: UInt = 48_000u,
  ): FloatArray {
    return runCatching {
      if (reverb == null || reverbRate != sampleRate) {
        reverb?.close()
        reverb = AudioReverb(sampleRate)
        reverbRate = sampleRate
      }
      val engine = reverb!!
      engine.setParams(amount, room)
      engine.processInterleaved(samples.toList()).toFloatArray()
    }.getOrDefault(samples)
  }

  fun pitchRatioForSemitones(semitones: Int): Float = runCatching {
    val control = tempoControl ?: TempoControl().also { tempoControl = it }
    control.pitchRatioFor(semitones)
  }.getOrDefault(1f)

  suspend fun analyzeSpectrum(
    samples: FloatArray,
    sampleRate: UInt = 48_000u,
    channels: UInt = 2u,
  ): FloatArray = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext FloatArray(24)
    runCatching { core.pushSpectrum(sampleRate, channels, samples.toList()).toFloatArray() }
      .getOrDefault(FloatArray(24))
  }

  suspend fun fetchSkipSegments(videoId: String): Result<List<SkipSegment>> =
    withContext(Dispatchers.IO) {
      val core = handle ?: return@withContext Result.success(emptyList())
      runCatching { core.skipSegments(videoId) }.recoverCatching { throw friendlyError(it) }
    }

  suspend fun resolveAudio(
    videoId: String,
    quality: AudioQualityPref = AudioQualityPref.PLAY,
  ): Result<ResolvedAudio> = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext Result.failure(unavailableCoreError())
    runCatching { core.resolveAudio(videoId, quality) }.recoverCatching { throw friendlyError(it) }
  }

  suspend fun parseLink(text: String): ParsedLink? = withContext(Dispatchers.IO) {
    val core = handle ?: return@withContext null
    runCatching { core.parseLink(text) }.getOrNull()
  }

  fun markVisionosHls() {
    val core = handle ?: return
    runCatching { core.markVisionosHls() }
    refreshStatus()
  }

  fun markStreamRefused(videoId: String, origin: StreamOrigin) {
    val core = handle ?: return
    runCatching { core.markStreamRefused(videoId, origin) }
  }

  fun postNotice(message: String) {
    _lastNotice.value = message
  }

  fun onCookieCaptured(cookieHeader: String) {
    val core = handle
    if (core != null) {
      runCatching { core.setCookie(cookieHeader) }
        .onSuccess {
          refreshStatus()
          _lastNotice.value = "Sesi Google disimpan ke Android Keystore."
        }
        .onFailure { _lastNotice.value = "Gagal menyimpan sesi: ${formatThrowable(it)}" }
    } else {
      val saved = secretStore.setSecret(KEY_GOOGLE_SESSION, cookieHeader.trim())
      _hasSavedSession.value = saved
      val detail = lastInitError ?: "CoreHandle belum aktif."
      _state.value = CoreState.NativeMissing(
        message = "Sesi disimpan di Keystore.\n$detail",
        storedSessionPresent = saved,
      )
      _lastNotice.value = if (saved) {
        "Sesi Google disimpan aman ke Keystore."
      } else {
        "Gagal menyimpan sesi ke Keystore."
      }
    }
  }

  fun logout() {
    val core = handle
    if (core != null) {
      runCatching { core.logout() }
      refreshStatus()
    } else {
      secretStore.deleteSecret(KEY_GOOGLE_SESSION)
      _hasSavedSession.value = false
      _state.value = CoreState.NativeMissing(
        message = lastInitError ?: "CoreHandle belum aktif.",
        storedSessionPresent = false,
      )
    }
    _lastNotice.value = "Keluar dari akun Google."
  }

  fun warmSolver() {
    val core = handle ?: run {
      _lastNotice.value = unavailableCoreError().message
      return
    }
    runCatching { core.warmSolver() }
      .onSuccess { _lastNotice.value = "Mempersiapkan QuickJS solver di background..." }
      .onFailure { _lastNotice.value = "Gagal warm-up solver: ${formatThrowable(it)}" }
  }

  fun clearNotice() {
    _lastNotice.value = null
  }

  override fun onEvent(event: CoreEvent) {
    when (event) {
      is CoreEvent.SessionChanged -> {
        _hasSavedSession.value = event.signedIn
        refreshStatus()
      }
      is CoreEvent.SolverReady -> {
        _lastNotice.value = "QuickJS solver siap (player ${event.playerId}, sts ${event.sts})."
        refreshStatus()
      }
      is CoreEvent.VisionOsHlsSticky -> {
        _lastNotice.value = "Beralih ke mode HLS untuk sesi ini."
        refreshStatus()
      }
      is CoreEvent.RateLimited -> {
        _lastNotice.value = "Dibatasi YouTube, coba lagi dalam ${event.retryAfterSecs} dtk."
      }
      is CoreEvent.ErrorNotice -> {
        _lastNotice.value = event.message
      }
    }
  }

  private fun refreshStatus() {
    val core = handle ?: return
    runCatching { core.status() }
      .onSuccess { _state.value = CoreState.Ready(it) }
      .onFailure { Log.e(TAG, "status() failed", it) }
  }

  private fun friendlyError(t: Throwable): Throwable = when (t) {
    is CoreException.BotCheck -> IllegalStateException(
      "Google meminta verifikasi bot. Coba beberapa saat lagi atau gunakan akun/jaringan lain.",
      t,
    )
    is CoreException.NotSignedIn -> IllegalStateException(
      "Lagu atau halaman ini memerlukan akun Google.",
      t,
    )
    is CoreException.Network -> IllegalStateException(t.detail, t)
    is CoreException.InvalidArgument -> IllegalStateException(t.detail, t)
    is CoreException.Storage -> IllegalStateException(t.detail, t)
    is CoreException.Solver -> IllegalStateException(t.detail, t)
    is CoreException.Internal -> IllegalStateException(t.detail, t)
    is CoreException.NotImplemented -> IllegalStateException(t.detail, t)
    else -> IllegalStateException(formatThrowable(t), t)
  }

  fun close() {
    runCatching { handle?.close() }
    runCatching { limiter?.close() }
    runCatching { reverb?.close() }
    runCatching { tempoControl?.close() }
    limiter = null
    reverb = null
    tempoControl = null
    handle = null
  }

  companion object {
    private const val TAG = "AeriCore"
    private const val LIB_FILE_NAME = "libytm_core.so"
    const val KEY_GOOGLE_SESSION = "google session"
    const val KEY_PROXY = "proxy"
  }
}
