package com.example.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.CoreState
import com.example.ui.HomeUiState
import uniffi.ytm_core.Card
import uniffi.ytm_core.Track

@Composable
fun HomeScreen(
  coreState: CoreState,
  homeState: HomeUiState,
  currentVideoId: String?,
  hasSavedSession: Boolean,
  onSignInClick: () -> Unit,
  onLogoutClick: () -> Unit,
  onWarmSolverClick: () -> Unit,
  onRetryHome: () -> Unit,
  onTrackClick: (Track, List<Track>) -> Unit,
  onCardClick: (Card) -> Unit,
  onArtistClick: (artistId: String?, artistName: String) -> Unit,
) {
  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(18.dp),
  ) {
    item {
      Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp),
      ) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .background(
              Brush.linearGradient(
                listOf(
                  MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                  MaterialTheme.colorScheme.surface,
                ),
              ),
            )
            .padding(18.dp),
        ) {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = if (hasSavedSession) "Akun Google Aktif" else "Mode Tamu · Aeri",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
              )
              if (coreState is CoreState.Ready) {
                IconButton(
                  onClick = onRetryHome,
                  modifier = Modifier.testTag("home_refresh_button"),
                ) {
                  Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "Muat ulang Beranda",
                  )
                }
              }
            }
            Text(
              text = when (coreState) {
                is CoreState.Initializing -> "Menyiapkan core Rust…"
                is CoreState.Ready ->
                  "ytm-core v${coreState.status.version} · ${if (coreState.status.visionosHlsSticky) "HLS" else "VISIONOS"} · ${coreState.status.tzName}"
                is CoreState.NativeMissing -> coreState.message
                is CoreState.Error -> "Core error: ${coreState.message}"
              },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              Button(
                onClick = if (hasSavedSession) onLogoutClick else onSignInClick,
                modifier = Modifier.testTag("home_auth_button"),
                colors = ButtonDefaults.buttonColors(
                  containerColor = MaterialTheme.colorScheme.primary,
                ),
              ) {
                Text(if (hasSavedSession) "Keluar Akun" else "Masuk Google")
              }
              OutlinedButton(
                onClick = onWarmSolverClick,
                modifier = Modifier.testTag("warm_solver_button"),
              ) {
                Icon(
                  imageVector = Icons.Filled.Memory,
                  contentDescription = null,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("Solver")
              }
            }
          }
        }
      }
    }

    when (homeState) {
      is HomeUiState.Idle -> {
        if (coreState is CoreState.Ready) {
          item {
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .padding(32.dp),
              contentAlignment = Alignment.Center,
            ) {
              Button(onClick = onRetryHome, modifier = Modifier.testTag("home_load_button")) {
                Text("Muat Beranda")
              }
            }
          }
        }
      }

      is HomeUiState.Loading -> {
        item {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Text(
              text = "Memuat Beranda dari YouTube Music…",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      is HomeUiState.Error -> {
        item {
          Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp),
          ) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(
                imageVector = Icons.Filled.CloudOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(32.dp),
              )
              Text(
                text = homeState.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Button(
                onClick = onRetryHome,
                modifier = Modifier.testTag("home_retry_button"),
              ) {
                Text("Coba Lagi")
              }
            }
          }
        }
      }

      is HomeUiState.Success -> {
        if (homeState.shelves.isEmpty()) {
          item {
            Text(
              text = "Beranda masih kosong. Coba tarik ulang atau cari lagu di tab Cari.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
          }
        } else {
          items(homeState.shelves, key = { "${it.title}_${it.kind}_${it.cards.size}_${it.tracks.size}" }) { shelf ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Text(
                text = shelf.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp),
              )
              if (shelf.tracks.isNotEmpty()) {
                Column(
                  modifier = Modifier.padding(horizontal = 8.dp),
                  verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                  shelf.tracks.take(8).forEach { track ->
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
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  items(shelf.cards) { card ->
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

    item { Spacer(Modifier.height(8.dp)) }
  }
}
