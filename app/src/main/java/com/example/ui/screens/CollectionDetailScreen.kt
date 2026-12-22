package com.example.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.CollectionDetailState
import uniffi.ytm_core.CollectionDetail
import uniffi.ytm_core.CollectionKind
import uniffi.ytm_core.Track

@Composable
fun CollectionDetailScreen(
  state: CollectionDetailState,
  currentVideoId: String?,
  onBack: () -> Unit,
  onRetry: (browseId: String, title: String) -> Unit,
  onPlayAll: (List<Track>) -> Unit,
  onShufflePlay: (List<Track>) -> Unit,
  onDownloadPlaylist: (CollectionDetail) -> Unit,
  onExportPlaylist: (CollectionDetail, Boolean) -> Unit,
  onDeletePlaylist: (CollectionDetail) -> Unit = {},
  onEditPlaylist: (CollectionDetail, String, String) -> Unit = { _, _, _ -> },
  onRemoveTrack: (CollectionDetail, Track) -> Unit = { _, _ -> },
  onTrackClick: (Track, List<Track>) -> Unit,
  onArtistClick: (artistId: String?, artistName: String) -> Unit,
) {
  BackHandler { onBack() }

  val headerTitle = when (state) {
    is CollectionDetailState.Loading -> state.title
    is CollectionDetailState.Success -> state.detail.title
    is CollectionDetailState.Error -> state.title
    CollectionDetailState.Closed -> ""
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .testTag("collection_detail_screen"),
    contentPadding = PaddingValues(bottom = 32.dp),
  ) {
    item(key = "collection_topbar") {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(
          onClick = onBack,
          modifier = Modifier.testTag("collection_back_button"),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = "Kembali",
          )
        }
        Text(
          text = headerTitle,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
      }
    }

    when (state) {
      is CollectionDetailState.Loading -> {
        item(key = "collection_loading") {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 72.dp),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
          }
        }
      }

      is CollectionDetailState.Error -> {
        item(key = "collection_error") {
          Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 12.dp),
          ) {
            Column(
              modifier = Modifier.padding(20.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Text(
                text = "Gagal membuka koleksi",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                text = state.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Button(onClick = { onRetry(state.browseId, state.title) }) {
                Text("Coba lagi")
              }
            }
          }
        }
      }

      is CollectionDetailState.Success -> {
        val detail = state.detail
        val kindLabel = when (detail.kind) {
          CollectionKind.PLAYLIST -> "Playlist"
          CollectionKind.ALBUM -> "Album"
          CollectionKind.ARTIST -> "Artis"
        }

        item(key = "collection_hero") {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .background(
                Brush.verticalGradient(
                  listOf(
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                    MaterialTheme.colorScheme.background,
                  ),
                ),
              )
              .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            ArtworkBox(
              url = detail.thumbnailUrl,
              contentDescription = detail.title,
              modifier = Modifier.size(188.dp),
              cornerRadiusDp = if (detail.kind == CollectionKind.ARTIST) 94 else 18,
            )
            Spacer(Modifier.height(16.dp))
            Text(
              text = kindLabel.uppercase(),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
              fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
              text = detail.title,
              style = MaterialTheme.typography.headlineSmall,
              fontWeight = FontWeight.Bold,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
            val meta = buildList {
              if (detail.subtitle.isNotBlank()) add(detail.subtitle)
              if (detail.tracks.isNotEmpty()) add("${detail.tracks.size} lagu")
            }.joinToString(" · ")
            if (meta.isNotBlank()) {
              Spacer(Modifier.height(4.dp))
              Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
            }
            if (!detail.description.isNullOrBlank()) {
              Spacer(Modifier.height(6.dp))
              Text(
                text = detail.description!!,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
              )
            }
            Spacer(Modifier.height(18.dp))
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Button(
                onClick = { onPlayAll(detail.tracks) },
                enabled = detail.tracks.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(
                  containerColor = MaterialTheme.colorScheme.primary,
                  contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier
                  .weight(1f)
                  .height(48.dp)
                  .testTag("collection_play_all_button"),
              ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Putar Semua", fontWeight = FontWeight.SemiBold)
              }
              OutlinedButton(
                onClick = { onShufflePlay(detail.tracks) },
                enabled = detail.tracks.isNotEmpty(),
                modifier = Modifier
                  .weight(1f)
                  .height(48.dp)
                  .testTag("collection_shuffle_button"),
              ) {
                Icon(Icons.Filled.Shuffle, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Shuffle", fontWeight = FontWeight.SemiBold)
              }
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
              onClick = { onDownloadPlaylist(detail) },
              enabled = detail.tracks.isNotEmpty(),
              modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .testTag("collection_download_button"),
            ) {
              Icon(Icons.Filled.DownloadForOffline, contentDescription = null)
              Spacer(Modifier.width(6.dp))
              Text("Unduh untuk Offline", fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.height(8.dp))
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              OutlinedButton(
                onClick = { onExportPlaylist(detail, true) },
                enabled = detail.tracks.isNotEmpty(),
                modifier = Modifier
                  .weight(1f)
                  .height(40.dp)
                  .testTag("collection_export_csv_button"),
              ) {
                Text("Ekspor CSV", style = MaterialTheme.typography.labelMedium)
              }
              OutlinedButton(
                onClick = { onExportPlaylist(detail, false) },
                enabled = detail.tracks.isNotEmpty(),
                modifier = Modifier
                  .weight(1f)
                  .height(40.dp)
                  .testTag("collection_export_json_button"),
              ) {
                Text("Ekspor JSON", style = MaterialTheme.typography.labelMedium)
              }
            }
            if (detail.kind == CollectionKind.PLAYLIST && detail.id.startsWith("VL")) {
              val owned = true
              var showEdit by remember(detail.id) { mutableStateOf(false) }
              var editTitle by remember(detail.id, detail.title) { mutableStateOf(detail.title) }
              var editDesc by remember(detail.id, detail.description) { mutableStateOf(detail.description ?: "") }
              Spacer(Modifier.height(8.dp))
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                OutlinedButton(
                  onClick = { showEdit = true },
                  modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .testTag("collection_edit_playlist_button"),
                ) {
                  Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Edit Playlist", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                  onClick = { onDeletePlaylist(detail) },
                  modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .testTag("collection_delete_playlist_button"),
                ) {
                  Text("Hapus Playlist", style = MaterialTheme.typography.labelMedium)
                }
              }
              if (showEdit) {
                AlertDialog(
                  onDismissRequest = { showEdit = false },
                  title = { Text("Edit Playlist") },
                  text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                      OutlinedTextField(
                        value = editTitle,
                        onValueChange = { editTitle = it },
                        label = { Text("Nama playlist") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("edit_playlist_title_field"),
                      )
                      OutlinedTextField(
                        value = editDesc,
                        onValueChange = { editDesc = it },
                        label = { Text("Deskripsi") },
                        modifier = Modifier.fillMaxWidth().testTag("edit_playlist_desc_field"),
                      )
                    }
                  },
                  confirmButton = {
                    TextButton(
                      onClick = {
                        onEditPlaylist(detail, editTitle, editDesc)
                        showEdit = false
                      },
                      enabled = editTitle.isNotBlank(),
                      modifier = Modifier.testTag("edit_playlist_save_button"),
                    ) { Text("Simpan") }
                  },
                  dismissButton = {
                    TextButton(onClick = { showEdit = false }) { Text("Batal") }
                  },
                )
              }
              if (owned) Unit
            }
          }
        }

        if (detail.tracks.isEmpty()) {
          item(key = "collection_empty_tracks") {
            Text(
              text = "Tidak ada lagu yang dapat ditampilkan pada koleksi ini.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            )
          }
        } else {
          itemsIndexed(
            items = detail.tracks,
            key = { index, t -> "col_${index}_${t.videoId}" },
          ) { index, track ->
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 2.dp),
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
                  .width(28.dp)
                  .padding(start = 6.dp),
              )
              TrackRow(
                track = track,
                isCurrent = track.videoId == currentVideoId,
                onClick = { onTrackClick(track, detail.tracks) },
                onArtistClick = onArtistClick,
                modifier = Modifier.weight(1f),
              )
              if (detail.kind == CollectionKind.PLAYLIST && detail.id.startsWith("VL")) {
                IconButton(
                  onClick = { onRemoveTrack(detail, track) },
                  modifier = Modifier.testTag("collection_remove_track_${track.videoId}"),
                ) {
                  Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = "Hapus lagu dari playlist",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                  )
                }
              }
            }
          }
        }
      }

      CollectionDetailState.Closed -> Unit
    }
  }
}
