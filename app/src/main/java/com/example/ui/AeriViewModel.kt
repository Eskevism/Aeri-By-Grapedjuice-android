package com.example.ui

import android.app.Application
import android.content.ComponentName
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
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
import com.example.playback.PlaybackService
import com.example.playback.YtmOkHttpFactory
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import uniffi.ytm_core.AudioCodec
import uniffi.ytm_core.Card
import uniffi.ytm_core.ParsedLink
import uniffi.ytm_core.ResolvedAudio
import uniffi.ytm_core.Shelf
import uniffi.ytm_core.StreamOrigin
import uniffi.ytm_core.Track

sealed interface HomeUiState {
  data object Idle : HomeUiState
  data object Loading : HomeUiState
  data class Success(val shelves: List<Shelf>) : HomeUiState
  data class Error(val message: String) : HomeUiState
}

sealed interface SearchUiState {
  data object Idle : SearchUiState
  data class Loading(val query: String) : SearchUiState
  data class Success(val query: String, val tracks: List<Track>) : SearchUiState
  data class Error(val query: String, val message: String) : SearchUiState
}

data class PlayerUiState(
  val connected: Boolean = false,
  val isPlaying: Boolean = false,
  val isBuffering: Boolean = false,
  val isResolving: Boolean = false,
  val currentVideoId: String? = null,
  val title: String = "Belum ada lagu diputar",
  val subtitle: String = "Pilih lagu dari Beranda atau Cari",
  val artworkUrl: String? = null,
  val qualityBadge: String? = null,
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

  private val _searchState = MutableStateFlow<SearchUiState>(SearchUiState.Idle)
  val searchState: StateFlow<SearchUiState> = _searchState.asStateFlow()

  private val _playerState = MutableStateFlow(PlayerUiState())
  val playerState: StateFlow<PlayerUiState> = _playerState.asStateFlow()

  private var controllerFuture: ListenableFuture<MediaController>? = null
  private var mediaController: MediaController? = null

  private var activeTrack: Track? = null
  private var activeStream: ResolvedAudio? = null
  private var queue: List<Track> = emptyList()
  private var queueIndex: Int = -1
  private var hlsRetryForVideoId: String? = null

  private var homeJob: Job? = null
  private var searchJob: Job? = null
  private var resolveJob: Job? = null

  private val playerListener = object : Player.Listener {
    override fun onIsPlayingChanged(isPlaying: Boolean) {
      updatePlayerState()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
      updatePlayerState()
      if (playbackState == Player.STATE_ENDED && hasNextTrack()) {
        playNext()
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
      _playerState.value = _playerState.value.copy(
        isResolving = false,
        isBuffering = false,
        isPlaying = false,
      )
      repository.postNotice(msg)
    }
  }

  init {
    repository.initialize()
    connectMediaController()
    if (repository.state.value is CoreState.Ready) {
      loadHome()
    }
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
        }
      },
      ContextCompat.getMainExecutor(context),
    )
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

  fun search(rawQuery: String) {
    val query = rawQuery.trim()
    if (query.isEmpty()) {
      searchJob?.cancel()
      _searchState.value = SearchUiState.Idle
      return
    }
    searchJob?.cancel()
    _searchState.value = SearchUiState.Loading(query)
    searchJob = viewModelScope.launch {
      val parsed = repository.parseLink(query)
      if (parsed is ParsedLink.Song) {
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
        return@launch
      }

      repository.searchTracks(query)
        .onSuccess { tracks ->
          _searchState.value = SearchUiState.Success(query, tracks)
        }
        .onFailure { err ->
          _searchState.value = SearchUiState.Error(query, err.message ?: "Pencarian gagal.")
        }
    }
  }

  fun playCard(card: Card) {
    val videoId = card.videoId
    if (videoId.isNullOrBlank()) {
      repository.postNotice("Halaman Album/Artis/Playlist menyusul di tahap berikutnya.")
      return
    }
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
  }

  fun playTrack(track: Track, newQueue: List<Track>? = null) {
    if (newQueue != null && newQueue.isNotEmpty()) {
      queue = newQueue
      queueIndex = newQueue.indexOfFirst { it.videoId == track.videoId }.coerceAtLeast(0)
    } else if (queue.none { it.videoId == track.videoId }) {
      queue = listOf(track)
      queueIndex = 0
    } else {
      queueIndex = queue.indexOfFirst { it.videoId == track.videoId }
    }
    hlsRetryForVideoId = null
    resolveAndPlay(track, resumePositionMs = 0L)
  }

  private fun resolveAndPlay(track: Track, resumePositionMs: Long) {
    activeTrack = track
    resolveJob?.cancel()
    _playerState.value = _playerState.value.copy(
      isResolving = true,
      isBuffering = true,
      currentVideoId = track.videoId,
      title = track.title,
      subtitle = track.artist.ifBlank { "YouTube Music" },
      artworkUrl = track.thumbnailUrl,
      qualityBadge = null,
      hasNext = hasNextTrack(),
      hasPrevious = hasPreviousTrack(),
    )

    resolveJob = viewModelScope.launch {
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
    val mediaItem = MediaItem.Builder()
      .setMediaId(track.videoId)
      .setUri(stream.url)
      .setMimeType(mimeType)
      .setMediaMetadata(metadata)
      .build()

    ctrl.setMediaItem(mediaItem, resumePositionMs)
    ctrl.prepare()
    ctrl.play()
  }

  private fun hasNextTrack(): Boolean = queue.isNotEmpty() && queueIndex in 0 until queue.lastIndex
  private fun hasPreviousTrack(): Boolean = queue.isNotEmpty() && queueIndex > 0

  fun playNext() {
    if (!hasNextTrack()) return
    queueIndex += 1
    hlsRetryForVideoId = null
    resolveAndPlay(queue[queueIndex], resumePositionMs = 0L)
  }

  fun playPrevious() {
    val ctrl = mediaController
    if (ctrl != null && ctrl.currentPosition > 3_000L) {
      ctrl.seekTo(0L)
      return
    }
    if (!hasPreviousTrack()) return
    queueIndex -= 1
    hlsRetryForVideoId = null
    resolveAndPlay(queue[queueIndex], resumePositionMs = 0L)
  }

  private fun updatePlayerState() {
    val ctrl = mediaController ?: return
    val track = activeTrack
    val meta = ctrl.mediaMetadata
    val stream = activeStream
    _playerState.value = PlayerUiState(
      connected = true,
      isPlaying = ctrl.isPlaying,
      isBuffering = ctrl.playbackState == Player.STATE_BUFFERING || _playerState.value.isResolving,
      isResolving = _playerState.value.isResolving,
      currentVideoId = track?.videoId ?: ctrl.currentMediaItem?.mediaId,
      title = track?.title ?: meta.title?.toString()?.takeIf { it.isNotBlank() }
        ?: "Belum ada lagu diputar",
      subtitle = track?.artist?.takeIf { it.isNotBlank() }
        ?: meta.artist?.toString()?.takeIf { it.isNotBlank() }
        ?: "Pilih lagu dari Beranda atau Cari",
      artworkUrl = track?.thumbnailUrl ?: meta.artworkUri?.toString(),
      qualityBadge = stream?.let { formatQualityBadge(it) },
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
    val ctrl = mediaController ?: return
    if (ctrl.isPlaying) {
      ctrl.pause()
    } else if (ctrl.mediaItemCount > 0) {
      ctrl.play()
    }
  }

  fun onCookieCaptured(cookieHeader: String) {
    repository.onCookieCaptured(cookieHeader)
    loadHome(force = true)
  }

  fun logout() {
    repository.logout()
    loadHome(force = true)
  }

  fun warmSolver() {
    repository.warmSolver()
  }

  fun clearNotice() {
    repository.clearNotice()
  }

  override fun onCleared() {
    mediaController?.removeListener(playerListener)
    controllerFuture?.let { MediaController.releaseFuture(it) }
    mediaController = null
    controllerFuture = null
    repository.close()
    super.onCleared()
  }
}
