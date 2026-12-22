package com.example.ui.screens

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.example.playback.YtmOkHttpFactory

/** Full-screen video mode: plays the resolved muxed MP4 with ExoPlayer's PlayerView. */
@OptIn(UnstableApi::class)
@Composable
fun VideoPlayerScreen(
  videoId: String,
  title: String,
  artist: String,
  url: String,
  userAgent: String,
  mimeType: String,
  startPositionMs: Long,
  onClose: (Long) -> Unit,
) {
  val context = LocalContext.current
  val view = LocalView.current
  val closed = remember { mutableStateOf(false) }
  var error by remember { mutableStateOf<String?>(null) }
  var ready by remember { mutableStateOf(false) }

  val player = remember(videoId, url) {
    val client = YtmOkHttpFactory.build()
    val dataSourceFactory = DefaultDataSource.Factory(
      context,
      OkHttpDataSource.Factory(client).setUserAgent(userAgent),
    )
    val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
    ExoPlayer.Builder(context)
      .setMediaSourceFactory(mediaSourceFactory)
      .build()
      .apply {
        val item = MediaItem.Builder()
          .setUri(url)
          .setMimeType(mimeType)
          .setMediaMetadata(
            MediaMetadata.Builder()
              .setTitle(title)
              .setArtist(artist)
              .build(),
          )
          .build()
        setMediaItem(item, startPositionMs.coerceAtLeast(0L))
        addListener(object : Player.Listener {
          override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) ready = true
          }

          override fun onPlayerError(err: PlaybackException) {
            error = "Gagal memutar video: ${err.localizedMessage ?: err.errorCodeName}"
          }
        })
        prepare()
        playWhenReady = true
      }
  }

  DisposableEffect(player) {
    view.keepScreenOn = true
    onDispose {
      view.keepScreenOn = false
      val pos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
      player.release()
      if (!closed.value) onClose(pos)
    }
  }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(Color.Black)
      .testTag("video_player_screen"),
  ) {
    AndroidView(
      factory = { ctx ->
        PlayerView(ctx).apply {
          this.player = player
          useController = true
        }
      },
      modifier = Modifier.fillMaxSize(),
    )

    if (!ready && error == null) {
      CircularProgressIndicator(
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.align(Alignment.Center),
      )
    }

    error?.let { msg ->
      Text(
        text = msg,
        color = Color.White,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier
          .align(Alignment.Center)
          .padding(24.dp),
      )
    }

    IconButton(
      onClick = {
        closed.value = true
        val pos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
        onClose(pos)
      },
      modifier = Modifier
        .align(Alignment.TopStart)
        .statusBarsPadding()
        .padding(8.dp)
        .testTag("video_player_close_button"),
    ) {
      Icon(
        imageVector = Icons.Filled.Close,
        contentDescription = "Tutup video",
        tint = Color.White,
      )
    }
  }
}
