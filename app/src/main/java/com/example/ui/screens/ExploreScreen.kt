package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.CoreState
import com.example.ui.ExploreUiState
import com.example.ui.MoodDetailState
import uniffi.ytm_core.Card
import uniffi.ytm_core.MoodItem
import uniffi.ytm_core.Shelf
import uniffi.ytm_core.Track

@Composable
fun ExploreScreen(
  coreState: CoreState,
  exploreState: ExploreUiState,
  moodState: MoodDetailState,
  currentVideoId: String?,
  onRefresh: () -> Unit,
  onMoodClick: (MoodItem) -> Unit,
  onCloseMood: () -> Unit,
  onTrackClick: (Track, List<Track>) -> Unit,
  onCardClick: (Card) -> Unit,
  onArtistClick: (artistId: String?, artistName: String) -> Unit,
) {
  if (moodState !is MoodDetailState.Closed) {
    BackHandler { onCloseMood() }
    MoodDetailContent(
      state = moodState,
      currentVideoId = currentVideoId,
      onBack = onCloseMood,
      onRetry = { mood -> onMoodClick(mood) },
      onTrackClick = onTrackClick,
      onCardClick = onCardClick,
      onArtistClick = onArtistClick,
    )
    return
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .testTag("explore_list"),
    contentPadding = PaddingValues(bottom = 28.dp),
    verticalArrangement = Arrangement.spacedBy(18.dp),
  ) {
    item(key = "explore_header") {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Jelajah",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
          )
          Text(
            text = "Mood, genre, tangga lagu, dan rilis baru",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(
          onClick = onRefresh,
          modifier = Modifier.testTag("explore_refresh_button"),
        ) {
          Icon(
            imageVector = Icons.Filled.Refresh,
            contentDescription = "Muat ulang Jelajah",
          )
        }
      }
    }

    when {
      coreState !is CoreState.Ready -> {
        item(key = "explore_native_notice") {
          InfoCard(
            icon = Icons.Filled.Explore,
            title = "Jelajah siap saat mesin audio aktif",
            subtitle = "Hubungkan ke build Rust arm64-v8a untuk memuat mood, tangga lagu, dan rilis terbaru langsung dari YouTube Music.",
          )
        }
      }

      exploreState is ExploreUiState.Idle || exploreState is ExploreUiState.Loading -> {
        item(key = "explore_loading") {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 48.dp),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
          }
        }
      }

      exploreState is ExploreUiState.Error -> {
        item(key = "explore_error") {
          Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp),
          ) {
            Column(
              modifier = Modifier.padding(20.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Text(
                text = "Gagal memuat Jelajah",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                text = exploreState.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Button(
                onClick = onRefresh,
                modifier = Modifier.testTag("explore_retry_button"),
              ) {
                Text("Coba lagi")
              }
            }
          }
        }
      }

      exploreState is ExploreUiState.Success -> {
        val page = exploreState.page
        if (page.moods.isNotEmpty()) {
          item(key = "moods_title") {
            Text(
              text = "Mood & Genre",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
              modifier = Modifier.padding(horizontal = 16.dp),
            )
          }
          item(key = "moods_grid") {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              page.moods.chunked(2).forEach { pair ->
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  pair.forEach { mood ->
                    MoodTile(
                      mood = mood,
                      onClick = { onMoodClick(mood) },
                      modifier = Modifier.weight(1f),
                    )
                  }
                  if (pair.size == 1) {
                    Spacer(Modifier.weight(1f))
                  }
                }
              }
            }
          }
        }

        items(
          items = page.shelves,
          key = { shelf -> "explore_shelf_${shelf.title}_${shelf.hashCode()}" },
        ) { shelf ->
          ExploreShelfSection(
            shelf = shelf,
            currentVideoId = currentVideoId,
            onTrackClick = onTrackClick,
            onCardClick = onCardClick,
            onArtistClick = onArtistClick,
          )
        }

        if (page.moods.isEmpty() && page.shelves.isEmpty()) {
          item(key = "explore_empty") {
            InfoCard(
              icon = Icons.Filled.Explore,
              title = "Belum ada konten Jelajah",
              subtitle = "Tarik atau tekan tombol muat ulang untuk mencoba mengambil data terbaru.",
            )
          }
        }
      }
    }
  }
}

