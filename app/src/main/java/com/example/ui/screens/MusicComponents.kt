package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.playback.EqConstants
import com.example.ui.PlayerUiState
import uniffi.ytm_core.Card
import uniffi.ytm_core.Track

fun formatDuration(seconds: UInt?): String? {
  val total = seconds?.toInt() ?: return null
  if (total <= 0) return null
  val h = total / 3600
  val m = (total % 3600) / 60
  val s = total % 60
  return if (h > 0) {
    "%d:%02d:%02d".format(h, m, s)
  } else {
    "%d:%02d".format(m, s)
  }
}

@Composable
fun ArtworkBox(
  url: String?,
  contentDescription: String?,
  modifier: Modifier = Modifier,
  cornerRadiusDp: Int = 10,
) {
  Box(
    modifier = modifier
      .clip(RoundedCornerShape(cornerRadiusDp.dp))
      .background(MaterialTheme.colorScheme.surfaceVariant),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = Icons.Filled.GraphicEq,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
      modifier = Modifier.size(22.dp),
    )
    if (!url.isNullOrBlank()) {
      AsyncImage(
        model = url,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )
    }
  }
}

@Composable
fun TrackRow(
  track: Track,
  isCurrent: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  onArtistClick: ((artistId: String?, artistName: String) -> Unit)? = null,
) {
  val durationText = formatDuration(track.durationSecs)
  val metaParts = buildList {
    if (track.artist.isNotBlank()) add(track.artist)
    if (!track.album.isNullOrBlank()) add(track.album!!)
    if (durationText != null) add(durationText)
  }
  val containerColor = if (isCurrent) {
    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
  } else {
    MaterialTheme.colorScheme.surface.copy(alpha = 0f)
  }

  Surface(
    color = containerColor,
    shape = RoundedCornerShape(14.dp),
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .clickable(onClick = onClick)
      .testTag("track_row_${track.videoId}"),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 10.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(modifier = Modifier.size(52.dp)) {
        ArtworkBox(
          url = track.thumbnailUrl,
          contentDescription = track.title,
          modifier = Modifier.fillMaxSize(),
          cornerRadiusDp = 10,
        )
        if (isCurrent) {
          Box(
            modifier = Modifier
              .fillMaxSize()
              .clip(RoundedCornerShape(10.dp))
              .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f)),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.Filled.GraphicEq,
              contentDescription = "Sedang diputar",
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(22.dp),
            )
          }
        }
      }

      Spacer(Modifier.width(12.dp))

      Column(modifier = Modifier.weight(1f)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = track.title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
            color = if (isCurrent) {
              MaterialTheme.colorScheme.primary
            } else {
              MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          if (track.explicit) {
            Surface(
              color = MaterialTheme.colorScheme.surfaceVariant,
              shape = RoundedCornerShape(4.dp),
            ) {
              Text(
                text = "E",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
              )
            }
          }
        }
        Spacer(Modifier.height(2.dp))
        Text(
          text = metaParts.joinToString(" · ").ifBlank { "YouTube Music" },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      if (onArtistClick != null && track.artist.isNotBlank()) {
        IconButton(
          onClick = { onArtistClick(track.artistId, track.artist) },
          modifier = Modifier.testTag("track_artist_button_${track.videoId}"),
        ) {
          Icon(
            imageVector = Icons.Filled.Person,
            contentDescription = "Buka artis ${track.artist}",
            tint = if (isCurrent) {
              MaterialTheme.colorScheme.primary
            } else {
              MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
            },
            modifier = Modifier.size(18.dp),
          )
        }
      } else if (isCurrent) {
        Spacer(Modifier.width(8.dp))
        Icon(
          imageVector = Icons.Filled.PlayArrow,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(20.dp),
        )
      }
    }
  }
}

