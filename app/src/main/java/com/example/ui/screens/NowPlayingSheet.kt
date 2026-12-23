package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.Heatmap
import com.example.core.LyricsExtras
import com.example.core.LyricsExtrasClient
import com.example.playback.AudioFxStore
import com.example.ui.AbLoopState
import com.example.ui.LyricsUiState
import com.example.ui.PlayerUiState
import com.example.ui.CommentsUiState
import com.example.ui.RelatedUiState
import com.example.ui.RepeatMode
import uniffi.ytm_core.Card
import uniffi.ytm_core.LinkTarget
import uniffi.ytm_core.LyricsSync
import uniffi.ytm_core.SongRating
import uniffi.ytm_core.Track

fun formatMillis(ms: Long): String {
  val totalSecs = (ms.coerceAtLeast(0L) / 1000L).toInt()
  val h = totalSecs / 3600
  val m = (totalSecs % 3600) / 60
  val s = totalSecs % 60
  return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingSheet(
  state: PlayerUiState,
  lyricsState: LyricsUiState,
  rating: SongRating,
  onDismiss: () -> Unit,
  onTogglePlay: () -> Unit,
  onNext: () -> Unit,
  onPrevious: () -> Unit,
  onSeekTo: (Long) -> Unit,
  onToggleShuffle: () -> Unit,
  onCycleRepeat: () -> Unit,
  onRetryLyrics: () -> Unit,
  onOpenQueue: () -> Unit,
  onToggleLike: () -> Unit,
  onToggleDislike: () -> Unit,
  onOpenRelated: () -> Unit,
  onArtistClick: (artistId: String?, artistName: String) -> Unit,
  onOpenAudioFx: () -> Unit,
  isDownloaded: Boolean,
  isDownloading: Boolean,
  onDownloadToggle: () -> Unit,
  heatmap: Heatmap? = null,
  onOpenVideo: () -> Unit = {},
  abLoop: AbLoopState? = null,
  onSetAbStart: () -> Unit = {},
  onSetAbEnd: () -> Unit = {},
  onClearAbLoop: () -> Unit = {},
  playlists: List<Card> = emptyList(),
  onAddToPlaylist: (playlistId: String) -> Unit = {},
  onCreatePlaylistWithTrack: (title: String) -> Unit = {},
  onOpenComments: () -> Unit = {},
  onRequestPlaylists: () -> Unit = {},
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val spectrum by AudioFxStore.spectrum.collectAsStateWithLifecycle()
  var showLyrics by remember { mutableStateOf(false) }
  var showSaveDialog by remember { mutableStateOf(false) }
  var newPlaylistName by remember { mutableStateOf("") }

  LaunchedEffect(showSaveDialog) {
    if (showSaveDialog) onRequestPlaylists()
  }

  // Smooth slider dragging state so finger scrubbing never fights the timer updates.
  var isDragging by remember { mutableStateOf(false) }
  var dragFraction by remember { mutableFloatStateOf(0f) }

  val safeDurationMs = state.durationMs.coerceAtLeast(0L)
  val displayedPosMs = if (isDragging && safeDurationMs > 0L) {
    (dragFraction * safeDurationMs).toLong()
  } else {
    state.positionMs.coerceIn(0L, safeDurationMs.coerceAtLeast(state.positionMs))
  }
  val sliderFraction = when {
    isDragging -> dragFraction
    safeDurationMs > 0L -> (state.positionMs.toFloat() / safeDurationMs.toFloat()).coerceIn(0f, 1f)
    else -> 0f
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    dragHandle = null,
    containerColor = MaterialTheme.colorScheme.background,
    modifier = Modifier
      .fillMaxSize()
      .testTag("now_playing_sheet"),
  ) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(
          Brush.verticalGradient(
            listOf(
              MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
              MaterialTheme.colorScheme.background,
              MaterialTheme.colorScheme.background,
            ),
          ),
        )
        .statusBarsPadding()
        .navigationBarsPadding(),
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        // Top Header
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          IconButton(
            onClick = onDismiss,
            modifier = Modifier.testTag("now_playing_close_button"),
          ) {
            Icon(
              imageVector = Icons.Filled.KeyboardArrowDown,
              contentDescription = "Tutup pemutar",
              modifier = Modifier.size(30.dp),
            )
          }

          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
              text = "SEDANG DIPUTAR",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              letterSpacing = 1.2.sp,
            )
            state.qualityBadge?.let { badge ->
              Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
              )
            }
          }

          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
              onClick = { showSaveDialog = true },
              modifier = Modifier.testTag("now_playing_save_playlist_button"),
            ) {
              Icon(
                imageVector = Icons.Filled.PlaylistAdd,
                contentDescription = "Simpan ke playlist",
              )
            }
            IconButton(
              onClick = onOpenVideo,
              modifier = Modifier.testTag("now_playing_video_button"),
            ) {
              Icon(
                imageVector = Icons.Filled.SmartDisplay,
                contentDescription = "Putar video",
              )
            }
            IconButton(
              onClick = onOpenComments,
              modifier = Modifier.testTag("now_playing_comments_button"),
            ) {
              Icon(
                imageVector = Icons.AutoMirrored.Filled.Comment,
                contentDescription = "Komentar",
              )
            }
            IconButton(
              onClick = onOpenRelated,
              modifier = Modifier.testTag("now_playing_related_button"),
            ) {
              Icon(
                imageVector = Icons.Filled.AutoAwesome,
                contentDescription = "Lagu terkait & radio",
              )
            }
            IconButton(
              onClick = onOpenAudioFx,
              modifier = Modifier.testTag("now_playing_eq_button"),
            ) {
              Icon(
                imageVector = Icons.Filled.Equalizer,
                contentDescription = "Equalizer & Stereo",
              )
            }
            IconButton(
              onClick = onOpenQueue,
              modifier = Modifier.testTag("now_playing_queue_button"),
            ) {
              Icon(
                imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                contentDescription = "Buka antrean",
              )
            }
          }
        }

        if (showSaveDialog) {
          AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("Simpan ke Playlist") },
            text = {
              Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
              ) {
                OutlinedTextField(
                  value = newPlaylistName,
                  onValueChange = { newPlaylistName = it },
                  label = { Text("Playlist baru") },
                  singleLine = true,
                  modifier = Modifier.fillMaxWidth().testTag("save_playlist_name_field"),
                )
                TextButton(
                  onClick = {
                    if (newPlaylistName.isNotBlank()) {
                      onCreatePlaylistWithTrack(newPlaylistName.trim())
                      newPlaylistName = ""
                      showSaveDialog = false
                    }
                  },
                  enabled = newPlaylistName.isNotBlank(),
                  modifier = Modifier.testTag("save_playlist_create_button"),
                ) { Text("Buat Playlist dari Lagu Ini") }
                // Only the account's own playlists (PL…) can take songs; Liked Music,
                // mixes and other auto lists are left out (as upstream playlists_to_add_to).
                val savablePlaylists = playlists.filter { card ->
                  val pid = (card.target as? LinkTarget.Playlist)?.playlistId
                  pid != null && pid.startsWith("PL")
                }
                if (savablePlaylists.isNotEmpty()) {
                  Text(
                    text = "Atau tambahkan ke:",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  savablePlaylists.forEach { card ->
                    val pid = (card.target as? LinkTarget.Playlist)?.playlistId
                    if (pid != null) {
                      Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                          .fillMaxWidth()
                          .clip(RoundedCornerShape(12.dp))
                          .clickable {
                            onAddToPlaylist(pid)
                            showSaveDialog = false
                          },
                      ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                          Text(
                            text = card.title,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                          )
                          if (card.subtitle.isNotBlank()) {
                            Text(
                              text = card.subtitle,
                              style = MaterialTheme.typography.labelSmall,
                              color = MaterialTheme.colorScheme.onSurfaceVariant,
                              maxLines = 1,
                              overflow = TextOverflow.Ellipsis,
                            )
                          }
                        }
                      }
                    }
                  }
                } else {
                  Text(
                    text = "Belum ada playlist milikmu. Buat playlist baru di atas.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            },
            confirmButton = {
              TextButton(onClick = { showSaveDialog = false }) { Text("Tutup") }
            },
          )
        }

        Spacer(Modifier.height(12.dp))

        // Main Area: Large Artwork OR Synced Lyrics
        Box(
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
          contentAlignment = Alignment.Center,
        ) {
          AnimatedContent(
            targetState = showLyrics,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "now_playing_mode",
          ) { lyricsVisible ->
            if (lyricsVisible) {
              LyricsPanel(
                lyricsState = lyricsState,
                positionMs = displayedPosMs,
                onSeekTo = onSeekTo,
                onRetry = onRetryLyrics,
              )
            } else {
              Box(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
              ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                  ArtworkBox(
                    url = state.artworkUrl,
                    contentDescription = state.title,
                    modifier = Modifier
                      .fillMaxWidth()
                      .aspectRatio(1f),
                    cornerRadiusDp = 24,
                  )
                  Spacer(Modifier.height(10.dp))
                  SpectrumVisualizer(
                    values = spectrum,
                    modifier = Modifier
                      .fillMaxWidth()
                      .height(42.dp),
                  )
                }
              }
            }
          }
        }

        Spacer(Modifier.height(18.dp))

        // Track Title & Artist
        Column(modifier = Modifier.fillMaxWidth()) {
          Text(
            text = state.title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Spacer(Modifier.height(2.dp))
          val canOpenArtist = !state.currentVideoId.isNullOrBlank() && state.subtitle.isNotBlank()
          Text(
            text = state.subtitle,
            style = MaterialTheme.typography.bodyLarge,
            color = if (canOpenArtist) {
              MaterialTheme.colorScheme.primary.copy(alpha = 0.9f)
            } else {
              MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(8.dp))
              .clickable(enabled = canOpenArtist) {
                onArtistClick(state.artistId, state.subtitle)
              }
              .padding(vertical = 8.dp, horizontal = 2.dp)
              .testTag("now_playing_artist_button"),
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          IconButton(
            onClick = onToggleLike,
            modifier = Modifier.testTag("now_playing_like_button"),
          ) {
            Icon(
              imageVector = if (rating == SongRating.LIKE) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
              contentDescription = "Suka",
              tint = if (rating == SongRating.LIKE) {
                MaterialTheme.colorScheme.primary
              } else {
                MaterialTheme.colorScheme.onSurfaceVariant
              },
            )
          }
          IconButton(
            onClick = onToggleDislike,
            modifier = Modifier.testTag("now_playing_dislike_button"),
          ) {
            Icon(
              imageVector = if (rating == SongRating.DISLIKE) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown,
              contentDescription = "Tidak suka",
              tint = if (rating == SongRating.DISLIKE) {
                MaterialTheme.colorScheme.primary
              } else {
                MaterialTheme.colorScheme.onSurfaceVariant
              },
            )
          }
          IconButton(
            onClick = onDownloadToggle,
            enabled = !isDownloading,
            modifier = Modifier.testTag("now_playing_download_button"),
          ) {
            if (isDownloading) {
              CircularProgressIndicator(
                strokeWidth = 2.dp,
                modifier = Modifier.size(20.dp),
              )
            } else {
              Icon(
                imageVector = if (isDownloaded) Icons.Filled.DownloadDone else Icons.Filled.DownloadForOffline,
                contentDescription = if (isDownloaded) "Hapus unduhan" else "Unduh offline",
                tint = if (isDownloaded) {
                  MaterialTheme.colorScheme.primary
                } else {
                  MaterialTheme.colorScheme.onSurfaceVariant
                },
              )
            }
          }
        }

        Spacer(Modifier.height(6.dp))

        // "Most replayed" graph (port heatmap.rs): drawn behind the seek bar
        heatmap?.let { hm ->
          val barColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
          val peakColor = MaterialTheme.colorScheme.primary
          Canvas(
            modifier = Modifier
              .fillMaxWidth()
              .height(26.dp)
              .padding(horizontal = 4.dp)
              .testTag("now_playing_heatmap"),
          ) {
            val bars = 100
            val step = size.width / bars
            for (i in 0 until bars) {
              val t = i / (bars - 1f)
              val h = (hm.at(t) * size.height).coerceAtLeast(1f)
              drawRoundRect(
                color = barColor,
                topLeft = Offset(i * step, size.height - h),
                size = Size(step * 0.65f, h),
                cornerRadius = CornerRadius(2f, 2f),
              )
            }
            hm.peak?.let { peak ->
              val x = (peak * size.width).coerceIn(0f, size.width)
              drawRoundRect(
                color = peakColor,
                topLeft = Offset(x - 1.5f, 0f),
                size = Size(3f, size.height),
                cornerRadius = CornerRadius(1.5f, 1.5f),
              )
            }
          }
        }

        // Smooth Seek Bar Slider
        Slider(
          value = sliderFraction,
          onValueChange = { fraction ->
            isDragging = true
            dragFraction = fraction
          },
          onValueChangeFinished = {
            if (safeDurationMs > 0L) {
              val targetMs = (dragFraction * safeDurationMs).toLong()
              onSeekTo(targetMs)
            }
            isDragging = false
          },
          enabled = safeDurationMs > 0L,
          colors = SliderDefaults.colors(
            thumbColor = MaterialTheme.colorScheme.primary,
            activeTrackColor = MaterialTheme.colorScheme.primary,
            inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f),
          ),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("now_playing_seek_slider"),
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = formatMillis(displayedPosMs),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = if (safeDurationMs > 0L) formatMillis(safeDurationMs) else "--:--",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        // A-B repeat controls (port ui/ab_loop.rs)
        val activeLoop = abLoop?.takeIf { it.videoId == state.currentVideoId }
        Row(
          modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onSetAbStart).testTag("ab_loop_a"),
          ) {
            Text(
              text = "A · ${formatMillis(activeLoop?.startMs ?: 0L)}",
              style = MaterialTheme.typography.labelSmall,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            )
          }
          Surface(
            color = if (activeLoop?.endMs != null) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onSetAbEnd).testTag("ab_loop_b"),
          ) {
            Text(
              text = activeLoop?.endMs?.let { "B · ${formatMillis(it)}" } ?: "Set B",
              style = MaterialTheme.typography.labelSmall,
              color = if (activeLoop?.endMs != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            )
          }
          if (activeLoop != null) {
            Surface(
              color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
              shape = RoundedCornerShape(16.dp),
              modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClearAbLoop).testTag("ab_loop_clear"),
            ) {
              Text(
                text = "Hapus Loop",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
              )
            }
          }
        }

        Spacer(Modifier.height(14.dp))

        // Playback Controls Row
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceEvenly,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          IconButton(
            onClick = onToggleShuffle,
            modifier = Modifier.testTag("now_playing_shuffle_button"),
          ) {
            Icon(
              imageVector = Icons.Filled.Shuffle,
              contentDescription = "Acak",
              tint = if (state.shuffleEnabled) {
                MaterialTheme.colorScheme.primary
              } else {
                MaterialTheme.colorScheme.onSurfaceVariant
              },
            )
          }

          IconButton(
            onClick = onPrevious,
            modifier = Modifier
              .size(56.dp)
              .testTag("now_playing_prev_button"),
          ) {
            Icon(
              imageVector = Icons.Filled.SkipPrevious,
              contentDescription = "Sebelumnya",
              modifier = Modifier.size(36.dp),
            )
          }

          FilledIconButton(
            onClick = onTogglePlay,
            shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(
              containerColor = MaterialTheme.colorScheme.primary,
              contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            modifier = Modifier
              .size(72.dp)
              .testTag("now_playing_play_pause_button"),
          ) {
            if (state.isResolving || state.isBuffering) {
              CircularProgressIndicator(
                color = MaterialTheme.colorScheme.onPrimary,
                strokeWidth = 3.dp,
                modifier = Modifier.size(28.dp),
              )
            } else {
              Icon(
                imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (state.isPlaying) "Jeda" else "Putar",
                modifier = Modifier.size(38.dp),
              )
            }
          }

          IconButton(
            onClick = onNext,
            modifier = Modifier
              .size(56.dp)
              .testTag("now_playing_next_button"),
          ) {
            Icon(
              imageVector = Icons.Filled.SkipNext,
              contentDescription = "Berikutnya",
              modifier = Modifier.size(36.dp),
            )
          }

          IconButton(
            onClick = onCycleRepeat,
            modifier = Modifier.testTag("now_playing_repeat_button"),
          ) {
            Icon(
              imageVector = if (state.repeatMode == RepeatMode.ONE) {
                Icons.Filled.RepeatOne
              } else {
                Icons.Filled.Repeat
              },
              contentDescription = when (state.repeatMode) {
                RepeatMode.OFF -> "Ulangi mati"
                RepeatMode.ALL -> "Ulangi semua"
                RepeatMode.ONE -> "Ulangi satu lagu"
              },
              tint = if (state.repeatMode != RepeatMode.OFF) {
                MaterialTheme.colorScheme.primary
              } else {
                MaterialTheme.colorScheme.onSurfaceVariant
              },
            )
          }
        }

        Spacer(Modifier.height(10.dp))

        // Bottom Actions: Lyrics toggle & Queue
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Surface(
            color = if (showLyrics) {
              MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
            } else {
              MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
            },
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
              .clip(RoundedCornerShape(24.dp))
              .clickable { showLyrics = !showLyrics }
              .testTag("now_playing_lyrics_toggle"),
          ) {
            Row(
              modifier = Modifier
                .height(48.dp)
                .padding(horizontal = 16.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                imageVector = Icons.Filled.Lyrics,
                contentDescription = null,
                tint = if (showLyrics) {
                  MaterialTheme.colorScheme.primary
                } else {
                  MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.size(20.dp),
              )
              Text(
                text = if (showLyrics) "Tampilkan Sampul" else "Lirik",
                style = MaterialTheme.typography.labelLarge,
                color = if (showLyrics) {
                  MaterialTheme.colorScheme.primary
                } else {
                  MaterialTheme.colorScheme.onSurface
                },
              )
            }
          }

          Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
              .clip(RoundedCornerShape(24.dp))
              .clickable(onClick = onOpenQueue)
              .testTag("now_playing_queue_chip"),
          ) {
            Row(
              modifier = Modifier
                .height(48.dp)
                .padding(horizontal = 16.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
              )
              Text(
                text = "Antrean (${state.queue.size})",
                style = MaterialTheme.typography.labelLarge,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun LyricsPanel(
  lyricsState: LyricsUiState,
  positionMs: Long,
  onSeekTo: (Long) -> Unit,
  onRetry: () -> Unit,
) {
  Surface(
    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
    shape = RoundedCornerShape(24.dp),
    modifier = Modifier
      .fillMaxSize()
      .testTag("lyrics_panel"),
  ) {
    when (lyricsState) {
      LyricsUiState.Idle, is LyricsUiState.Loading -> {
        Box(
          modifier = Modifier.fillMaxSize(),
          contentAlignment = Alignment.Center,
        ) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Text(
              text = "Mencari lirik lagu…",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      is LyricsUiState.Empty -> {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
          contentAlignment = Alignment.Center,
        ) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = Icons.Filled.MusicNote,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(36.dp),
            )
            Text(
              text = "Lirik tidak tersedia",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = "Belum ditemukan lirik yang cocok untuk lagu ini.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
            )
          }
        }
      }

      is LyricsUiState.Error -> {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
          contentAlignment = Alignment.Center,
        ) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text(
              text = "Gagal memuat lirik",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = lyricsState.message,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
            )
            TextButton(onClick = onRetry) {
              Text("Coba lagi")
            }
          }
        }
      }

      is LyricsUiState.Success -> {
        val result = lyricsState.lyrics
        val synced = result.sync != LyricsSync.NONE
        val listState = rememberLazyListState()
        val context = LocalContext.current
        var showExtra by remember(lyricsState.videoId) { mutableStateOf(false) }
        var karaoke by remember(lyricsState.videoId) { mutableStateOf(true) }
        var extras by remember(lyricsState.videoId, result) { mutableStateOf<LyricsExtras?>(null) }
        LaunchedEffect(showExtra, lyricsState.videoId, result) {
          if (showExtra && extras == null) {
            extras = LyricsExtrasClient.extras(
              context = context,
              cacheKey = lyricsState.videoId,
              lines = result.lines.map { it.text },
              target = LyricsExtrasClient.targetLanguage(),
              translate = true,
            )
          }
        }
        val activeIndex by remember(result, positionMs) {
          derivedStateOf {
            if (!synced) {
              -1
            } else {
              result.lines.indexOfLast { line ->
                positionMs >= line.startMs.toLong()
              }
            }
          }
        }

        LaunchedEffect(activeIndex) {
          if (synced && activeIndex >= 0) {
            listState.animateScrollToItem((activeIndex - 2).coerceAtLeast(0))
          }
        }

        LazyColumn(
          state = listState,
          contentPadding = PaddingValues(horizontal = 20.dp, vertical = 28.dp),
          verticalArrangement = Arrangement.spacedBy(14.dp),
          modifier = Modifier.fillMaxSize(),
        ) {
          item(key = "lyrics_extra_toggle") {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              TextButton(
                onClick = { showExtra = !showExtra },
                modifier = Modifier.testTag("lyrics_translate_toggle"),
              ) {
                Text(if (showExtra) "Sembunyikan Terjemahan" else "Terjemahkan Lirik")
              }
              if (synced) {
                TextButton(
                  onClick = { karaoke = !karaoke },
                  modifier = Modifier.testTag("lyrics_karaoke_toggle"),
                ) {
                  Text(if (karaoke) "Karaoke: Aktif" else "Karaoke: Mati")
                }
              }
            }
          }
          itemsIndexed(
            items = result.lines,
            key = { index, line -> "lyr_${index}_${line.startMs}" },
          ) { index, line ->
            val isActive = synced && index == activeIndex
            val isPast = synced && activeIndex >= 0 && index < activeIndex
            val displayText = if (line.instrumental) "♪ ♪ ♪" else line.text
            val romanLine = if (showExtra) extras?.roman?.getOrNull(index) else null
            val transLine = if (showExtra) extras?.trans?.getOrNull(index) else null
            // Karaoke highlight: each word starts lighting only when its own time comes,
            // using word timings from the core (real word-synced timings, or the line's
            // time shared between its words by length for line-synced lyrics).
            val karaokeText = if (isActive && synced && karaoke && !line.instrumental && line.text.isNotBlank()) {
              val dimColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
              val accentColor = MaterialTheme.colorScheme.primary
              val segments: List<Triple<Long, Long, String>> = if (line.parts.isNotEmpty()) {
                line.parts.map { Triple(it.startMs.toLong(), it.endMs.toLong(), it.text) }
              } else {
                // Fallback if the native core sent no word timings for this line.
                val lineStart = line.startMs.toLong()
                val nextStart = result.lines.getOrNull(index + 1)?.startMs?.toLong()
                val words = displayText.split(" ")
                val lineEnd = line.endMs.toLong().takeIf { it > lineStart }
                  ?: nextStart?.takeIf { it > lineStart }
                  ?: (lineStart + (words.size * 400L).coerceAtLeast(800L))
                val total = words.sumOf { it.length }.coerceAtLeast(1)
                var done = 0
                words.mapIndexed { wi, w ->
                  val from = lineStart + (lineEnd - lineStart) * done / total
                  done += w.length
                  val to = (lineStart + (lineEnd - lineStart) * done / total).coerceAtLeast(from)
                  Triple(from, to, if (wi < words.lastIndex) "$w " else w)
                }
              }
              buildAnnotatedString {
                segments.forEach { (startMs, endMs, word) ->
                  val progress = when {
                    positionMs < startMs -> 0f
                    endMs <= startMs || positionMs >= endMs -> 1f
                    else -> ((positionMs - startMs).toFloat() / (endMs - startMs).toFloat()).coerceIn(0f, 1f)
                  }
                  val color = when {
                    progress >= 1f -> accentColor
                    progress <= 0f -> dimColor
                    else -> lerp(dimColor, accentColor, progress)
                  }
                  withStyle(
                    SpanStyle(
                      color = color,
                      fontWeight = if (progress > 0f) FontWeight.Bold else FontWeight.SemiBold,
                    ),
                  ) {
                    append(word)
                  }
                }
              }
            } else null
            if (displayText.isNotBlank()) {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(10.dp))
                  .clickable(enabled = synced) {
                    onSeekTo(line.startMs.toLong().coerceAtLeast(0L))
                  }
                  .padding(vertical = 4.dp, horizontal = 4.dp),
              ) {
                Text(
                  text = karaokeText ?: androidx.compose.ui.text.AnnotatedString(displayText),
                  style = if (isActive) {
                    MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                  } else {
                    MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium)
                  },
                  color = if (karaokeText != null) {
                    androidx.compose.ui.graphics.Color.Unspecified
                  } else {
                    when {
                      !synced -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f)
                      isActive -> MaterialTheme.colorScheme.primary
                      isPast -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                      else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                    }
                  },
                )
                if (!romanLine.isNullOrBlank()) {
                  Text(
                    text = romanLine,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                  )
                }
                if (!transLine.isNullOrBlank() && transLine != displayText) {
                  Text(
                    text = transLine,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                  )
                }
              }
            }
          }
          item(key = "lyrics_footer") {
            Spacer(Modifier.height(10.dp))
            Text(
              text = buildString {
                append("Sumber: ${result.providerName}")
                if (synced) append(" · Tersinkronisasi")
                if (result.songwriters.isNotEmpty()) {
                  append("\nPenulis lagu: ${result.songwriters.joinToString(", ")}")
                }
              },
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
            )
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueSheet(
  state: PlayerUiState,
  onDismiss: () -> Unit,
  onPlayIndex: (Int) -> Unit,
  onRemoveIndex: (Int) -> Unit,
) {
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surface,
    modifier = Modifier.testTag("queue_sheet"),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(bottom = 16.dp),
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Antrean Putar (${state.queue.size})",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
        )
        IconButton(onClick = onDismiss) {
          Icon(Icons.Filled.Close, contentDescription = "Tutup antrean")
        }
      }
      if (state.queue.isEmpty()) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .padding(32.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = "Antrean masih kosong.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else {
        LazyColumn(
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
          modifier = Modifier.height(360.dp),
        ) {
          itemsIndexed(
            items = state.queue,
            key = { index, t -> "q_${index}_${t.videoId}" },
          ) { index, track ->
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              TrackRow(
                track = track,
                isCurrent = index == state.queueIndex,
                onClick = { onPlayIndex(index) },
                modifier = Modifier.weight(1f),
              )
              IconButton(
                onClick = { onRemoveIndex(index) },
                modifier = Modifier.testTag("queue_remove_$index"),
              ) {
                Icon(
                  imageVector = Icons.Filled.Close,
                  contentDescription = "Hapus dari antrean",
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RelatedSheet(
  state: RelatedUiState,
  currentVideoId: String?,
  onDismiss: () -> Unit,
  onRetry: () -> Unit,
  onTrackClick: (Track, List<Track>) -> Unit,
  onCardClick: (Card) -> Unit,
) {
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surface,
    modifier = Modifier.testTag("related_sheet"),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(bottom = 16.dp),
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Lagu Terkait & Radio",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
        )
        IconButton(onClick = onDismiss) {
          Icon(Icons.Filled.Close, contentDescription = "Tutup lagu terkait")
        }
      }
      when (state) {
        RelatedUiState.Idle, is RelatedUiState.Loading -> {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(36.dp),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
          }
        }

        is RelatedUiState.Empty -> {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(32.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = "Belum ada lagu terkait untuk lagu ini.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        is RelatedUiState.Error -> {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text(
              text = state.message,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.error,
              textAlign = TextAlign.Center,
            )
            TextButton(onClick = onRetry) {
              Text("Coba Lagi")
            }
          }
        }

        is RelatedUiState.Success -> {
          val allTracks = state.shelves.flatMap { it.tracks }
          LazyColumn(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.height(460.dp),
          ) {
            state.shelves.forEachIndexed { shelfIndex, shelf ->
              item(key = "related_header_$shelfIndex") {
                Text(
                  text = shelf.title,
                  style = MaterialTheme.typography.titleSmall,
                  fontWeight = FontWeight.Bold,
                  modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                )
              }
              if (shelf.tracks.isNotEmpty()) {
                itemsIndexed(
                  items = shelf.tracks,
                  key = { idx, t -> "related_track_${shelfIndex}_${idx}_${t.videoId}" },
                ) { _, track ->
                  TrackRow(
                    track = track,
                    isCurrent = track.videoId == currentVideoId,
                    onClick = { onTrackClick(track, allTracks) },
                  )
                }
              } else if (shelf.cards.isNotEmpty()) {
                item(key = "related_cards_$shelfIndex") {
                  LazyRow(
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                  ) {
                    itemsIndexed(
                      items = shelf.cards,
                      key = { idx, c -> "related_card_${shelfIndex}_${idx}_${c.title}_${c.hashCode()}" },
                    ) { _, card ->
                      ShelfCardItem(
                        card = card,
                        isCurrent = card.videoId != null && card.videoId == currentVideoId,
                        onClick = { onCardClick(card) },
                      )
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommentsSheet(
  state: CommentsUiState,
  onDismiss: () -> Unit,
  onRetry: () -> Unit,
  onLoadMore: () -> Unit,
) {
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surface,
    modifier = Modifier.testTag("comments_sheet"),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(bottom = 16.dp),
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Komentar",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
        )
        IconButton(onClick = onDismiss) {
          Icon(Icons.Filled.Close, contentDescription = "Tutup komentar")
        }
      }
      when (state) {
        CommentsUiState.Idle, is CommentsUiState.Loading -> {
          Box(
            modifier = Modifier.fillMaxWidth().padding(36.dp),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
          }
        }

        CommentsUiState.Off -> {
          Box(
            modifier = Modifier.fillMaxWidth().padding(32.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = "Komentar dinonaktifkan untuk lagu ini.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        is CommentsUiState.Error -> {
          Column(
            modifier = Modifier.fillMaxWidth().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text(
              text = state.message,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.error,
              textAlign = TextAlign.Center,
            )
            TextButton(onClick = onRetry) { Text("Coba Lagi") }
          }
        }

        is CommentsUiState.Success -> {
          val showMoreFooter = state.hasMore || state.loadingMore || state.loadMoreError != null
          if (state.comments.isEmpty() && !showMoreFooter) {
            Box(
              modifier = Modifier.fillMaxWidth().padding(32.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = "Belum ada komentar.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          } else {
            LazyColumn(
              contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
              modifier = Modifier.height(460.dp),
            ) {
              itemsIndexed(
                items = state.comments,
                key = { index, c -> "comment_${index}_${c.author.hashCode()}_${c.text.hashCode()}" },
              ) { _, comment ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                  Text(
                    text = comment.author,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                  )
                  Text(
                    text = comment.text,
                    style = MaterialTheme.typography.bodyMedium,
                  )
                  val meta = listOf(comment.likeCount, comment.published)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                  if (meta.isNotBlank()) {
                    Text(
                      text = meta,
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              }
              if (showMoreFooter) {
                item(key = "comments_more") {
                  Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                  ) {
                    if (state.loadMoreError != null && !state.loadingMore) {
                      Text(
                        text = state.loadMoreError,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                      )
                    }
                    when {
                      state.loadingMore -> CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                      )
                      state.hasMore -> TextButton(
                        onClick = onLoadMore,
                        modifier = Modifier.testTag("comments_load_more_button"),
                      ) {
                        Text(if (state.loadMoreError != null) "Coba Muat Lagi" else "Muat Lebih Banyak Komentar")
                      }
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}