@Composable
private fun MoodTile(
  mood: MoodItem,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val accentColor = mood.stripeColor?.let { raw ->
    val rgb = (raw.toLong() and 0x00FFFFFFL) or 0xFF000000L
    Color(rgb)
  } ?: MaterialTheme.colorScheme.primary

  Surface(
    color = MaterialTheme.colorScheme.surface,
    shape = RoundedCornerShape(14.dp),
    modifier = modifier
      .height(58.dp)
      .clip(RoundedCornerShape(14.dp))
      .clickable(onClick = onClick)
      .testTag("mood_tile_${mood.title}"),
  ) {
    Row(
      modifier = Modifier.fillMaxSize(),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier = Modifier
          .width(6.dp)
          .height(58.dp)
          .background(accentColor),
      )
      Text(
        text = mood.title,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(horizontal = 12.dp),
      )
    }
  }
}

@Composable
private fun ExploreShelfSection(
  shelf: Shelf,
  currentVideoId: String?,
  onTrackClick: (Track, List<Track>) -> Unit,
  onCardClick: (Card) -> Unit,
  onArtistClick: (artistId: String?, artistName: String) -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(
      text = shelf.title,
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.Bold,
      modifier = Modifier.padding(horizontal = 16.dp),
    )
    if (shelf.tracks.isNotEmpty()) {
      Column(
        modifier = Modifier.padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        shelf.tracks.forEach { track ->
          TrackRow(
            track = track,
            isCurrent = track.videoId == currentVideoId,
            onClick = { onTrackClick(track, shelf.tracks) },
            onArtistClick = onArtistClick,
          )
        }
      }
    } else if (shelf.cards.isNotEmpty()) {
      LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        items(
          items = shelf.cards,
          key = { c -> "${c.videoId ?: c.title}_${c.hashCode()}" },
        ) { card ->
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

@Composable
private fun MoodDetailContent(
  state: MoodDetailState,
  currentVideoId: String?,
  onBack: () -> Unit,
  onRetry: (MoodItem) -> Unit,
  onTrackClick: (Track, List<Track>) -> Unit,
  onCardClick: (Card) -> Unit,
  onArtistClick: (artistId: String?, artistName: String) -> Unit,
) {
  val title = when (state) {
    is MoodDetailState.Loading -> state.mood.title
    is MoodDetailState.Success -> state.mood.title
    is MoodDetailState.Error -> state.mood.title
    MoodDetailState.Closed -> ""
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .testTag("mood_detail_list"),
    contentPadding = PaddingValues(bottom = 28.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    item(key = "mood_header") {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(
          onClick = onBack,
          modifier = Modifier.testTag("mood_back_button"),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = "Kembali ke Jelajah",
          )
        }
        Text(
          text = title,
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    when (state) {
      is MoodDetailState.Loading -> {
        item(key = "mood_loading") {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 48.dp),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
          }
        }
      }

      is MoodDetailState.Error -> {
        item(key = "mood_error") {
          Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp),
          ) {
            Column(
              modifier = Modifier.padding(20.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Text(
                text = "Gagal memuat kategori",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                text = state.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Button(onClick = { onRetry(state.mood) }) {
                Text("Coba lagi")
              }
            }
          }
        }
      }

      is MoodDetailState.Success -> {
        if (state.shelves.isEmpty()) {
          item(key = "mood_empty") {
            InfoCard(
              icon = Icons.Filled.Explore,
              title = "Belum ada daftar lagu",
              subtitle = "Kategori ini tidak mengembalikan item musik saat ini.",
            )
          }
        } else {
          items(
            items = state.shelves,
            key = { s -> "mood_shelf_${s.title}_${s.hashCode()}" },
          ) { shelf ->
            ExploreShelfSection(
              shelf = shelf,
              currentVideoId = currentVideoId,
              onTrackClick = onTrackClick,
              onCardClick = onCardClick,
              onArtistClick = onArtistClick,
            )
          }
        }
      }

      MoodDetailState.Closed -> Unit
    }
  }
}

@Composable
private fun InfoCard(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  title: String,
  subtitle: String,
) {
  Card(
    shape = RoundedCornerShape(20.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Box(
        modifier = Modifier
          .size(52.dp)
          .clip(RoundedCornerShape(16.dp))
          .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(26.dp),
        )
      }
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}
