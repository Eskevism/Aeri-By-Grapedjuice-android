package com.example.ui

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import java.io.File
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.core.CoreRepository
import com.example.core.CoreState
import com.example.core.Heatmap
import com.example.core.HeatmapClient
import com.example.jam.JamClient
import com.example.jam.JamCmd
import com.example.jam.JamCodes
import com.example.jam.JamEvent
import com.example.jam.JamMember
import com.example.playback.ResolvedVideo
import com.example.playback.VideoResolver
import com.example.playback.AudioFxStore
import com.example.playback.PlaybackBridge
import com.example.playback.PlaybackOptionsStore
import com.example.playback.PlaybackService
import com.example.playback.YtmOkHttpFactory
import com.example.scrobble.ScrobbleManager
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import uniffi.ytm_core.ArtistPage
import uniffi.ytm_core.AudioCodec
import uniffi.ytm_core.Card
import uniffi.ytm_core.CollectionDetail
import uniffi.ytm_core.ExplorePage
import uniffi.ytm_core.HistoryEntry
import uniffi.ytm_core.LibraryPage
import uniffi.ytm_core.LinkTarget
import uniffi.ytm_core.LyricsResult
import uniffi.ytm_core.MoodItem
import uniffi.ytm_core.FileTags
import uniffi.ytm_core.SongComment
import uniffi.ytm_core.OfflineTrack
import uniffi.ytm_core.ParsedLink
import uniffi.ytm_core.ResolvedAudio
import uniffi.ytm_core.Shelf
import uniffi.ytm_core.SkipSegment
import uniffi.ytm_core.SongRating
import uniffi.ytm_core.StreamOrigin
import uniffi.ytm_core.Track

enum class RepeatMode {
  OFF,
  ALL,
  ONE,
}

sealed interface HomeUiState {
  data object Idle : HomeUiState
  data object Loading : HomeUiState
  data class Success(val shelves: List<Shelf>) : HomeUiState
  data class Error(val message: String) : HomeUiState
}

sealed interface ExploreUiState {
  data object Idle : ExploreUiState
  data object Loading : ExploreUiState
  data class Success(val page: ExplorePage) : ExploreUiState
  data class Error(val message: String) : ExploreUiState
}

sealed interface MoodDetailState {
  data object Closed : MoodDetailState
  data class Loading(val mood: MoodItem) : MoodDetailState
  data class Success(val mood: MoodItem, val shelves: List<Shelf>) : MoodDetailState
  data class Error(val mood: MoodItem, val message: String) : MoodDetailState
}

sealed interface LibraryUiState {
  data object Idle : LibraryUiState
  data object Loading : LibraryUiState
  data class Success(val page: LibraryPage) : LibraryUiState
  data class Error(val message: String) : LibraryUiState
}

sealed interface CollectionDetailState {
  data object Closed : CollectionDetailState
  data class Loading(val title: String) : CollectionDetailState
  data class Success(val detail: CollectionDetail) : CollectionDetailState
  data class Error(val title: String, val browseId: String, val message: String) :
    CollectionDetailState
}

sealed interface ArtistDetailState {
  data object Closed : ArtistDetailState
  data class Loading(val name: String) : ArtistDetailState
  data class Success(val page: ArtistPage) : ArtistDetailState
  data class Error(val browseId: String?, val name: String, val message: String) :
    ArtistDetailState
}

sealed interface SearchUiState {
  data object Idle : SearchUiState
  data class Loading(val query: String) : SearchUiState
  data class Success(val query: String, val tracks: List<Track>) : SearchUiState
  data class Error(val query: String, val message: String) : SearchUiState
}

sealed interface LyricsUiState {
  data object Idle : LyricsUiState
  data class Loading(val videoId: String) : LyricsUiState
  data class Success(val videoId: String, val lyrics: LyricsResult) : LyricsUiState
  data class Empty(val videoId: String) : LyricsUiState
  data class Error(val videoId: String, val message: String) : LyricsUiState
}

sealed interface RelatedUiState {
  data object Idle : RelatedUiState
  data class Loading(val videoId: String) : RelatedUiState
  data class Success(val videoId: String, val shelves: List<Shelf>) : RelatedUiState
  data class Empty(val videoId: String) : RelatedUiState
  data class Error(val videoId: String, val message: String) : RelatedUiState
}

sealed interface CommentsUiState {
  data object Idle : CommentsUiState
  data class Loading(val videoId: String) : CommentsUiState
  data class Success(
    val videoId: String,
    val comments: List<SongComment>,
    val hasMore: Boolean = false,
    val loadingMore: Boolean = false,
    val loadMoreError: String? = null,
  ) : CommentsUiState
  data object Off : CommentsUiState
  data class Error(val videoId: String, val message: String) : CommentsUiState
}

data class VideoModeState(
  val videoId: String,
  val title: String,
  val artist: String,
  val url: String,
  val userAgent: String,
  val mimeType: String,
  val startPositionMs: Long,
)

data class AbLoopState(
  val videoId: String,
  val startMs: Long = 0L,
  val endMs: Long? = null,
)

data class JamUiState(
  val active: Boolean = false,
  val code: String? = null,
  val isHost: Boolean = false,
  val you: String? = null,
  val hostId: String? = null,
  val members: List<JamMember> = emptyList(),
  val control: Boolean = false,
  val queue: Boolean = true,
  val reconnecting: Boolean = false,
  val status: String? = null,
)

data class PlayerUiState(
  val connected: Boolean = false,
  val isPlaying: Boolean = false,
  val isBuffering: Boolean = false,
  val isResolving: Boolean = false,
  val currentVideoId: String? = null,
  val title: String = "Belum ada lagu diputar",
  val subtitle: String = "Pilih lagu dari Beranda, Jelajah, atau Cari",
  val artistId: String? = null,
  val artworkUrl: String? = null,
  val qualityBadge: String? = null,
  val positionMs: Long = 0L,
  val durationMs: Long = 0L,
  val shuffleEnabled: Boolean = false,
  val repeatMode: RepeatMode = RepeatMode.OFF,
  val queue: List<Track> = emptyList(),
  val queueIndex: Int = -1,
  val hasNext: Boolean = false,
  val hasPrevious: Boolean = false,
)

class AeriViewModel(application: Application) : AndroidViewModel(application) {
  private val repository = CoreRepository(application)

  val coreState: StateFlow<CoreState> = repository.state
  val lastNotice: StateFlow<String?> = repository.lastNotice
  val hasSavedSession: StateFlow<Boolean> = repository.hasSavedSession

  private val _homeState = MutableStateFlow<HomeUiState>(HomeUiState.Idle)
  val homeState: StateFlow<HomeUiState> = _homeState.asStateFlow()

  private val _exploreState = MutableStateFlow<ExploreUiState>(ExploreUiState.Idle)
  val exploreState: StateFlow<ExploreUiState> = _exploreState.asStateFlow()

  private val _moodState = MutableStateFlow<MoodDetailState>(MoodDetailState.Closed)
  val moodState: StateFlow<MoodDetailState> = _moodState.asStateFlow()

  private val _libraryState = MutableStateFlow<LibraryUiState>(LibraryUiState.Idle)
  val libraryState: StateFlow<LibraryUiState> = _libraryState.asStateFlow()

  private val _collectionState = MutableStateFlow<CollectionDetailState>(CollectionDetailState.Closed)
  val collectionState: StateFlow<CollectionDetailState> = _collectionState.asStateFlow()

  private val _artistState = MutableStateFlow<ArtistDetailState>(ArtistDetailState.Closed)
  val artistState: StateFlow<ArtistDetailState> = _artistState.asStateFlow()

  private val _searchState = MutableStateFlow<SearchUiState>(SearchUiState.Idle)
  val searchState: StateFlow<SearchUiState> = _searchState.asStateFlow()

  private val _lyricsState = MutableStateFlow<LyricsUiState>(LyricsUiState.Idle)
  val lyricsState: StateFlow<LyricsUiState> = _lyricsState.asStateFlow()

  private val _ratingState = MutableStateFlow(SongRating.NONE)
  val ratingState: StateFlow<SongRating> = _ratingState.asStateFlow()

  private val _relatedState = MutableStateFlow<RelatedUiState>(RelatedUiState.Idle)
  val relatedState: StateFlow<RelatedUiState> = _relatedState.asStateFlow()

  private val _commentsState = MutableStateFlow<CommentsUiState>(CommentsUiState.Idle)
  val commentsState: StateFlow<CommentsUiState> = _commentsState.asStateFlow()
  private var commentsJob: Job? = null
  private var commentsMoreJob: Job? = null

  private val _historyState = MutableStateFlow<List<HistoryEntry>>(emptyList())
  val historyState: StateFlow<List<HistoryEntry>> = _historyState.asStateFlow()

  private val _offlinePlaylists = MutableStateFlow<List<CollectionDetail>>(emptyList())
  val offlinePlaylists: StateFlow<List<CollectionDetail>> = _offlinePlaylists.asStateFlow()
  private val _offlineTracks = MutableStateFlow<List<OfflineTrack>>(emptyList())
  val offlineTracks: StateFlow<List<OfflineTrack>> = _offlineTracks.asStateFlow()
  private val _downloadingIds = MutableStateFlow<Set<String>>(emptySet())
  val downloadingIds: StateFlow<Set<String>> = _downloadingIds.asStateFlow()

  private val _playerState = MutableStateFlow(PlayerUiState())
  val playerState: StateFlow<PlayerUiState> = _playerState.asStateFlow()

  private val _heatmap = MutableStateFlow<Heatmap?>(null)
  val heatmap: StateFlow<Heatmap?> = _heatmap.asStateFlow()
  private var heatmapVideoId: String? = null

  private val _videoMode = MutableStateFlow<VideoModeState?>(null)
  val videoMode: StateFlow<VideoModeState?> = _videoMode.asStateFlow()
  private var videoResolveJob: Job? = null

