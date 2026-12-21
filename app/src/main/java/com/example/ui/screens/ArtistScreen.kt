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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.ui.ArtistDetailState
import uniffi.ytm_core.Card
import uniffi.ytm_core.Track

@Composable
fun ArtistScreen(
  state: ArtistDetailState,
  currentVideoId: String?,
  onBack: () -> Unit,
  onRetry: (browseId: String?, name: String) -> Unit,
  onPlayAll: (List<Track>) -> Unit,
  onShufflePlay: (List<Track>) -> Unit,
  onTrackClick: (Track, List<Track>) -> Unit,
  onCardClick: (Card) -> Unit,
) {
  BackHandler { onBack() }

  val titleFallback = when (state) {
    is ArtistDetailState.Loading -> state.name
    is ArtistDetailState.Success -> state.page.name
    is ArtistDetailState.Error -> state.name
    ArtistDetailState.Closed -> ""
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .testTag("artist_screen"),
    contentPadding = PaddingValues(bottom = 32.dp),
    verticalArrangement = Arrangement.spacedBy(18.dp),
  ) {
    when (state) {
      is ArtistDetailState.Loading -> {
        item(key = "artist_loading_header") {
          ArtistTopRow(title = titleFallback, onBack = onBack)
        }
        item(key = "artist_loading_body") {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 84.dp),
            contentAlignment = Alignment.Center,
          ) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
              Text(
                text = "Memuat katalog $titleFallback…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }

      is ArtistDetailState.Error -> {
        item(key = "artist_error_header") {
          ArtistTopRow(title = state.name, onBack = onBack)
        }
        item(key = "artist_error_card") {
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
                text = "Gagal membuka halaman artis",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                text = state.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Button(
                onClick = { onRetry(state.browseId, state.name) },
                modifier = Modifier.testTag("artist_retry_button"),
              ) {
                Text("Coba lagi")
              }
            }
          }
        }
      }

      is ArtistDetailState.Success -> {
        val page = state.page
        item(key = "artist_hero") {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .height(280.dp),
          ) {
            if (!page.thumbnailUrl.isNullOrBlank()) {
              AsyncImage(
                model = page.thumbnailUrl,
                contentDescription = page.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
              )
            } else {
              Box(
                modifier = Modifier
                  .fillMaxSize()
                  .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  imageVector = Icons.Filled.GraphicEq,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                  modifier = Modifier.size(64.dp),
                )
              }
            }
            // Atmospheric obsidian fade at top and bottom.
            Box(
              modifier = Modifier
                .fillMaxSize()
                .background(
                  Brush.verticalGradient(
                    listOf(
                      MaterialTheme.colorScheme.background.copy(alpha = 0.5f),
                      MaterialTheme.colorScheme.background.copy(alpha = 0.15f),
                      MaterialTheme.colorScheme.background.copy(alpha = 0.92f),
                      MaterialTheme.colorScheme.background,
                    ),
                  ),
                ),
            )

            Surface(
              color = MaterialTheme.colorScheme.background.copy(alpha = 0.65f),
              shape = CircleShape,
              modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp),
            ) {
              IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("artist_back_button"),
              ) {
                Icon(
                  imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                  contentDescription = "Kembali",
                )
              }
            }

            Column(
              modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Text(
                text = "ARTIS",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = page.name,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
              page.subscribers?.takeIf { it.isNotBlank() }?.let { subs ->
                Text(
                  text = subs,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        }

        item(key = "artist_actions") {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Button(
              onClick = { onPlayAll(page.topSongs) },
              enabled = page.topSongs.isNotEmpty(),
              colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
              ),
              modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("artist_play_button"),
            ) {
              Icon(Icons.Filled.PlayArrow, contentDescription = null)
              Spacer(Modifier.width(6.dp))
              Text("Putar", fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
              onClick = { onShufflePlay(page.topSongs) },
              enabled = page.topSongs.isNotEmpty(),
              modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("artist_shuffle_button"),
            ) {
              Icon(Icons.Filled.Shuffle, contentDescription = null)
              Spacer(Modifier.width(6.dp))
              Text("Acak", fontWeight = FontWeight.SemiBold)
            }
          }
        }

        if (page.topSongs.isNotEmpty()) {
          item(key = "artist_top_songs_header") {
            Text(
              text = "Lagu Teratas",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
              modifier = Modifier.padding(horizontal = 16.dp),
            )
          }
          itemsIndexed(
            items = page.topSongs,
            key = { index, t -> "artist_top_${index}_${t.videoId}" },
          ) { index, track ->
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "${index + 1}",
                style = MaterialTheme.typography.labelMedium,
                color = if (track.videoId == currentVideoId) {
                  MaterialTheme.colorScheme.primary
                } else {
                  MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier
                  .width(26.dp)
                  .padding(start = 6.dp),
              )
              TrackRow(
                track = track,
                isCurrent = track.videoId == currentVideoId,
                onClick = { onTrackClick(track, page.topSongs) },
                modifier = Modifier.weight(1f),
              )
            }
          }
        }

        if (page.albums.isNotEmpty()) {
          item(key = "artist_albums") {
            ArtistCardShelf(
              title = "Album",
              icon = Icons.Filled.Album,
              cards = page.albums,
              onCardClick = onCardClick,
            )
          }
        }

        if (page.singles.isNotEmpty()) {
          item(key = "artist_singles") {
            ArtistCardShelf(
              title = "Single & EP",
              icon = Icons.Filled.Album,
              cards = page.singles,
              onCardClick = onCardClick,
            )
          }
        }

        if (page.similarArtists.isNotEmpty()) {
          item(key = "artist_similar") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
              Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(
                  imageVector = Icons.Filled.Group,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(20.dp),
                )
                Text(
                  text = "Artis Serupa",
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                )
              }
              LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                items(
                  items = page.similarArtists,
                  key = { a -> "sim_${a.title}_${a.hashCode()}" },
                ) { card ->
                  Column(
                    modifier = Modifier
                      .width(104.dp)
                      .clip(RoundedCornerShape(14.dp))
                      .clickable { onCardClick(card) }
                      .padding(4.dp)
                      .testTag("similar_artist_${card.title}"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                  ) {
                    ArtworkBox(
                      url = card.thumbnailUrl,
                      contentDescription = card.title,
                      modifier = Modifier
                        .size(88.dp)
                        .clip(CircleShape),
                      cornerRadiusDp = 44,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                      text = card.title,
                      style = MaterialTheme.typography.bodySmall,
                      fontWeight = FontWeight.SemiBold,
                      maxLines = 2,
                      textAlign = TextAlign.Center,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                }
              }
            }
          }
        }

        if (!page.description.isNullOrBlank()) {
          item(key = "artist_bio") {
            var expanded by remember { mutableStateOf(false) }
            Card(
              shape = RoundedCornerShape(18.dp),
              colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clickable { expanded = !expanded },
            ) {
              Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Text(
                  text = "Tentang ${page.name}",
                  style = MaterialTheme.typography.titleSmall,
                  fontWeight = FontWeight.Bold,
                )
                Text(
                  text = page.description!!,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = if (expanded) 20 else 4,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }
      }

      ArtistDetailState.Closed -> Unit
    }
  }
}

@Composable
private fun ArtistTopRow(
  title: String,
  onBack: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 8.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    IconButton(
      onClick = onBack,
      modifier = Modifier.testTag("artist_back_button"),
    ) {
      Icon(
        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
        contentDescription = "Kembali",
      )
    }
    Text(
      text = title,
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun ArtistCardShelf(
  title: String,
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  cards: List<Card>,
  onCardClick: (Card) -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(
      modifier = Modifier.padding(horizontal = 16.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(20.dp),
      )
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
      )
    }
    LazyRow(
      contentPadding = PaddingValues(horizontal = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      items(
        items = cards,
        key = { c -> "${title}_${c.title}_${c.hashCode()}" },
      ) { card ->
        ShelfCardItem(
          card = card,
          isCurrent = false,
          onClick = { onCardClick(card) },
        )
      }
    }
  }
}
