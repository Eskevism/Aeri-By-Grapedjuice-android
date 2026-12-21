package com.example.playback

import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Background audio/video playback service powered by Android Media3 `ExoPlayer`
 * and `MediaSessionService` (replaces desktop `rodio` + `souvlaki` MPRIS/SMTC).
 * Automatically provides lock-screen controls, Bluetooth/headset commands, and
 * foreground playback notification.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
  private var mediaSession: MediaSession? = null
  private val loudnessController = LoudnessController()

  override fun onCreate() {
    super.onCreate()
    val okHttpClient = YtmOkHttpFactory.build()
    val dataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
    val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)

    val audioAttributes = AudioAttributes.Builder()
      .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
      .setUsage(C.USAGE_MEDIA)
      .build()

    val player = ExoPlayer.Builder(this)
      .setMediaSourceFactory(mediaSourceFactory)
      .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
      .setHandleAudioBecomingNoisy(true)
      .build()
      .apply {
        addListener(object : Player.Listener {
          override fun onAudioSessionIdChanged(audioSessionId: Int) {
            loudnessController.attach(audioSessionId)
            applyItemExtras(currentMediaItem)
          }

          override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            applyItemExtras(mediaItem)
          }
        })
      }

    loudnessController.attach(player.audioSessionId)
    mediaSession = MediaSession.Builder(this, player).build()
  }

  private fun applyItemExtras(mediaItem: MediaItem?) {
    val extras = mediaItem?.mediaMetadata?.extras ?: return
    extras.getString(EXTRA_USER_AGENT)?.takeIf { it.isNotBlank() }?.let { ua ->
      YtmOkHttpFactory.setActiveUserAgent(ua)
    }
    if (extras.containsKey(EXTRA_LOUDNESS_DB)) {
      loudnessController.applyLoudnessDb(extras.getFloat(EXTRA_LOUDNESS_DB))
    } else {
      loudnessController.applyLoudnessDb(null)
    }
  }

  override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
    mediaSession

  override fun onDestroy() {
    loudnessController.release()
    mediaSession?.run {
      player.release()
      release()
      mediaSession = null
    }
    super.onDestroy()
  }

  companion object {
    const val EXTRA_USER_AGENT = "aeri.user_agent"
    const val EXTRA_LOUDNESS_DB = "aeri.loudness_db"
    const val EXTRA_IS_HLS = "aeri.is_hls"
    const val EXTRA_ORIGIN = "aeri.origin"
  }
}