  private val _jamState = MutableStateFlow(JamUiState())
  val jamState: StateFlow<JamUiState> = _jamState.asStateFlow()
  private var jamClient: JamClient? = null
  private var jamDesiredPlaying: Boolean? = null
  private var jamLastTickMs: Long = 0L
  private var jamLastSignature: String = ""

  private val _sleepTimerEndsAt = MutableStateFlow<Long?>(null)
  val sleepTimerEndsAt: StateFlow<Long?> = _sleepTimerEndsAt.asStateFlow()

  private val _abLoop = MutableStateFlow<AbLoopState?>(null)
  val abLoop: StateFlow<AbLoopState?> = _abLoop.asStateFlow()
  private var abLoopSoughtMs: Long = 0L

  private var controllerFuture: ListenableFuture<MediaController>? = null
  private var mediaController: MediaController? = null

  private var activeTrack: Track? = null
  private var activeStream: ResolvedAudio? = null
  private var originalQueue: List<Track> = emptyList()
  private var queue: List<Track> = emptyList()
  private var queueIndex: Int = -1
  private var shuffleEnabled: Boolean = false
  private var repeatMode: RepeatMode = RepeatMode.OFF
  private var hlsRetryForVideoId: String? = null

  private var homeJob: Job? = null
  private var exploreJob: Job? = null
  private var moodJob: Job? = null
  private var libraryJob: Job? = null
  private var collectionJob: Job? = null
  private var artistJob: Job? = null
  private var searchJob: Job? = null
  private var resolveJob: Job? = null
  private var lyricsJob: Job? = null
  private var relatedJob: Job? = null
  private var progressJob: Job? = null

  // Full play-history tracking (upstream history.rs semantics): a row opens when the
  // song actually starts playing, progress is saved every ~30 s, and it ends with a
  // reason (done/changed/stopped/quit/crash).
  private var activePlayId: ULong? = null
  private var activePlayTrack: Track? = null
  private var activePlayHeardMs: Long = 0L
  private var activePlaySavedMs: Long = 0L
  private var pendingPlayTrack: Track? = null
  private var playStarting: Boolean = false

  // Crossfade / gapless transition state (Media3 has no built-in crossfade).
  private var crossfadeArmedVideoId: String? = null
  private var crossfadeJob: Job? = null

  // Gapless: the next song is resolved ahead and queued in Media3, so the player hands
  // over without a gap. With gapless off the queue is left alone and the end waits a beat.
  private data class PrefetchedNext(
    val videoId: String,
    val track: Track,
    val stream: ResolvedAudio,
    val queueIndex: Int,
  )
  private var prefetchedNext: PrefetchedNext? = null
  private var prefetchJob: Job? = null
  private var prefetchingVideoId: String? = null
  private var pendingAdvanceJob: Job? = null

  private val bridgeListener = object : PlaybackBridge.Listener {
    override fun hasNext(): Boolean = hasNextTrack()
    override fun hasPrevious(): Boolean = hasPreviousTrack()
    override fun onSkipToNext() {
      playNext()
    }

    override fun onSkipToPrevious() {
      playPrevious()
    }

    override suspend fun fetchSkipSegments(videoId: String): List<SkipSegment> {
      return repository.fetchSkipSegments(videoId).getOrDefault(emptyList())
    }

    override fun onSponsorSkipped() {
      repository.postNotice("Segmen non-musik dilewati otomatis (SponsorBlock)")
    }
  }

  private val playerListener = object : Player.Listener {
    override fun onIsPlayingChanged(isPlaying: Boolean) {
      updatePlayerState()
      if (isPlaying) {
        ensurePlayStarted()
        startProgressTicker()
      } else {
        flushPlayProgress()
        stopProgressTicker()
      }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
      val prefetched = prefetchedNext
      if (
        reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
        prefetched != null &&
        mediaItem?.mediaId == prefetched.videoId
      ) {
        promotePrefetched(prefetched)
        return
      }
      updatePlayerState()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
      updatePlayerState()
      if (playbackState == Player.STATE_ENDED) {
        finishActivePlay("done")
        clearPrefetch(removeQueued = false)
        if (repeatMode == RepeatMode.ONE) {
          activeTrack?.let { pendingPlayTrack = it }
          mediaController?.let { ctrl ->
            ctrl.seekTo(0L)
            ctrl.play()
          }
        } else if (hasNextTrack()) {
          if (PlaybackOptionsStore.gapless()) {
            playNext()
          } else {
            // Gapless off: leave a short silent gap before the next song starts.
            pendingAdvanceJob?.cancel()
            pendingAdvanceJob = viewModelScope.launch {
              delay(350L)
              pendingAdvanceJob = null
              if (mediaController?.playbackState == Player.STATE_ENDED) playNext()
            }
          }
        } else {
          stopProgressTicker()
        }
      }
    }

    override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
      updatePlayerState()
    }

