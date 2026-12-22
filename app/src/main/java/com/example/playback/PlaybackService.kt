package com.example.playback

import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import uniffi.ytm_core.SkipSegment
import kotlin.math.abs

/**
 * Background audio-only playback service powered by Android Media3 `ExoPlayer`
 * and `MediaSessionService`. Provides lock-screen/notification controls via
 * `ForwardingPlayer`, 10-band EQ + Stereo DSP, loudness normalization, and
 * non-blocking SponsorBlock auto-skip.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
  private var mediaSession: MediaSession? = null
  private var exoPlayer: ExoPlayer? = null
  private val loudnessController = LoudnessController()
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  private var activeVideoId: String? = null
  private var activeSegments: List<SkipSegment> = emptyList()
  private val skippedSegmentKeys = mutableSetOf<String>()
  private var segmentFetchJob: Job? = null
  private var sponsorMonitorJob: Job? = null

  override fun onCreate() {
    super.onCreate()
    AudioFxStore.init(this)
    AudioCacheStore.init(this)
    PlaybackOptionsStore.init(this)
    val okHttpClient = YtmOkHttpFactory.build()
    val httpFactory: androidx.media3.datasource.DataSource.Factory = OkHttpDataSource.Factory(okHttpClient)
    // Optional LRU stream cache (upstream audio_cache.rs); wraps OkHttp when enabled.
    val cacheFactory = AudioCacheStore.cacheDataSourceFactory(this, httpFactory)
    // DefaultDataSource keeps OkHttp/cache for http(s) streams and lets downloaded
    // `file://` songs in the app's private folder play without a server.
    val dataSourceFactory = DefaultDataSource.Factory(this, cacheFactory ?: httpFactory)
    val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)

    val audioAttributes = AudioAttributes.Builder()
      .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
      .setUsage(C.USAGE_MEDIA)
      .build()

    val renderersFactory = object : DefaultRenderersFactory(this) {
      override fun buildAudioSink(
        context: android.content.Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
      ): AudioSink {
        return DefaultAudioSink.Builder(context)
          .setAudioProcessors(arrayOf(AeriAudioProcessor()))
          .setEnableFloatOutput(enableFloatOutput)
          .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
          .build()
      }
    }

    val player = ExoPlayer.Builder(this, renderersFactory)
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
            loadSkipSegmentsFor(mediaItem?.mediaId)
          }

          override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
              startSponsorMonitor()
            } else {
              sponsorMonitorJob?.cancel()
              AudioFxStore.clearSpectrum()
            }
          }
        })
      }

    exoPlayer = player
    loudnessController.attach(player.audioSessionId)
    applyPlaybackParameters(AudioFxStore.settings.value)
    serviceScope.launch {
      AudioFxStore.settings.collectLatest { settings ->
        applyPlaybackParameters(settings)
      }
    }

    val sessionPlayer = object : ForwardingPlayer(player) {
      override fun getAvailableCommands(): Player.Commands {
        return super.getAvailableCommands().buildUpon()
          .add(Player.COMMAND_SEEK_TO_NEXT)
          .add(Player.COMMAND_SEEK_TO_PREVIOUS)
          .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
          .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
          .add(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
          .build()
      }

      override fun hasNextMediaItem(): Boolean = PlaybackBridge.hasNext()

      override fun hasPreviousMediaItem(): Boolean =
        PlaybackBridge.hasPrevious() || currentPosition > 3_000L

      override fun seekToNext() {
        PlaybackBridge.requestNext()
      }

      override fun seekToNextMediaItem() {
        PlaybackBridge.requestNext()
      }

      override fun seekToPrevious() {
        PlaybackBridge.requestPrevious()
      }

      override fun seekToPreviousMediaItem() {
        PlaybackBridge.requestPrevious()
      }
    }

    mediaSession = MediaSession.Builder(this, sessionPlayer).build()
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

  private fun applyPlaybackParameters(s: AudioFxSettings) {
    val player = exoPlayer ?: return
    val speed = s.speed.coerceIn(0.5f, 2.0f)
    val transpose = Math.pow(10.0, s.pitchSemitones.coerceIn(-12, 12) / 12.0).toFloat()
    val pitch = (if (s.keepPitch) transpose else transpose * speed).coerceIn(0.1f, 8f)
    runCatching { player.playbackParameters = PlaybackParameters(speed, pitch) }
  }

  private fun loadSkipSegmentsFor(videoId: String?) {
    segmentFetchJob?.cancel()
    activeSegments = emptyList()
    skippedSegmentKeys.clear()
    activeVideoId = videoId?.takeIf { it.isNotBlank() }
    val id = activeVideoId ?: return

    segmentFetchJob = serviceScope.launch(Dispatchers.IO) {
      val fetched = PlaybackBridge.fetchSkipSegments(id)
      serviceScope.launch(Dispatchers.Main.immediate) {
        if (activeVideoId == id) {
          activeSegments = fetched
        }
      }
    }
  }

  private fun startSponsorMonitor() {
    if (sponsorMonitorJob?.isActive == true) return
    sponsorMonitorJob = serviceScope.launch {
      while (isActive) {
        val player = exoPlayer ?: break
        if (player.isPlaying && activeSegments.isNotEmpty()) {
          val posMs = player.currentPosition.coerceAtLeast(0L)
          val durationSecs = if (player.duration > 0L) player.duration / 1000.0 else 0.0
          for (seg in activeSegments) {
            val startMs = seg.startMs.toLong()
            val endMs = seg.endMs.toLong()
            if (endMs <= startMs + 500L) continue
            val fits = seg.videoDurationSecs <= 0.0 ||
              durationSecs <= 0.0 ||
              abs(seg.videoDurationSecs - durationSecs) < 3.0
            val key = "$startMs-$endMs"
            if (fits && key !in skippedSegmentKeys && posMs in startMs until (endMs - 300L)) {
              skippedSegmentKeys.add(key)
              player.seekTo(endMs)
              PlaybackBridge.notifySponsorSkipped()
              break
            }
          }
        }
        delay(250L)
      }
    }
  }

  override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
    mediaSession

  override fun onDestroy() {
    segmentFetchJob?.cancel()
    sponsorMonitorJob?.cancel()
    serviceScope.cancel()
    loudnessController.release()
    mediaSession?.run {
      release()
      mediaSession = null
    }
    exoPlayer?.release()
    exoPlayer = null
    super.onDestroy()
  }

  companion object {
    const val EXTRA_USER_AGENT = "aeri.user_agent"
    const val EXTRA_LOUDNESS_DB = "aeri.loudness_db"
    const val EXTRA_IS_HLS = "aeri.is_hls"
    const val EXTRA_ORIGIN = "aeri.origin"
  }
}