@Composable
fun ShelfCardItem(
  card: Card,
  isCurrent: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .width(142.dp)
      .clip(RoundedCornerShape(14.dp))
      .clickable(onClick = onClick)
      .padding(4.dp)
      .testTag("home_card_${card.videoId ?: card.title.hashCode()}"),
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .aspectRatio(1f),
    ) {
      ArtworkBox(
        url = card.thumbnailUrl,
        contentDescription = card.title,
        modifier = Modifier.fillMaxSize(),
        cornerRadiusDp = 12,
      )
      if (!card.videoId.isNullOrBlank()) {
        Box(
          modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(8.dp)
            .size(32.dp)
            .clip(CircleShape)
            .background(
              if (isCurrent) {
                MaterialTheme.colorScheme.primary
              } else {
                MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f)
              },
            ),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = if (isCurrent) Icons.Filled.GraphicEq else Icons.Filled.PlayArrow,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(18.dp),
          )
        }
      }
    }
    Spacer(Modifier.height(8.dp))
    Text(
      text = card.title,
      style = MaterialTheme.typography.bodyMedium,
      fontWeight = FontWeight.SemiBold,
      color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
    if (card.subtitle.isNotBlank()) {
      Spacer(Modifier.height(2.dp))
      Text(
        text = card.subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
fun MiniPlayerBar(
  state: PlayerUiState,
  onClick: () -> Unit,
  onTogglePlay: () -> Unit,
  onNext: () -> Unit,
) {
  val progress = if (state.durationMs > 0L) {
    (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f)
  } else {
    0f
  }
  val hasTrack = !state.currentVideoId.isNullOrBlank()

  Surface(
    color = MaterialTheme.colorScheme.surfaceVariant,
    tonalElevation = 4.dp,
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 6.dp)
      .clip(RoundedCornerShape(16.dp))
      .clickable(enabled = hasTrack, onClick = onClick)
      .testTag("mini_player_bar"),
  ) {
    Column(modifier = Modifier.fillMaxWidth()) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        ArtworkBox(
          url = state.artworkUrl,
          contentDescription = state.title,
          modifier = Modifier.size(44.dp),
          cornerRadiusDp = 10,
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = state.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(
              text = state.subtitle,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f, fill = false),
            )
            state.qualityBadge?.let { badge ->
              Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                shape = RoundedCornerShape(6.dp),
              ) {
                Text(
                  text = badge,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.primary,
                  maxLines = 1,
                  modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                )
              }
            }
          }
        }
        if (state.isResolving || state.isBuffering) {
          Box(
            modifier = Modifier.size(48.dp),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator(
              strokeWidth = 2.5.dp,
              modifier = Modifier.size(22.dp),
              color = MaterialTheme.colorScheme.primary,
            )
          }
        } else {
          IconButton(
            onClick = onTogglePlay,
            modifier = Modifier.testTag("mini_player_toggle"),
          ) {
            Icon(
              imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
              contentDescription = if (state.isPlaying) "Jeda" else "Putar",
            )
          }
        }
        if (state.hasNext) {
          IconButton(
            onClick = onNext,
            modifier = Modifier.testTag("mini_player_next"),
          ) {
            Icon(
              imageVector = Icons.Filled.SkipNext,
              contentDescription = "Berikutnya",
            )
          }
        }
      }
      if (hasTrack && state.durationMs > 0L) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(2.5.dp)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
        ) {
          Box(
            modifier = Modifier
              .fillMaxWidth(progress)
              .height(2.5.dp)
              .background(MaterialTheme.colorScheme.primary),
          )
        }
      }
    }
  }
}

/** 24-band live spectrum bars fed by `AeriAudioProcessor` via `AudioFxStore.spectrum`. */
@Composable
fun SpectrumVisualizer(
  values: FloatArray,
  modifier: Modifier = Modifier,
) {
  val accent = MaterialTheme.colorScheme.primary
  Canvas(modifier = modifier.testTag("now_playing_spectrum")) {
    val bars = EqConstants.SPECTRUM_BARS
    val gap = 3.dp.toPx()
    val barWidth = ((size.width - gap * (bars - 1)) / bars).coerceAtLeast(1f)
    val minHeight = 2.dp.toPx()
    for (i in 0 until bars) {
      val level = values.getOrElse(i) { 0f }.coerceIn(0f, 1f)
      val barHeight = (size.height * (0.08f + 0.92f * level)).coerceAtLeast(minHeight)
      val x = i * (barWidth + gap)
      drawRoundRect(
        color = accent.copy(alpha = 0.35f + 0.65f * level),
        topLeft = Offset(x, size.height - barHeight),
        size = Size(barWidth, barHeight),
        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
      )
    }
  }
}
