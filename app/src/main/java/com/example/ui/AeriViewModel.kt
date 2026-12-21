package com.example.ui

import android.app.Application
import android.content.ComponentName
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.core.CoreRepository
import com.example.core.CoreState
import com.example.playback.PlaybackService
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PlayerUiState(
  val connected: Boolean = false,
  val isPlaying: Boolean = false,
  val title: String = "Belum ada lagu diputar",
  val subtitle: String = "Media3 siap untuk audio & video",
)

class AeriViewModel(application: Application) : AndroidViewModel(application) {
  private val repository = CoreRepository(application)

  val coreState: StateFlow<CoreState> = repository.state
  val lastNotice: StateFlow<String?> = repository.lastNotice
  val hasSavedSession: StateFlow<Boolean> = repository.hasSavedSession

  private val _playerState = MutableStateFlow(PlayerUiState())
  val playerState: StateFlow<PlayerUiState> = _playerState.asStateFlow()

  private var controllerFuture: ListenableFuture<MediaController>? = null
  private var mediaController: MediaController? = null

  private val playerListener = object : Player.Listener {
    override fun onIsPlayingChanged(isPlaying: Boolean) {
      updatePlayerState()
    }

    override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) {
      updatePlayerState()
    }
  }

  init {
    repository.initialize()
    connectMediaController()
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

  private fun updatePlayerState() {
    val ctrl = mediaController ?: return
    val meta = ctrl.mediaMetadata
    _playerState.value = PlayerUiState(
      connected = true,
      isPlaying = ctrl.isPlaying,
      title = meta.title?.toString()?.takeIf { it.isNotBlank() } ?: "Belum ada lagu diputar",
      subtitle = meta.artist?.toString()?.takeIf { it.isNotBlank() }
        ?: "Media3 service terhubung",
    )
  }

  fun togglePlayPause() {
    val ctrl = mediaController ?: return
    if (ctrl.isPlaying) ctrl.pause() else if (ctrl.mediaItemCount > 0) ctrl.play()
  }

  fun onCookieCaptured(cookieHeader: String) {
    repository.onCookieCaptured(cookieHeader)
  }

  fun logout() {
    repository.logout()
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