    @OptIn(UnstableApi::class)
    override fun onPlayerError(error: PlaybackException) {
      val track = activeTrack
      val stream = activeStream
      val httpCode = findHttpStatusCode(error)
      if (
        track != null &&
        stream != null &&
        httpCode == 403 &&
        !stream.isHls &&
        stream.origin == StreamOrigin.VISION_OS &&
        hlsRetryForVideoId != track.videoId
      ) {
        hlsRetryForVideoId = track.videoId
        val resumePosMs = mediaController?.currentPosition?.coerceAtLeast(0L) ?: 0L
        repository.markVisionosHls()
        repository.postNotice("Stream progressive dibatasi (403); beralih ke HLS…")
        resolveAndPlay(track, resumePositionMs = resumePosMs)
        return
      }
      val msg = when {
        httpCode != null -> "Gagal memutar audio (HTTP $httpCode)"
        else -> "Gagal memutar audio: ${error.localizedMessage ?: error.errorCodeName}"
      }
      finishActivePlay("stopped")
      _playerState.value = _playerState.value.copy(
        isResolving = false,
        isBuffering = false,
        isPlaying = false,
      )
      repository.postNotice(msg)
    }
  }

  init {
    AudioFxStore.init(application)
    ScrobbleManager.init(application)
    PlaybackBridge.attach(bridgeListener)
    repository.initialize()
    connectMediaController()
    if (repository.state.value is CoreState.Ready) {
      loadHome()
      loadExplore()
      loadLibrary()
    }
    loadHistory()
    loadOfflinePlaylists()
    loadOfflineTracks()
  }

  private fun connectMediaController() {
    val context = getApplication<Application>()
    val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
    val future = MediaController.Builder(context, token).buildAsync()
    controllerFuture = future
    future.addListener(
      {
        runCatching {
          val controller = future.get()
          mediaController = controller
          controller.addListener(playerListener)
          updatePlayerState()
          if (controller.isPlaying) {
            startProgressTicker()
          }
        }
      },
      ContextCompat.getMainExecutor(context),
    )
  }

  private fun startProgressTicker() {
    if (progressJob?.isActive == true) return
    progressJob = viewModelScope.launch {
      while (isActive) {
        checkSleepTimer()
        val ctrl = mediaController ?: break
        val pos = ctrl.currentPosition.coerceAtLeast(0L)
        val dur = resolvedDurationMs(ctrl)
        val current = _playerState.value
        if (current.positionMs != pos || current.durationMs != dur) {
          _playerState.value = current.copy(positionMs = pos, durationMs = dur)
        }
        if (ctrl.isPlaying) {
          ensurePlayStarted()
          maybeStartCrossfade(ctrl, pos, dur)
          syncPrefetch(ctrl, pos, dur)
          activePlayHeardMs = maxOf(activePlayHeardMs, pos)
          ScrobbleManager.onProgress(activePlayTrack, activePlayHeardMs, dur)
          if (activePlayHeardMs - activePlaySavedMs >= 30_000L) {
            flushPlayProgress()
          }
        }
        // A-B repeat: jump back to A once B is reached (not for Jam guests).
        val ab = _abLoop.value
        val jamNow = _jamState.value
        if (
          ab != null &&
          ab.endMs != null &&
          !(jamNow.active && !jamNow.isHost) &&
          activeTrack?.videoId == ab.videoId &&
          ctrl.isPlaying
        ) {
          val latest = if (dur > 0L) (dur - 500L).coerceAtLeast(0L) else Long.MAX_VALUE
          val endMs = minOf(ab.endMs ?: Long.MAX_VALUE, latest)
          if (endMs >= ab.startMs + 1_000L && pos >= endMs && System.currentTimeMillis() - abLoopSoughtMs > 400L) {
            abLoopSoughtMs = System.currentTimeMillis()
            ctrl.seekTo(ab.startMs)
          }
        }
        // Jam room sync: host broadcasts queue/tick; guest follows desired play state.
        val jam = _jamState.value
        if (jam.active) {
          if (jam.isHost) {
            val nowMs = System.currentTimeMillis()
            if (nowMs - jamLastTickMs >= 1000L) {
              jamLastTickMs = nowMs
              val sig = buildString {
                append(activeTrack?.videoId ?: "")
                append('|').append(queueIndex)
                queue.forEach { append('|').append(it.videoId) }
              }
              val client = jamClient
              if (client != null) {
                if (sig != jamLastSignature) {
                  jamLastSignature = sig
                  client.sendState(queue, queueIndex, activeTrack?.videoId ?: "", pos, ctrl.isPlaying)
                } else {
                  client.sendTick(activeTrack?.videoId ?: "", pos, ctrl.isPlaying)
                }
              }
            }
          } else {
            val desired = jamDesiredPlaying
            if (desired != null && ctrl.isPlaying != desired) {
              if (desired) ctrl.play() else ctrl.pause()
            }
          }
        }
        delay(250L)
      }
    }
  }

  private fun stopProgressTicker() {
    progressJob?.cancel()
    progressJob = null
  }

  private fun resolvedDurationMs(ctrl: MediaController?): Long {
    val fromPlayer = ctrl?.duration?.takeIf { it > 0L }
    if (fromPlayer != null) return fromPlayer
    val fromTrack = activeTrack?.durationSecs?.toLong()?.times(1000L)
    return fromTrack?.takeIf { it > 0L } ?: 0L
  }

  fun loadHome(force: Boolean = false) {
    if (!force && _homeState.value is HomeUiState.Success) return
    if (repository.state.value !is CoreState.Ready) return
    homeJob?.cancel()
    _homeState.value = HomeUiState.Loading
    homeJob = viewModelScope.launch {
      repository.loadHomeShelves()
        .onSuccess { shelves ->
          _homeState.value = HomeUiState.Success(shelves)
        }
        .onFailure { err ->
          _homeState.value = HomeUiState.Error(err.message ?: "Gagal memuat Beranda.")
        }
    }
  }

  fun loadExplore(force: Boolean = false) {
    if (!force && _exploreState.value is ExploreUiState.Success) return
    if (repository.state.value !is CoreState.Ready) return
    exploreJob?.cancel()
    _exploreState.value = ExploreUiState.Loading
    exploreJob = viewModelScope.launch {
      repository.loadExplore()
        .onSuccess { page ->
          _exploreState.value = ExploreUiState.Success(page)
        }
        .onFailure { err ->
          _exploreState.value = ExploreUiState.Error(err.message ?: "Gagal memuat Jelajah.")
        }
    }
  }

  fun openMood(mood: MoodItem) {
    moodJob?.cancel()
    _moodState.value = MoodDetailState.Loading(mood)
    moodJob = viewModelScope.launch {
      repository.browseMood(mood.browseId, mood.params)
        .onSuccess { shelves ->
          _moodState.value = MoodDetailState.Success(mood, shelves)
        }
        .onFailure { err ->
          _moodState.value = MoodDetailState.Error(
            mood,
            err.message ?: "Gagal memuat kategori ${mood.title}.",
          )
        }
    }
  }

  fun closeMood() {
    moodJob?.cancel()
    _moodState.value = MoodDetailState.Closed
  }

  fun loadLibrary(force: Boolean = false) {
    if (!force && _libraryState.value is LibraryUiState.Success) return
    if (repository.state.value !is CoreState.Ready) return
    libraryJob?.cancel()
    _libraryState.value = LibraryUiState.Loading
    libraryJob = viewModelScope.launch {
      repository.loadLibrary()
        .onSuccess { page ->
          _libraryState.value = LibraryUiState.Success(page)
        }
        .onFailure { err ->
          _libraryState.value = LibraryUiState.Error(err.message ?: "Gagal memuat Koleksi.")
        }
    }
  }

  fun openCollection(browseId: String, title: String = "Memuat koleksi…") {
    collectionJob?.cancel()
    _collectionState.value = CollectionDetailState.Loading(title)
    collectionJob = viewModelScope.launch {
      repository.openCollection(browseId)
        .onSuccess { detail ->
          _collectionState.value = CollectionDetailState.Success(detail)
          loadOfflinePlaylists()
        }
        .onFailure { err ->
          _collectionState.value = CollectionDetailState.Error(
            title = title,
            browseId = browseId,
            message = err.message ?: "Gagal membuka koleksi.",
          )
        }
    }
  }

  fun closeCollection() {
    collectionJob?.cancel()
    _collectionState.value = CollectionDetailState.Closed
  }

  fun openArtist(browseId: String?, rawName: String) {
    val cleanName = extractPrimaryArtistName(rawName).ifBlank { rawName.trim().ifBlank { "Artis" } }
    artistJob?.cancel()
    _artistState.value = ArtistDetailState.Loading(cleanName)
    artistJob = viewModelScope.launch {
      val resolvedId = if (!browseId.isNullOrBlank()) {
        browseId
      } else {
        repository.findArtist(cleanName).getOrNull()
      }
      if (resolvedId.isNullOrBlank()) {
        _artistState.value = ArtistDetailState.Error(
          browseId = null,
          name = cleanName,
          message = "Profil artis \"$cleanName\" tidak ditemukan di YouTube Music.",
        )
        return@launch
      }
      repository.openArtist(resolvedId)
        .onSuccess { page ->
          _artistState.value = ArtistDetailState.Success(page)
        }
        .onFailure { err ->
          _artistState.value = ArtistDetailState.Error(
            browseId = resolvedId,
            name = cleanName,
            message = err.message ?: "Gagal membuka halaman artis.",
          )
        }
    }
  }

  fun closeArtist() {
    artistJob?.cancel()
    _artistState.value = ArtistDetailState.Closed
  }

  private fun extractPrimaryArtistName(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val first = trimmed
      .split(",", "&", "·", " feat. ", " ft. ", ignoreCase = true)
      .firstOrNull()
      ?.trim()
    return first.orEmpty().ifBlank { trimmed }
  }

  fun search(rawQuery: String) {
    val query = rawQuery.trim()
    if (query.isEmpty()) {
      searchJob?.cancel()
      _searchState.value = SearchUiState.Idle
      return
    }
    searchJob?.cancel()
    queueLinkSearch(query)
  }

  /** Handles links opened from Android intents (open with Aeri / share). */
  fun handleLink(text: String) {
    val query = text.trim()
    if (query.isEmpty()) return
    if (query.contains("aerimusic.app/jam") || query.startsWith("aeri://jam")) {
      val code = runCatching { Uri.parse(query).getQueryParameter("c") }.getOrNull()
        ?: query.substringAfter("c=", "").substringBefore('&')
      if (!code.isNullOrBlank()) {
        joinJamRoom(code)
        return
      }
    }
    searchJob?.cancel()
    queueLinkSearch(query)
  }

  private fun queueLinkSearch(query: String) {
    _searchState.value = SearchUiState.Loading(query)
    searchJob = viewModelScope.launch {
      val parsed = repository.parseLink(query)
      when (parsed) {
        is ParsedLink.Song -> {
          val linkTrack = Track(
            videoId = parsed.id,
            title = "Lagu dari tautan",
            artist = parsed.id,
            artistId = null,
            album = null,
            albumId = null,
            durationSecs = null,
            thumbnailUrl = null,
            explicit = false,
            isVideo = false,
          )
          _searchState.value = SearchUiState.Success(query, listOf(linkTrack))
          playTrack(linkTrack, listOf(linkTrack))
        }
        is ParsedLink.Page -> {
          when (val target = parsed.target) {
            is LinkTarget.Album -> openCollection(target.browseId, "Album")
            is LinkTarget.Artist -> openArtist(target.browseId, "Artis")
            is LinkTarget.Playlist -> openCollection(target.playlistId, "Playlist")
          }
          _searchState.value = SearchUiState.Idle
        }
        is ParsedLink.Search -> performTrackSearch(parsed.query, parsed.query)
        is ParsedLink.External -> resolveExternal(parsed.service, parsed.kind, parsed.url, query)
        is ParsedLink.Resolve -> performTrackSearch(parsed.url, parsed.url)
        null -> performTrackSearch(query, query)
      }
    }
  }

  private suspend fun resolveExternal(service: String, kind: String, url: String, label: String) {
    _searchState.value = SearchUiState.Loading(label)
    repository.resolveExternalLink(service, kind, url)
      .onSuccess { tracks ->
        if (tracks.isEmpty()) {
          _searchState.value = SearchUiState.Error(
            label,
            "Tidak ada hasil di YouTube Music untuk tautan $service ini.",
          )
        } else {
          _searchState.value = SearchUiState.Success(label, tracks)
          playTrack(tracks.first(), tracks)
        }
      }
      .onFailure { err ->
        _searchState.value = SearchUiState.Error(label, err.message ?: "Gagal membuka tautan $service.")
      }
  }

  private suspend fun performTrackSearch(query: String, label: String) {
    _searchState.value = SearchUiState.Loading(label)
    repository.searchTracks(query)
      .onSuccess { tracks ->
        _searchState.value = SearchUiState.Success(label, tracks)
      }
      .onFailure { err ->
        _searchState.value = SearchUiState.Error(label, err.message ?: "Pencarian gagal.")
      }
  }

  fun playCard(card: Card) {
    val videoId = card.videoId
    if (!videoId.isNullOrBlank()) {
      val track = Track(
        videoId = videoId,
        title = card.title,
        artist = card.subtitle.ifBlank { "YouTube Music" },
        artistId = null,
        album = null,
        albumId = null,
        durationSecs = null,
        thumbnailUrl = card.thumbnailUrl,
        explicit = false,
        isVideo = false,
      )
      playTrack(track, listOf(track))
      return
    }
    when (val target = card.target) {
      is LinkTarget.Album -> openCollection(target.browseId, card.title)
      is LinkTarget.Artist -> openArtist(target.browseId, card.title)
      is LinkTarget.Playlist -> openCollection(target.playlistId, card.title)
      null -> repository.postNotice("Item ini belum memiliki tautan koleksi yang didukung.")
    }
  }

  fun playAll(tracks: List<Track>, startIndex: Int = 0) {
    if (tracks.isEmpty()) return
    shuffleEnabled = false
    originalQueue = tracks
    queue = tracks
    queueIndex = startIndex.coerceIn(0, tracks.lastIndex)
    hlsRetryForVideoId = null
    resolveAndPlay(queue[queueIndex], resumePositionMs = 0L)
  }

  fun shufflePlay(tracks: List<Track>) {
    if (tracks.isEmpty()) return
    shuffleEnabled = true
    originalQueue = tracks
    queue = repository.shuffleTracks(tracks, null)
    queueIndex = 0
    hlsRetryForVideoId = null
    resolveAndPlay(queue[0], resumePositionMs = 0L)
  }

  fun playTrack(track: Track, newQueue: List<Track>? = null) {
    val jam = _jamState.value
    if (jam.active && !jam.isHost) {
      if (!jam.queue) {
        repository.postNotice("Host mematikan tambah lagu di Jam.")
        return
      }
      jamClient?.request(JamCmd.Next(track, false))
      repository.postNotice("\"${track.title}\" dikirim ke antrean Jam.")
      return
    }
    if (newQueue != null && newQueue.isNotEmpty()) {
      originalQueue = newQueue
      queue = if (shuffleEnabled && newQueue.size > 1) {
        val rest = repository.shuffleTracks(
          newQueue.filter { it.videoId != track.videoId },
          track.videoId,
        )
        listOf(track) + rest
      } else {
        newQueue
      }
      queueIndex = queue.indexOfFirst { it.videoId == track.videoId }.coerceAtLeast(0)
    } else if (queue.none { it.videoId == track.videoId }) {
      originalQueue = listOf(track)
      queue = listOf(track)
      queueIndex = 0
    } else {
      queueIndex = queue.indexOfFirst { it.videoId == track.videoId }
    }
    hlsRetryForVideoId = null
    resolveAndPlay(track, resumePositionMs = 0L)
  }

  fun playQueueItem(index: Int) {
    if (index !in queue.indices) return
    queueIndex = index
    hlsRetryForVideoId = null
    resolveAndPlay(queue[index], resumePositionMs = 0L)
  }

  fun removeFromQueue(index: Int) {
    if (index !in queue.indices) return
    val removed = queue[index]
    clearPrefetch(removeQueued = true)
    val mutable = queue.toMutableList()
    mutable.removeAt(index)
    queue = mutable
    originalQueue = originalQueue.filterNot { it.videoId == removed.videoId }
    if (mutable.isEmpty()) {
      queueIndex = -1
    } else if (index < queueIndex) {
      queueIndex -= 1
    } else if (index == queueIndex) {
      queueIndex = queueIndex.coerceAtMost(mutable.lastIndex)
      resolveAndPlay(queue[queueIndex], resumePositionMs = 0L)
      return
    }
    updatePlayerState()
  }

  fun toggleShuffle() {
    val current = activeTrack
    clearPrefetch(removeQueued = true)
    shuffleEnabled = !shuffleEnabled
    if (queue.size > 1 && current != null) {
      if (shuffleEnabled) {
        val rest = repository.shuffleTracks(
          originalQueue.filter { it.videoId != current.videoId },
          current.videoId,
        )
        queue = listOf(current) + rest
        queueIndex = 0
      } else {
        queue = originalQueue.ifEmpty { queue }
        queueIndex = queue.indexOfFirst { it.videoId == current.videoId }.coerceAtLeast(0)
      }
    }
    updatePlayerState()
  }

  fun cycleRepeatMode() {
    clearPrefetch(removeQueued = true)
    repeatMode = when (repeatMode) {
      RepeatMode.OFF -> RepeatMode.ALL
      RepeatMode.ALL -> RepeatMode.ONE
      RepeatMode.ONE -> RepeatMode.OFF
    }
    updatePlayerState()
  }

  fun seekTo(targetMs: Long) {
    val safeTarget = targetMs.coerceAtLeast(0L)
    _playerState.value = _playerState.value.copy(positionMs = safeTarget)
    val jam = _jamState.value
    if (jam.active && !jam.isHost) {
      jamClient?.request(JamCmd.Seek(safeTarget))
      return
    }
    mediaController?.seekTo(safeTarget)
  }

  fun loadLyricsFor(track: Track, force: Boolean = false) {
    if (!force) {
      val current = _lyricsState.value
      if (current is LyricsUiState.Success && current.videoId == track.videoId) return
      if (current is LyricsUiState.Empty && current.videoId == track.videoId) return
      if (current is LyricsUiState.Loading && current.videoId == track.videoId) return
    }
    lyricsJob?.cancel()
    _lyricsState.value = LyricsUiState.Loading(track.videoId)
    lyricsJob = viewModelScope.launch {
      repository.fetchLyrics(
        videoId = track.videoId,
        title = track.title,
        artist = track.artist,
        album = track.album,
        durationSecs = track.durationSecs,
      )
        .onSuccess { result ->
          if (activeTrack?.videoId != track.videoId) return@onSuccess
          _lyricsState.value = if (result == null || result.lines.isEmpty()) {
            LyricsUiState.Empty(track.videoId)
          } else {
            LyricsUiState.Success(track.videoId, result)
          }
        }
        .onFailure { err ->
          if (activeTrack?.videoId != track.videoId) return@onFailure
          _lyricsState.value = LyricsUiState.Error(
            track.videoId,
            err.message ?: "Gagal memuat lirik.",
          )
        }
    }
  }

  private fun resolveAndPlay(track: Track, resumePositionMs: Long) {
    finishActivePlay("changed")
    pendingAdvanceJob?.cancel()
    pendingAdvanceJob = null
    clearPrefetch(removeQueued = false)
    if (_abLoop.value?.videoId != track.videoId) _abLoop.value = null
    pendingPlayTrack = track
    activeTrack = track
    resolveJob?.cancel()
    _playerState.value = _playerState.value.copy(
      isResolving = true,
      isBuffering = true,
      currentVideoId = track.videoId,
      title = track.title,
      subtitle = track.artist.ifBlank { "YouTube Music" },
      artistId = track.artistId,
      artworkUrl = track.thumbnailUrl,
      qualityBadge = null,
      positionMs = resumePositionMs,
      durationMs = track.durationSecs?.toLong()?.times(1000L) ?: 0L,
      queue = queue,
      queueIndex = queueIndex,
      shuffleEnabled = shuffleEnabled,
      repeatMode = repeatMode,
      hasNext = hasNextTrack(),
      hasPrevious = hasPreviousTrack(),
    )
    loadLyricsFor(track)
    loadHeatmapFor(track)
    _ratingState.value = SongRating.NONE
    viewModelScope.launch {
      repository.songRating(track.videoId).onSuccess { rating ->
        if (activeTrack?.videoId == track.videoId) _ratingState.value = rating
      }
    }

    resolveJob = viewModelScope.launch {
      val offline = withContext(Dispatchers.IO) {
        val cached = _offlineTracks.value.firstOrNull { it.track.videoId == track.videoId }
        if (cached != null && File(cached.filePath).isFile) cached else null
      }
      if (offline != null) {
        val localStream = offlineResolvedAudio(track, offline.filePath, offline.mimeType)
        activeStream = localStream
        _playerState.value = _playerState.value.copy(
          isResolving = false,
          qualityBadge = "Offline",
        )
        startMedia3Playback(track, localStream, resumePositionMs)
        return@launch
      }
      repository.resolveAudio(track.videoId)
        .onSuccess { stream ->
          activeStream = stream
          val badge = formatQualityBadge(stream)
          _playerState.value = _playerState.value.copy(
            isResolving = false,
            qualityBadge = badge,
          )
          startMedia3Playback(track, stream, resumePositionMs)
        }
        .onFailure { err ->
          _playerState.value = _playerState.value.copy(
            isResolving = false,
            isBuffering = false,
            isPlaying = false,
          )
          repository.postNotice(err.message ?: "Gagal mengambil stream audio.")
        }
    }
  }

  private fun loadHeatmapFor(track: Track) {
    if (heatmapVideoId == track.videoId) return
    heatmapVideoId = track.videoId
    _heatmap.value = null
    viewModelScope.launch {
      val result = HeatmapClient.fetch(track.videoId)
      if (heatmapVideoId == track.videoId) {
        val durSecs = track.durationSecs?.toFloat() ?: 0f
        _heatmap.value = if (result != null && (durSecs <= 0f || result.fits(durSecs))) result else null
      }
    }
  }

  /** Opens full-screen video mode for the active song (resolve first, then pause audio). */
  fun openVideoMode() {
    val track = activeTrack ?: return
    if (_videoMode.value != null) return
    videoResolveJob?.cancel()
    val startPos = mediaController?.currentPosition?.coerceAtLeast(0L) ?: 0L
    repository.postNotice("Menyiapkan video…")
    videoResolveJob = viewModelScope.launch {
      val resolved: ResolvedVideo? = withContext(Dispatchers.IO) { VideoResolver.resolve(track.videoId) }
      if (resolved == null) {
        repository.postNotice("Video tidak tersedia untuk lagu ini. Tetap memutar audio.")
        return@launch
      }
      if (activeTrack?.videoId != track.videoId) return@launch
      mediaController?.pause()
      _videoMode.value = VideoModeState(
        videoId = track.videoId,
        title = track.title,
        artist = track.artist,
        url = resolved.url,
        userAgent = resolved.userAgent,
        mimeType = resolved.mimeType,
        startPositionMs = startPos,
      )
    }
  }

  /** Closes video mode and resumes audio playback at the video's position. */
  fun closeVideoMode(positionMs: Long) {
    _videoMode.value = null
    val safePos = positionMs.coerceAtLeast(0L)
    mediaController?.seekTo(safePos)
    mediaController?.play()
  }

  private fun startMedia3Playback(
    track: Track,
    stream: ResolvedAudio,
    resumePositionMs: Long,
  ) {
    val ctrl = mediaController ?: run {
      repository.postNotice("Media3 service belum siap, coba lagi.")
      return
    }
    YtmOkHttpFactory.setActiveUserAgent(stream.userAgent)
    ctrl.setMediaItem(buildMediaItem(track, stream), resumePositionMs)
    ctrl.prepare()
    ctrl.play()
    if (_jamState.value.active && !_jamState.value.isHost && jamDesiredPlaying == false) {
      ctrl.pause()
    }
  }

  private fun buildMediaItem(track: Track, stream: ResolvedAudio): MediaItem {
    val extras = Bundle().apply {
      putString(PlaybackService.EXTRA_USER_AGENT, stream.userAgent)
      putBoolean(PlaybackService.EXTRA_IS_HLS, stream.isHls)
      putString(PlaybackService.EXTRA_ORIGIN, stream.origin.name)
      stream.loudnessDb?.let { putFloat(PlaybackService.EXTRA_LOUDNESS_DB, it) }
    }
    val metadata = MediaMetadata.Builder()
      .setTitle(track.title)
      .setArtist(track.artist.ifBlank { "YouTube Music" })
      .setAlbumTitle(track.album)
      .setArtworkUri(track.thumbnailUrl?.let { Uri.parse(it) })
      .setExtras(extras)
      .build()
    val mimeType = if (stream.isHls) MimeTypes.APPLICATION_M3U8 else stream.mimeType
    return MediaItem.Builder()
      .setMediaId(track.videoId)
      .setUri(stream.url)
      .setMimeType(mimeType)
      .setMediaMetadata(metadata)
      .build()
  }

  private fun offlineResolvedAudio(track: Track, filePath: String, mimeType: String): ResolvedAudio =
    ResolvedAudio(
      videoId = track.videoId,
      url = Uri.fromFile(File(filePath)).toString(),
      userAgent = "",
      mimeType = mimeType,
      codec = when {
        mimeType.contains("webm", ignoreCase = true) ||
          mimeType.contains("opus", ignoreCase = true) -> AudioCodec.OPUS
        mimeType.contains("mp4", ignoreCase = true) ||
          mimeType.contains("m4a", ignoreCase = true) -> AudioCodec.AAC
        else -> AudioCodec.UNKNOWN
      },
      bitrateBps = 0u,
      origin = StreamOrigin.IOS_PRODUCER,
      isHls = false,
      loudnessDb = null,
      expiresAtSecs = null,
    )

  private fun ensurePlayStarted() {
    if (activePlayId != null || playStarting) return
    val track = pendingPlayTrack ?: activeTrack ?: return
    pendingPlayTrack = null
    activePlayTrack = track
    activePlayHeardMs = mediaController?.currentPosition?.coerceAtLeast(0L) ?: 0L
    activePlaySavedMs = activePlayHeardMs
    val heardAtStart = activePlayHeardMs
    ScrobbleManager.onTrackStarted(track)
    playStarting = true
    viewModelScope.launch {
      repository.beginPlay(track).onSuccess { id ->
        playStarting = false
        if (activePlayTrack?.videoId == track.videoId && activePlayId == null) {
          activePlayId = id
        } else {
          repository.finishPlay(id, "changed", heardAtStart.toULong())
        }
      }.onFailure {
        playStarting = false
      }
    }
  }

  private fun flushPlayProgress() {
    val id = activePlayId ?: return
    val heard = activePlayHeardMs.coerceAtLeast(0L)
    if (heard == activePlaySavedMs) return
    activePlaySavedMs = heard
    viewModelScope.launch {
      repository.updatePlayProgress(id, heard.toULong())
    }
  }

  private fun finishActivePlay(ended: String) {
    val pos = mediaController?.currentPosition?.coerceAtLeast(0L) ?: 0L
    activePlayHeardMs = maxOf(activePlayHeardMs, pos)
    ScrobbleManager.onProgress(activePlayTrack, activePlayHeardMs, resolvedDurationMs(mediaController))
    val id = activePlayId
    val heard = activePlayHeardMs
    activePlayId = null
    activePlayTrack = null
    activePlayHeardMs = 0L
    activePlaySavedMs = 0L
    if (id != null) {
      viewModelScope.launch {
        repository.finishPlay(id, ended, heard.toULong())
        repository.loadHistory(100u).onSuccess { _historyState.value = it }
      }
    }
  }

  private fun hasNextTrack(): Boolean {
    if (queue.isEmpty()) return false
    return queueIndex in 0 until queue.lastIndex || (repeatMode == RepeatMode.ALL && queue.size > 1)
  }

  private fun hasPreviousTrack(): Boolean {
    if (queue.isEmpty()) return false
    return queueIndex > 0 || (repeatMode == RepeatMode.ALL && queue.size > 1)
  }

  /** Starts fading the current song out just before it ends, then advances to the next one. */
  private fun maybeStartCrossfade(ctrl: MediaController, pos: Long, dur: Long) {
    val fadeMs = PlaybackOptionsStore.crossfadeMs()
    if (fadeMs <= 0L || dur <= fadeMs * 2 || repeatMode == RepeatMode.ONE) return
    val track = activeTrack ?: return
    if (crossfadeArmedVideoId == track.videoId) return
    val jam = _jamState.value
    if (jam.active && !jam.isHost) return
    if (!hasNextTransition()) return
    if (pos <= 0L || dur - pos > fadeMs) return
    crossfadeArmedVideoId = track.videoId
    crossfadeJob?.cancel()
    crossfadeJob = viewModelScope.launch {
      val steps = 20
      val stepMs = (fadeMs / steps).coerceAtLeast(20L)
      val fromVolume = ctrl.volume
      for (i in 1..steps) {
        if (!isActive) break
        if (mediaController !== ctrl || activeTrack?.videoId != track.videoId) break
        val remaining = (dur - ctrl.currentPosition).coerceAtLeast(0L)
        val frac = (1f - (i.toFloat() / steps)).coerceIn(0f, 1f)
        val target = (fromVolume * frac * frac).coerceIn(0f, 1f)
        runCatching { ctrl.volume = target }
        if (remaining <= 0L || ctrl.playbackState == Player.STATE_ENDED) break
        delay(stepMs)
      }
      if (mediaController === ctrl) {
        runCatching { ctrl.volume = 1f }
        if (activeTrack?.videoId == track.videoId && ctrl.isPlaying) {
          if (hasNextTrack()) playNext() else if (repeatMode == RepeatMode.ALL) playNext()
        }
      }
    }
  }

  private fun hasNextTransition(): Boolean =
    hasNextTrack() || (repeatMode == RepeatMode.ALL && queue.isNotEmpty())

  private fun nextQueueIndex(): Int? = when {
    queue.isEmpty() -> null
    queueIndex in 0 until queue.lastIndex -> queueIndex + 1
    repeatMode == RepeatMode.ALL -> 0
    else -> null
  }

  /** Resolves the next song near the end of the current one and queues it for gapless handoff. */
  private fun syncPrefetch(ctrl: MediaController, pos: Long, dur: Long) {
    val gaplessOn = PlaybackOptionsStore.gapless() && PlaybackOptionsStore.crossfadeMs() <= 0L
    val nextIdx = nextQueueIndex()
    val nextTrack = nextIdx?.let { queue.getOrNull(it) }
    val queued = prefetchedNext
    if (queued != null) {
      val stale = !gaplessOn || repeatMode == RepeatMode.ONE ||
        nextIdx != queued.queueIndex || nextTrack?.videoId != queued.videoId
      if (stale) clearPrefetch(removeQueued = true)
      return
    }
    if (!gaplessOn || repeatMode == RepeatMode.ONE) {
      if (prefetchingVideoId != null) clearPrefetch(removeQueued = false)
      return
    }
    if (prefetchJob?.isActive == true || prefetchingVideoId != null) return
    val track = activeTrack ?: return
    if (ctrl.currentMediaItem?.mediaId != track.videoId) return
    val jam = _jamState.value
    if (jam.active && !jam.isHost) return
    if (dur <= 0L || pos <= 0L || !hasNextTrack()) return
    val remaining = dur - pos
    if (remaining <= 0L || remaining > 4_000L) return
    val idx = nextIdx ?: return
    val following = nextTrack ?: return
    if (queue.size <= 1 && following.videoId == track.videoId) return
    prefetchingVideoId = following.videoId
    prefetchJob = viewModelScope.launch {
      val offline = withContext(Dispatchers.IO) {
        val cached = _offlineTracks.value.firstOrNull { it.track.videoId == following.videoId }
        if (cached != null && File(cached.filePath).isFile) cached else null
      }
      val stream: ResolvedAudio? = if (offline != null) {
        offlineResolvedAudio(following, offline.filePath, offline.mimeType)
      } else {
        repository.resolveAudio(following.videoId).getOrNull()
      }
      if (prefetchingVideoId != following.videoId) return@launch
      prefetchingVideoId = null
      if (stream == null) return@launch
      if (!PlaybackOptionsStore.gapless() || PlaybackOptionsStore.crossfadeMs() > 0L) return@launch
      if (activeTrack?.videoId != track.videoId) return@launch
      if (nextQueueIndex() != idx || queue.getOrNull(idx)?.videoId != following.videoId) return@launch
      val ctrlNow = mediaController ?: return@launch
      if (ctrlNow.playbackState != Player.STATE_READY && ctrlNow.playbackState != Player.STATE_BUFFERING) return@launch
      if (ctrlNow.mediaItemCount > ctrlNow.currentMediaItemIndex + 1) return@launch
      prefetchedNext = PrefetchedNext(following.videoId, following, stream, idx)
      runCatching { ctrlNow.addMediaItem(buildMediaItem(following, stream)) }
    }
  }

  private fun clearPrefetch(removeQueued: Boolean) {
    prefetchJob?.cancel()
    prefetchJob = null
    prefetchingVideoId = null
    val had = prefetchedNext != null
    prefetchedNext = null
    if (!removeQueued || !had) return
    val ctrl = mediaController ?: return
    val from = ctrl.currentMediaItemIndex + 1
    val count = ctrl.mediaItemCount
    if (count > from) runCatching { ctrl.removeMediaItems(from, count) }
  }

  /** The queued next song started on its own: make it the active track. */
  private fun promotePrefetched(prefetched: PrefetchedNext) {
    prefetchedNext = null
    prefetchJob?.cancel()
    prefetchJob = null
    prefetchingVideoId = null
    pendingAdvanceJob?.cancel()
    pendingAdvanceJob = null
    crossfadeArmedVideoId = null
    finishActivePlay("done")
    queueIndex = prefetched.queueIndex
    hlsRetryForVideoId = null
    pendingPlayTrack = prefetched.track
    activeTrack = prefetched.track
    activeStream = prefetched.stream
    if (_abLoop.value?.videoId != prefetched.track.videoId) _abLoop.value = null
    _playerState.value = _playerState.value.copy(
      isResolving = false,
      isBuffering = false,
      currentVideoId = prefetched.track.videoId,
      title = prefetched.track.title,
      subtitle = prefetched.track.artist.ifBlank { "YouTube Music" },
      artistId = prefetched.track.artistId,
      artworkUrl = prefetched.track.thumbnailUrl,
      qualityBadge = formatQualityBadge(prefetched.stream),
      positionMs = 0L,
      durationMs = prefetched.track.durationSecs?.toLong()?.times(1000L) ?: 0L,
      queue = queue,
      queueIndex = queueIndex,
      shuffleEnabled = shuffleEnabled,
      repeatMode = repeatMode,
      hasNext = hasNextTrack(),
      hasPrevious = hasPreviousTrack(),
    )
    loadLyricsFor(prefetched.track)
    loadHeatmapFor(prefetched.track)
    _ratingState.value = SongRating.NONE
    viewModelScope.launch {
      repository.songRating(prefetched.track.videoId).onSuccess { rating ->
        if (activeTrack?.videoId == prefetched.track.videoId) _ratingState.value = rating
      }
    }
    if (mediaController?.isPlaying == true) ensurePlayStarted()
    // Drop the finished item from Media3's queue so the list never grows past two.
    val ctrl = mediaController
    if (ctrl != null) {
      val finished = ctrl.currentMediaItemIndex
      if (finished > 0) {
        viewModelScope.launch {
          delay(50L)
          if (mediaController === ctrl && ctrl.currentMediaItemIndex == finished && activeTrack?.videoId == prefetched.track.videoId) {
            runCatching { ctrl.removeMediaItems(0, finished) }
          }
        }
      }
    }
  }

  fun playNext() {
    pendingAdvanceJob?.cancel()
    pendingAdvanceJob = null
    crossfadeArmedVideoId = null
    crossfadeJob?.cancel()
    mediaController?.let { runCatching { it.volume = 1f } }
    val jam = _jamState.value
    if (jam.active && !jam.isHost) {
      jamClient?.request(JamCmd.Skip)
      return
    }
    val nextIdx = nextQueueIndex() ?: return
    clearPrefetch(removeQueued = false)
    queueIndex = nextIdx
    hlsRetryForVideoId = null
    resolveAndPlay(queue[queueIndex], resumePositionMs = 0L)
  }

  fun playPrevious() {
    val jam = _jamState.value
    if (jam.active && !jam.isHost) {
      jamClient?.request(JamCmd.Prev)
      return
    }
    val ctrl = mediaController
    if (ctrl != null && ctrl.currentPosition > 3_000L) {
      seekTo(0L)
      return
    }
    if (queue.isEmpty()) return
    val prevIdx = when {
      queueIndex > 0 -> queueIndex - 1
      repeatMode == RepeatMode.ALL -> queue.lastIndex
      else -> {
        seekTo(0L)
        return
      }
    }
    queueIndex = prevIdx
    hlsRetryForVideoId = null
    resolveAndPlay(queue[queueIndex], resumePositionMs = 0L)
  }

  private fun updatePlayerState() {
    val ctrl = mediaController
    val track = activeTrack
    val meta = ctrl?.mediaMetadata
    val stream = activeStream
    val pos = ctrl?.currentPosition?.coerceAtLeast(0L) ?: _playerState.value.positionMs
    val dur = resolvedDurationMs(ctrl)
    _playerState.value = PlayerUiState(
      connected = ctrl != null,
      isPlaying = ctrl?.isPlaying == true,
      isBuffering = ctrl?.playbackState == Player.STATE_BUFFERING || _playerState.value.isResolving,
      isResolving = _playerState.value.isResolving,
      currentVideoId = track?.videoId ?: ctrl?.currentMediaItem?.mediaId,
      title = track?.title ?: meta?.title?.toString()?.takeIf { it.isNotBlank() }
        ?: "Belum ada lagu diputar",
      subtitle = track?.artist?.takeIf { it.isNotBlank() }
        ?: meta?.artist?.toString()?.takeIf { it.isNotBlank() }
        ?: "Pilih lagu dari Beranda, Jelajah, atau Cari",
      artistId = track?.artistId,
      artworkUrl = track?.thumbnailUrl ?: meta?.artworkUri?.toString(),
      qualityBadge = stream?.let { formatQualityBadge(it) },
      positionMs = pos,
      durationMs = dur,
      shuffleEnabled = shuffleEnabled,
      repeatMode = repeatMode,
      queue = queue,
      queueIndex = queueIndex,
      hasNext = hasNextTrack(),
      hasPrevious = hasPreviousTrack(),
    )
  }

  private fun formatQualityBadge(stream: ResolvedAudio): String {
    val codec = when (stream.codec) {
      AudioCodec.OPUS -> "Opus"
      AudioCodec.AAC -> if (stream.isHls) "AAC HLS" else "AAC"
      AudioCodec.UNKNOWN -> if (stream.isHls) "HLS" else "Audio"
    }
    val kbps = stream.bitrateBps / 1000u
    return if (kbps > 0u) "$codec · $kbps kbps" else codec
  }

  @OptIn(UnstableApi::class)
  private fun findHttpStatusCode(error: PlaybackException): Int? {
    var cause: Throwable? = error.cause
    while (cause != null) {
      if (cause is HttpDataSource.InvalidResponseCodeException) {
        return cause.responseCode
      }
      cause = cause.cause
    }
    return null
  }

  fun togglePlayPause() {
    val jam = _jamState.value
    if (jam.active && !jam.isHost) {
      if (!jam.control) {
        repository.postNotice("Hanya host yang bisa mengontrol pemutaran di Jam.")
        return
      }
      jamClient?.request(JamCmd.Toggle)
      return
    }
    val ctrl = mediaController ?: return
    if (ctrl.isPlaying) {
      ctrl.pause()
    } else if (ctrl.mediaItemCount > 0) {
      ctrl.play()
    } else {
      activeTrack?.let { resolveAndPlay(it, resumePositionMs = 0L) }
    }
  }

  fun onCookieCaptured(cookieHeader: String) {
    repository.onCookieCaptured(cookieHeader)
    loadHome(force = true)
    loadExplore(force = true)
    loadLibrary(force = true)
  }

  fun logout() {
    repository.logout()
    loadHome(force = true)
    loadExplore(force = true)
    loadLibrary(force = true)
  }

  fun warmSolver() {
    repository.warmSolver()
  }

  // ---------- A-B repeat (port ui/ab_loop.rs) ----------

  fun setAbLoopStart(): Unit {
    checkSleepTimer()
    val track = activeTrack ?: return
    if (_jamState.value.active && !_jamState.value.isHost) return
    val at = (mediaController?.currentPosition ?: _playerState.value.positionMs).coerceAtLeast(0L)
    val cur = _abLoop.value?.takeIf { it.videoId == track.videoId } ?: AbLoopState(track.videoId, 0L, null)
    var end = cur.endMs
    if (end != null && end < at + 1_000L) end = null
    val next = cur.copy(startMs = at, endMs = end)
    _abLoop.value = next
    _playerState.value = _playerState.value.copy(positionMs = at)
    mediaController?.seekTo(at)
  }

  fun setAbLoopEnd() {
    val track = activeTrack ?: return
    if (_jamState.value.active && !_jamState.value.isHost) return
    val ctrl = mediaController
    val at = (ctrl?.currentPosition ?: _playerState.value.positionMs).coerceAtLeast(0L)
    val cur = _abLoop.value?.takeIf { it.videoId == track.videoId } ?: AbLoopState(track.videoId, 0L, null)
    val dur = resolvedDurationMs(ctrl)
    val latest = if (dur > 0L) (dur - 500L).coerceAtLeast(0L) else at
    val wanted = at
    var clamped = if (dur > 0L) minOf(wanted, latest) else wanted
    if (clamped < wanted && wanted >= cur.startMs + 1_000L && clamped < cur.startMs + 1_000L) {
      return
    }
    var start = cur.startMs
    if (clamped < start + 1_000L) start = 0L
    val end = if (clamped >= 1_000L && clamped >= start + 1_000L) clamped else null
    val next = AbLoopState(track.videoId, start, end)
    _abLoop.value = next
    if (end != null && at >= end) {
      abLoopSoughtMs = System.currentTimeMillis()
      ctrl?.seekTo(start)
    }
  }

  fun clearAbLoop() {
    _abLoop.value = null
  }

  // ---------- Listen together (Jam) ----------

  fun createJamRoom() = startJam(null)

  fun joinJamRoom(rawCode: String) {
    val code = JamCodes.normalize(rawCode)
    if (code == null) {
      repository.postNotice("Kode room Jam tidak valid (6 karakter).")
      return
    }
    startJam(code)
  }

  private fun startJam(code: String?) {
    leaveJam()
    val host = code == null
    val roomCode = code ?: JamCodes.newCode()
    val client = JamClient(roomCode, host, "Pengguna Aeri")
    jamClient = client
    jamDesiredPlaying = null
    jamLastTickMs = 0L
    jamLastSignature = ""
    _jamState.value = JamUiState(
      active = true,
      code = roomCode,
      isHost = host,
      status = if (host) "Membuat room Jam…" else "Bergabung ke room $roomCode…",
    )
    viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
      client.events.collect { ev -> handleJamEvent(ev) }
    }
    client.connect()
  }

  fun leaveJam() {
    val client = jamClient ?: run {
      if (_jamState.value.active) _jamState.value = JamUiState()
      return
    }
    val wasHost = _jamState.value.isHost
    jamClient = null
    jamDesiredPlaying = null
    if (wasHost) runCatching { client.end() }
    runCatching { client.leave() }
    _jamState.value = JamUiState()
    repository.postNotice(if (wasHost) "Room Jam diakhiri." else "Keluar dari room Jam.")
  }

  fun setJamControl(control: Boolean, queue: Boolean) {
    val jam = _jamState.value
    if (!jam.active || !jam.isHost) return
    jamClient?.setControl(control, queue)
    _jamState.value = jam.copy(control = control, queue = queue)
  }

  fun jamShareLink(): String? = _jamState.value.code?.let { JamCodes.shareLink(it) }

  private fun handleJamEvent(ev: JamEvent) {
    val cur = _jamState.value
    when (ev) {
      is JamEvent.Welcome -> {
        val isHost = ev.host == ev.you
        _jamState.value = cur.copy(
          active = true,
          isHost = isHost,
          you = ev.you,
          hostId = ev.host,
          members = ev.members,
          control = ev.control,
          queue = ev.queue,
          reconnecting = false,
          status = if (isHost) "Room aktif. Bagikan kode ke teman." else "Terhubung ke room Jam.",
        )
      }
      is JamEvent.Members -> _jamState.value = cur.copy(hostId = ev.host, members = ev.members)
      is JamEvent.Control -> _jamState.value = cur.copy(control = ev.on, queue = ev.queue)
      is JamEvent.State -> applyJamState(ev)
      is JamEvent.Tick -> applyJamTick(ev)
      is JamEvent.Req -> handleJamRequest(ev)
      is JamEvent.Notice -> repository.postNotice(ev.text)
      is JamEvent.Reconnecting -> _jamState.value = cur.copy(reconnecting = true, status = "Menyambung ulang…")
      is JamEvent.Closed -> {
        jamClient?.let { runCatching { it.leave() } }
        jamClient = null
        jamDesiredPlaying = null
        _jamState.value = JamUiState()
        repository.postNotice(ev.reason)
      }
    }
  }

  private fun applyJamState(ev: JamEvent.State) {
    val jam = _jamState.value
    if (!jam.active || jam.isHost) return
    val newIds = ev.queue.map { it.videoId }
    val oldIds = queue.map { it.videoId }
    if (newIds != oldIds) {
      originalQueue = ev.queue
      queue = ev.queue
    }
    val idx = ev.index.coerceIn(0, (queue.lastIndex).coerceAtLeast(0))
    queueIndex = idx
    val targetTrack = queue.getOrNull(idx)
    val targetPos = ev.posMs + (if (ev.playing) ev.ageMs else 0L)
    val desiredId = ev.videoId.ifBlank { targetTrack?.videoId.orEmpty() }
    jamDesiredPlaying = ev.playing
    if (targetTrack != null && activeTrack?.videoId != desiredId) {
      val trackToPlay = queue.firstOrNull { it.videoId == desiredId } ?: targetTrack
      queueIndex = queue.indexOfFirst { it.videoId == trackToPlay.videoId }.coerceAtLeast(0)
      resolveAndPlay(trackToPlay, resumePositionMs = targetPos.coerceAtLeast(0L))
    } else {
      val ctrl = mediaController
      if (ctrl != null) {
        if (kotlin.math.abs(ctrl.currentPosition - targetPos) > 1_500L) ctrl.seekTo(targetPos.coerceAtLeast(0L))
        if (ev.playing && !ctrl.isPlaying) ctrl.play()
        if (!ev.playing && ctrl.isPlaying) ctrl.pause()
      }
      updatePlayerState()
    }
  }

  private fun applyJamTick(ev: JamEvent.Tick) {
    val jam = _jamState.value
    if (!jam.active || jam.isHost) return
    val targetPos = (ev.posMs + (if (ev.playing) ev.ageMs else 0L)).coerceAtLeast(0L)
    val ctrl = mediaController
    jamDesiredPlaying = ev.playing
    if (ev.videoId.isNotBlank() && activeTrack?.videoId != ev.videoId) {
      val track = queue.firstOrNull { it.videoId == ev.videoId } ?: return
      queueIndex = queue.indexOfFirst { it.videoId == ev.videoId }.coerceAtLeast(0)
      resolveAndPlay(track, resumePositionMs = targetPos)
      return
    }
    if (ctrl == null) return
    if (kotlin.math.abs(ctrl.currentPosition - targetPos) > 1_500L) {
      ctrl.seekTo(targetPos)
    }
    if (ev.playing && !ctrl.isPlaying) ctrl.play()
    if (!ev.playing && ctrl.isPlaying) ctrl.pause()
  }

  private fun handleJamRequest(ev: JamEvent.Req) {
    val jam = _jamState.value
    if (!jam.active || !jam.isHost) return
    val ctrl = mediaController
    when (val cmd = ev.cmd) {
      is JamCmd.Add -> {
        if (queue.none { it.videoId == cmd.track.videoId }) {
          queue = queue + cmd.track
          originalQueue = originalQueue + cmd.track
        }
        updatePlayerState()
        repository.postNotice("${ev.name.ifBlank { "Tamu" }} menambahkan \"${cmd.track.title}\" ke antrean.")
      }
      is JamCmd.Next -> {
        if (cmd.now && ctrl?.isPlaying == false) togglePlayPause()
        val insertAt = (queueIndex + 1).coerceIn(0, queue.size)
        val mutable = queue.toMutableList()
        mutable.add(insertAt, cmd.track)
        queue = mutable
        originalQueue = originalQueue + cmd.track
        queueIndex = insertAt
        resolveAndPlay(cmd.track, resumePositionMs = 0L)
        repository.postNotice("${ev.name.ifBlank { "Tamu" }} memutar \"${cmd.track.title}\".")
      }
      JamCmd.Toggle -> togglePlayPause()
      JamCmd.Skip -> playNext()
      JamCmd.Prev -> playPrevious()
      is JamCmd.Seek -> {
        val p = cmd.posMs.coerceAtLeast(0L)
        _playerState.value = _playerState.value.copy(positionMs = p)
        ctrl?.seekTo(p)
      }
      is JamCmd.Jump -> playQueueItem(cmd.index)
    }
  }

  fun clearNotice() {
    repository.clearNotice()
  }

  fun refreshLibrary() {
    loadLibrary(force = true)
  }

  fun refreshExplore() {
    loadExplore(force = true)
  }

  fun refreshLocalLibrary() {
    loadHistory()
    loadOfflinePlaylists()
    loadOfflineTracks()
  }

  fun toggleLike() {
    val track = activeTrack ?: return
    val next = if (_ratingState.value == SongRating.LIKE) SongRating.NONE else SongRating.LIKE
    setRating(track.videoId, next)
  }

  fun toggleDislike() {
    val track = activeTrack ?: return
    val next = if (_ratingState.value == SongRating.DISLIKE) SongRating.NONE else SongRating.DISLIKE
    setRating(track.videoId, next)
  }

  private fun setRating(videoId: String, rating: SongRating) {
    _ratingState.value = rating
    viewModelScope.launch {
      repository.rateSong(videoId, rating)
        .onFailure { repository.postNotice("Rating disimpan lokal; sinkronisasi akun gagal.") }
    }
  }

  fun loadComments(force: Boolean = false) {
    val videoId = activeTrack?.videoId ?: return
    val current = _commentsState.value
    if (!force) {
      if (current is CommentsUiState.Success && current.videoId == videoId) return
      if (current is CommentsUiState.Loading && current.videoId == videoId) return
    }
    commentsJob?.cancel()
    commentsMoreJob?.cancel()
    _commentsState.value = CommentsUiState.Loading(videoId)
    commentsJob = viewModelScope.launch {
      repository.songComments(videoId)
        .onSuccess { page ->
          _commentsState.value = when {
            page == null -> CommentsUiState.Off
            else -> CommentsUiState.Success(videoId, page.comments, hasMore = page.hasMore)
          }
        }
        .onFailure { err ->
          _commentsState.value = CommentsUiState.Error(videoId, err.message ?: "Gagal memuat komentar.")
        }
    }
  }

  /** Fetches the next page of comments and appends it to the open comments panel. */
  fun loadMoreComments() {
    val current = _commentsState.value as? CommentsUiState.Success ?: return
    if (current.loadingMore || !current.hasMore) return
    if (commentsMoreJob?.isActive == true) return
    val videoId = current.videoId
    _commentsState.value = current.copy(loadingMore = true, loadMoreError = null)
    commentsMoreJob = viewModelScope.launch {
      repository.songCommentsMore(videoId)
        .onSuccess { page ->
          val latest = _commentsState.value
          if (latest is CommentsUiState.Success && latest.videoId == videoId) {
            _commentsState.value = latest.copy(
              comments = latest.comments + page.comments,
              hasMore = page.hasMore,
              loadingMore = false,
              loadMoreError = null,
            )
          }
        }
        .onFailure { err ->
          val latest = _commentsState.value
          if (latest is CommentsUiState.Success && latest.videoId == videoId) {
            _commentsState.value = latest.copy(
              loadingMore = false,
              loadMoreError = err.message ?: "Gagal memuat komentar berikutnya.",
            )
          }
        }
    }
  }

  fun loadRelated(force: Boolean = false) {
    val videoId = activeTrack?.videoId ?: return
    val current = _relatedState.value
    if (!force) {
      if (current is RelatedUiState.Success && current.videoId == videoId) return
      if (current is RelatedUiState.Empty && current.videoId == videoId) return
      if (current is RelatedUiState.Loading && current.videoId == videoId) return
    }
    relatedJob?.cancel()
    _relatedState.value = RelatedUiState.Loading(videoId)
    relatedJob = viewModelScope.launch {
      repository.relatedShelves(videoId)
        .onSuccess { shelves ->
          val usable = shelves.filter { it.cards.isNotEmpty() || it.tracks.isNotEmpty() }
          _relatedState.value = if (usable.isEmpty()) {
            RelatedUiState.Empty(videoId)
          } else {
            RelatedUiState.Success(videoId, usable)
          }
        }
        .onFailure { err ->
          _relatedState.value = RelatedUiState.Error(
            videoId,
            err.message ?: "Gagal memuat lagu terkait.",
          )
        }
    }
  }

  private fun recordPlayed(track: Track) {
    pendingPlayTrack = track
    viewModelScope.launch {
      repository.recordPlay(track)
      repository.loadHistory(100u).onSuccess { _historyState.value = it }
    }
  }

  fun loadHistory() {
    viewModelScope.launch {
      repository.loadHistory(100u).onSuccess { _historyState.value = it }
    }
  }

  fun playHistoryEntry(entry: HistoryEntry) {
    val tracks = _historyState.value.map { it.toTrack() }.ifEmpty { listOf(entry.toTrack()) }
    val idx = tracks.indexOfFirst { it.videoId == entry.videoId }.coerceAtLeast(0)
    playAll(tracks, idx)
  }

  fun removeHistoryEntry(videoId: String) {
    viewModelScope.launch {
      repository.removeHistoryEntry(videoId).onSuccess {
        _historyState.value = _historyState.value.filterNot { it.videoId == videoId }
      }
    }
  }

  fun clearHistory() {
    viewModelScope.launch {
      repository.clearHistory().onSuccess { _historyState.value = emptyList() }
    }
  }

  fun loadOfflinePlaylists() {
    viewModelScope.launch {
      repository.offlinePlaylists().onSuccess { _offlinePlaylists.value = it }
    }
  }

  fun loadOfflineTracks() {
    viewModelScope.launch {
      repository.offlineTracks().onSuccess { _offlineTracks.value = it }
    }
  }

  fun isDownloaded(videoId: String): Boolean =
    _offlineTracks.value.any { it.track.videoId == videoId }

  fun downloadTrack(track: Track) {
    if (track.videoId in _downloadingIds.value) return
    _downloadingIds.value = _downloadingIds.value + track.videoId
    viewModelScope.launch {
      repository.downloadTrack(track)
        .onSuccess {
          repository.postNotice("\"${track.title}\" tersimpan untuk offline.")
          loadOfflineTracks()
        }
        .onFailure { err ->
          repository.postNotice("Gagal mengunduh: ${err.message ?: "kesalahan tidak diketahui"}")
        }
      _downloadingIds.value = _downloadingIds.value - track.videoId
    }
  }

  fun downloadActiveTrack() {
    activeTrack?.let { downloadTrack(it) }
  }

  fun downloadPlaylist(tracks: List<Track>) {
    if (tracks.isEmpty()) return
    viewModelScope.launch {
      var saved = 0
      var failed = 0
      for (t in tracks) {
        if (t.videoId in _downloadingIds.value) {
          saved++
          continue
        }
        _downloadingIds.value = _downloadingIds.value + t.videoId
        val result = repository.downloadTrack(t)
        _downloadingIds.value = _downloadingIds.value - t.videoId
        if (result.isSuccess) saved++ else failed++
      }
      loadOfflineTracks()
      repository.postNotice(
        if (failed == 0) "$saved lagu tersimpan untuk offline."
        else "$saved lagu tersimpan, $failed gagal diunduh."
      )
    }
  }

  fun removeDownload(videoId: String) {
    viewModelScope.launch {
      repository.removeDownload(videoId).onSuccess {
        _offlineTracks.value = _offlineTracks.value.filterNot { it.track.videoId == videoId }
      }
    }
  }

  fun clearDownloads() {
    viewModelScope.launch {
      repository.clearDownloads().onSuccess { _offlineTracks.value = emptyList() }
    }
  }

  fun exportPlaylist(detail: CollectionDetail, asCsv: Boolean) {
    viewModelScope.launch {
      val result = if (asCsv) {
        repository.exportPlaylistCsv(detail)
      } else {
        repository.exportPlaylistJson(detail)
      }
      result
        .onSuccess { text ->
          val ext = if (asCsv) "csv" else "json"
          val mime = if (asCsv) "text/csv" else "application/json"
          val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_SUBJECT, detail.title)
            putExtra(Intent.EXTRA_TITLE, "${detail.title}.$ext")
            putExtra(Intent.EXTRA_TEXT, text)
          }
          val chooser = Intent.createChooser(send, "Ekspor ${detail.title}").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          }
          runCatching { getApplication<Application>().startActivity(chooser) }
            .onFailure { repository.postNotice("Tidak ada aplikasi untuk berbagi ekspor.") }
        }
        .onFailure { err ->
          repository.postNotice("Gagal mengekspor playlist: ${err.message ?: "kesalahan tidak diketahui"}")
        }
    }
  }

  // ---------- Playlist pengguna (InnerTube bertanda tangan) ----------

  fun createPlaylist(title: String, videoIds: List<String> = emptyList()) {
    val name = title.trim()
    if (name.isEmpty()) {
      repository.postNotice("Nama playlist tidak boleh kosong.")
      return
    }
    viewModelScope.launch {
      repository.createPlaylist(name, videoIds)
        .onSuccess {
          repository.postNotice("Playlist \"$name\" dibuat.")
          loadLibrary(force = true)
        }
        .onFailure { err ->
          repository.postNotice("Gagal membuat playlist: ${err.message ?: "kesalahan tidak diketahui"}")
        }
    }
  }

  fun addToPlaylist(playlistId: String, videoId: String, skipDuplicates: Boolean = true) {
    viewModelScope.launch {
      repository.addToPlaylist(playlistId, listOf(videoId), skipDuplicates)
        .onSuccess {
          repository.postNotice("Lagu ditambahkan ke playlist.")
          loadLibrary(force = true)
        }
        .onFailure { err ->
          repository.postNotice("Gagal menambah ke playlist: ${err.message ?: "kesalahan tidak diketahui"}")
        }
    }
  }

  fun removeFromPlaylist(playlist: CollectionDetail, videoId: String) {
    viewModelScope.launch {
      repository.removeFromPlaylist(playlist.id, listOf(videoId))
        .onSuccess {
          repository.postNotice("Lagu dihapus dari playlist.")
          openCollection(playlist.id, playlist.title)
          loadLibrary(force = true)
        }
        .onFailure { err ->
          repository.postNotice("Gagal menghapus lagu: ${err.message ?: "kesalahan tidak diketahui"}")
        }
    }
  }

  fun editPlaylist(playlist: CollectionDetail, title: String, description: String) {
    val name = title.trim()
    if (name.isEmpty()) {
      repository.postNotice("Nama playlist tidak boleh kosong.")
      return
    }
    viewModelScope.launch {
      repository.editPlaylist(playlist.id, name, description.trim())
        .onSuccess {
          repository.postNotice("Playlist diperbarui.")
          openCollection(playlist.id, name)
          loadLibrary(force = true)
        }
        .onFailure { err ->
          repository.postNotice("Gagal mengubah playlist: ${err.message ?: "kesalahan tidak diketahui"}")
        }
    }
  }

  fun deletePlaylist(playlist: CollectionDetail) {
    viewModelScope.launch {
      repository.deletePlaylist(playlist.id)
        .onSuccess {
          repository.postNotice("Playlist \"${playlist.title}\" dihapus.")
          closeCollection()
          loadLibrary(force = true)
        }
        .onFailure { err ->
          repository.postNotice("Gagal menghapus playlist: ${err.message ?: "kesalahan tidak diketahui"}")
        }
    }
  }

  fun openOfflinePlaylist(detail: CollectionDetail) {
    collectionJob?.cancel()
    _collectionState.value = CollectionDetailState.Success(detail)
  }

  // ---------- Tag editor file offline ----------

  fun saveFileTags(track: OfflineTrack, tags: FileTags) {
    viewModelScope.launch {
      repository.writeFileTags(
        filePath = track.filePath,
        title = tags.title,
        artist = tags.artist,
        album = tags.album,
        genre = tags.genre,
        year = tags.year,
      ).onSuccess {
        repository.postNotice("Tag file disimpan.")
      }.onFailure { err ->
        repository.postNotice("Gagal menyimpan tag: ${err.message ?: "kesalahan tidak diketahui"}")
      }
    }
  }

  // ---------- Sleep timer ----------

  fun setSleepTimer(minutes: Int) {
    if (minutes <= 0) {
      _sleepTimerEndsAt.value = null
      return
    }
    _sleepTimerEndsAt.value = System.currentTimeMillis() + minutes * 60_000L
  }

  private fun checkSleepTimer() {
    val endsAt = _sleepTimerEndsAt.value ?: return
    if (System.currentTimeMillis() >= endsAt) {
      _sleepTimerEndsAt.value = null
      val ctrl = mediaController
      if (ctrl != null && ctrl.isPlaying) {
        ctrl.pause()
        repository.postNotice("Timer tidur selesai. Pemutaran dijeda.")
      }
    }
  }

  fun removeOfflinePlaylist(id: String) {
    viewModelScope.launch {
      repository.removeOfflinePlaylist(id).onSuccess { loadOfflinePlaylists() }
    }
  }

  fun activeTrackOrNull(): Track? = activeTrack

  override fun onCleared() {
    val closingId = activePlayId
    val closingHeard = activePlayHeardMs
    activePlayId = null
    activePlayTrack = null
    if (closingId != null) {
      runCatching {
        kotlinx.coroutines.runBlocking {
          repository.finishPlay(closingId, "quit", closingHeard.toULong())
        }
      }
    }
    stopProgressTicker()
    relatedJob?.cancel()
    PlaybackBridge.detach(bridgeListener)
    mediaController?.removeListener(playerListener)
    controllerFuture?.let { MediaController.releaseFuture(it) }
    mediaController = null
    controllerFuture = null
    repository.close()
    super.onCleared()
  }
}

private fun HistoryEntry.toTrack(): Track = Track(
  videoId = videoId,
  title = title,
  artist = artist.ifBlank { "YouTube Music" },
  artistId = artistId,
  album = album,
  albumId = null,
  durationSecs = durationSecs,
  thumbnailUrl = thumbnailUrl,
  explicit = false,
  isVideo = false,
)
