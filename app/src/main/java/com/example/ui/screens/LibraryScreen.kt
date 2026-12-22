package com.example.ui.screens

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.CoreState
import com.example.ui.LibraryUiState
import uniffi.ytm_core.Card
import uniffi.ytm_core.FileTags
import uniffi.ytm_core.CollectionDetail
import uniffi.ytm_core.HistoryEntry
import uniffi.ytm_core.LinkTarget
import uniffi.ytm_core.OfflineTrack
import uniffi.ytm_core.Track

@Composable
fun LibraryScreen(
  coreState: CoreState,
  libraryState: LibraryUiState,
  hasSavedSession: Boolean,
  currentVideoId: String?,
  history: List<HistoryEntry>,
  offlinePlaylists: List<CollectionDetail>,
  offlineTracks: List<OfflineTrack>,
  downloadingIds: Set<String>,
  onSignInClick: () -> Unit,
  onLogoutClick: () -> Unit,
  onRefresh: () -> Unit,
  onCardClick: (Card) -> Unit,
  onLikedSongsClick: () -> Unit,
  onHistoryEntryClick: (HistoryEntry) -> Unit,
  onRemoveHistoryEntry: (String) -> Unit,
  onClearHistory: () -> Unit,
  onOfflinePlaylistClick: (CollectionDetail) -> Unit,
  onRemoveOfflinePlaylist: (String) -> Unit,
  onOfflineTrackClick: (OfflineTrack) -> Unit,
  onRemoveOfflineTrack: (String) -> Unit,
  onClearOfflineTracks: () -> Unit,
  onEditOfflineTrack: (OfflineTrack) -> Unit = {},
  onSaveOfflineTags: (OfflineTrack, FileTags) -> Unit = { _, _ -> },
) {
  var tagTarget by remember { mutableStateOf<OfflineTrack?>(null) }
  var tagTitle by remember { mutableStateOf("") }
  var tagArtist by remember { mutableStateOf("") }
  var tagAlbum by remember { mutableStateOf("") }
  var tagGenre by remember { mutableStateOf("") }
  var tagYear by remember { mutableStateOf("") }
  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .testTag("library_list"),
    contentPadding = PaddingValues(bottom = 28.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    item(key = "library_header") {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Koleksi",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
          )
          Text(
            text = "Playlist, lagu disukai, album, dan artis tersimpan",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (hasSavedSession) {
          IconButton(
            onClick = onRefresh,
            modifier = Modifier.testTag("library_refresh_button"),
          ) {
            Icon(
              imageVector = Icons.Filled.Refresh,
              contentDescription = "Muat ulang Koleksi",
            )
          }
        }
      }
    }

    item(key = "library_auth_card") {
      Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Box(
            modifier = Modifier
              .size(44.dp)
              .clip(CircleShape)
              .background(
                if (hasSavedSession) {
                  MaterialTheme.colorScheme.primaryContainer
                } else {
                  MaterialTheme.colorScheme.surfaceVariant
                },
              ),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.Filled.Person,
              contentDescription = null,
              tint = if (hasSavedSession) {
                MaterialTheme.colorScheme.primary
              } else {
                MaterialTheme.colorScheme.onSurfaceVariant
              },
            )
          }
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = if (hasSavedSession) "Akun Google terhubung" else "Belum masuk akun",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = if (hasSavedSession) {
                "Playlist dan koleksi disinkronkan dari akun Anda."
              } else {
                "Masuk untuk melihat playlist, lagu disukai, dan album."
              },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          if (hasSavedSession) {
            OutlinedButton(
              onClick = onLogoutClick,
              modifier = Modifier.testTag("library_auth_button"),
            ) {
              Text("Keluar")
            }
          } else {
            Button(
              onClick = onSignInClick,
              modifier = Modifier.testTag("library_auth_button"),
            ) {
              Text("Masuk")
            }
          }
        }
      }
    }

    if (offlineTracks.isNotEmpty()) {
      item(key = "offline_tracks_header") {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(end = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          SectionTitle(
            icon = Icons.Filled.DownloadForOffline,
            title = "Lagu Offline (${offlineTracks.size})",
          )
          TextButton(
            onClick = onClearOfflineTracks,
            modifier = Modifier.testTag("offline_tracks_clear_button"),
          ) {
            Text("Hapus semua")
          }
        }
      }
      items(offlineTracks, key = { "offline_track_${it.track.videoId}" }) { offline ->
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TrackRow(
            track = offline.track,
            isCurrent = offline.track.videoId == currentVideoId,
            onClick = { onOfflineTrackClick(offline) },
            modifier = Modifier.weight(1f),
          )
          if (offline.track.videoId in downloadingIds) {
            CircularProgressIndicator(
              strokeWidth = 2.dp,
              modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
          }
          IconButton(
            onClick = {
              onEditOfflineTrack(offline)
              tagTarget = offline
              val t = offline.track
              tagTitle = t.title
              tagArtist = t.artist
              tagAlbum = t.album ?: ""
              tagGenre = ""
              tagYear = ""
            },
            modifier = Modifier.testTag("offline_track_edit_${offline.track.videoId}"),
          ) {
            Icon(
              imageVector = Icons.Filled.Edit,
              contentDescription = "Edit tag file",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          IconButton(
            onClick = { onRemoveOfflineTrack(offline.track.videoId) },
            modifier = Modifier.testTag("offline_track_remove_${offline.track.videoId}"),
          ) {
            Icon(
              imageVector = Icons.Filled.Delete,
              contentDescription = "Hapus unduhan",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }

    if (history.isNotEmpty()) {
      item(key = "history_header") {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(end = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          SectionTitle(icon = Icons.Filled.History, title = "Riwayat Pemutaran")
          TextButton(
            onClick = onClearHistory,
            modifier = Modifier.testTag("history_clear_button"),
          ) {
            Text("Hapus semua")
          }
        }
      }
      items(history, key = { "history_${it.videoId}" }) { entry ->
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TrackRow(
            track = historyEntryToTrack(entry),
            isCurrent = entry.videoId == currentVideoId,
            onClick = { onHistoryEntryClick(entry) },
            modifier = Modifier.weight(1f),
          )
          IconButton(
            onClick = { onRemoveHistoryEntry(entry.videoId) },
            modifier = Modifier.testTag("history_remove_${entry.videoId}"),
          ) {
            Icon(
              imageVector = Icons.Filled.Delete,
              contentDescription = "Hapus dari riwayat",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }

    if (offlinePlaylists.isNotEmpty()) {
      item(key = "offline_header") {
        SectionTitle(
          icon = Icons.Filled.DownloadForOffline,
          title = "Playlist Tersimpan (Offline)",
        )
      }
      items(offlinePlaylists, key = { "offline_${it.id}" }) { detail ->
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
              .weight(1f)
              .clip(RoundedCornerShape(14.dp))
              .clickable { onOfflinePlaylistClick(detail) }
              .testTag("offline_playlist_${detail.id}"),
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              ArtworkBox(
                url = detail.thumbnailUrl,
                contentDescription = detail.title,
                modifier = Modifier.size(52.dp),
                cornerRadiusDp = 10,
              )
              Spacer(Modifier.width(12.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = detail.title,
                  style = MaterialTheme.typography.bodyLarge,
                  fontWeight = FontWeight.Medium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = if (detail.subtitle.isNotBlank()) {
                    "${detail.tracks.size} lagu · ${detail.subtitle}"
                  } else {
                    "${detail.tracks.size} lagu"
                  },
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
          IconButton(
            onClick = { onRemoveOfflinePlaylist(detail.id) },
            modifier = Modifier.testTag("offline_remove_${detail.id}"),
          ) {
            Icon(
              imageVector = Icons.Filled.Delete,
              contentDescription = "Hapus playlist tersimpan",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }

    if (!hasSavedSession) {
      item(key = "library_guest_empty") {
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
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Box(
              modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = Icons.Filled.LibraryMusic,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
              )
            }
            Text(
              text = "Koleksi Anda akan muncul di sini",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = "Anda tetap bisa mencari dan memutar lagu gratis dari tab Beranda, Jelajah, dan Cari tanpa masuk.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
      return@LazyColumn
    }

    item(key = "liked_music_card") {
      Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp)
          .clip(RoundedCornerShape(18.dp))
          .clickable(onClick = onLikedSongsClick)
          .testTag("liked_songs_card"),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Box(
            modifier = Modifier
              .size(56.dp)
              .clip(RoundedCornerShape(14.dp))
              .background(
                Brush.linearGradient(
                  listOf(
                    MaterialTheme.colorScheme.primary,
                    MaterialTheme.colorScheme.primaryContainer,
                  ),
                ),
              ),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.Filled.Favorite,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onPrimary,
              modifier = Modifier.size(26.dp),
            )
          }
          Spacer(Modifier.width(14.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "Lagu yang Disukai",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
            )
            Text(
              text = "Daftar putar otomatis dari akun Anda",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    if (coreState !is CoreState.Ready) {
      return@LazyColumn
    }

    when (libraryState) {
      LibraryUiState.Idle, LibraryUiState.Loading -> {
        item(key = "library_loading") {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 36.dp),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
          }
        }
      }

      is LibraryUiState.Error -> {
        item(key = "library_error") {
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
                text = "Gagal memuat Koleksi",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                text = libraryState.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Button(onClick = onRefresh) {
                Text("Coba lagi")
              }
            }
          }
        }
      }

      is LibraryUiState.Success -> {
        val playlists = libraryState.page.playlists.filterNot { card ->
          val target = card.target
          target is LinkTarget.Playlist && (target.playlistId == "LM" || target.playlistId == "VLLM")
        }
        val albums = libraryState.page.albums
        val artists = libraryState.page.artists

        if (playlists.isNotEmpty()) {
          item(key = "playlists_header") {
            SectionTitle(icon = Icons.Filled.QueueMusic, title = "Playlist Anda")
          }
          items(
            items = playlists,
            key = { p -> "pl_${p.title}_${p.hashCode()}" },
          ) { card ->
            CollectionListRow(
              card = card,
              onClick = { onCardClick(card) },
              modifier = Modifier.padding(horizontal = 16.dp),
            )
          }
        }

        if (albums.isNotEmpty()) {
          item(key = "albums_header") {
            SectionTitle(icon = Icons.Filled.Album, title = "Album Tersimpan")
          }
          item(key = "albums_row") {
            LazyRow(
              contentPadding = PaddingValues(horizontal = 12.dp),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              items(
                items = albums,
                key = { a -> "al_${a.title}_${a.hashCode()}" },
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

        if (artists.isNotEmpty()) {
          item(key = "artists_header") {
            SectionTitle(icon = Icons.Filled.Person, title = "Artis Tersimpan")
          }
          item(key = "artists_row") {
            LazyRow(
              contentPadding = PaddingValues(horizontal = 12.dp),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              items(
                items = artists,
                key = { ar -> "ar_${ar.title}_${ar.hashCode()}" },
              ) { card ->
                ArtistCircleCard(
                  card = card,
                  onClick = { onCardClick(card) },
                )
              }
            }
          }
        }

        if (playlists.isEmpty() && albums.isEmpty() && artists.isEmpty()) {
          item(key = "library_empty") {
            Text(
              text = "Belum ada playlist, album, atau artis tersimpan lainnya di akun ini.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(horizontal = 16.dp),
            )
          }
        }
      }
    }
  }

  val target = tagTarget
  if (target != null) {
    AlertDialog(
      onDismissRequest = { tagTarget = null },
      title = { Text("Edit Tag File") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "ID3v2 untuk file audio offline. Kosongkan untuk menghapus.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          OutlinedTextField(value = tagTitle, onValueChange = { tagTitle = it }, label = { Text("Judul") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("tag_title_field"))
          OutlinedTextField(value = tagArtist, onValueChange = { tagArtist = it }, label = { Text("Artis") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("tag_artist_field"))
          OutlinedTextField(value = tagAlbum, onValueChange = { tagAlbum = it }, label = { Text("Album") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("tag_album_field"))
          OutlinedTextField(value = tagGenre, onValueChange = { tagGenre = it }, label = { Text("Genre") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("tag_genre_field"))
          OutlinedTextField(value = tagYear, onValueChange = { tagYear = it }, label = { Text("Tahun") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("tag_year_field"))
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            onSaveOfflineTags(
              target,
              FileTags(
                title = tagTitle.ifBlank { null },
                artist = tagArtist.ifBlank { null },
                album = tagAlbum.ifBlank { null },
                genre = tagGenre.ifBlank { null },
                year = tagYear.ifBlank { null },
              ),
            )
            tagTarget = null
          },
          modifier = Modifier.testTag("tag_save_button"),
        ) { Text("Simpan") }
      },
      dismissButton = {
        TextButton(onClick = { tagTarget = null }) { Text("Batal") }
      },
    )
  }
}

@Composable
private fun SectionTitle(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  title: String,
) {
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
}

@Composable
private fun CollectionListRow(
  card: Card,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    color = MaterialTheme.colorScheme.surface,
    shape = RoundedCornerShape(14.dp),
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .clickable(onClick = onClick)
      .testTag("collection_row_${card.title}"),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      ArtworkBox(
        url = card.thumbnailUrl,
        contentDescription = card.title,
        modifier = Modifier.size(52.dp),
        cornerRadiusDp = 10,
      )
      Spacer(Modifier.width(12.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = card.title,
          style = MaterialTheme.typography.bodyLarge,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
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
      Icon(
        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun ArtistCircleCard(
  card: Card,
  onClick: () -> Unit,
) {
  Column(
    modifier = Modifier
      .width(104.dp)
      .clip(RoundedCornerShape(14.dp))
      .clickable(onClick = onClick)
      .padding(4.dp)
      .testTag("artist_card_${card.title}"),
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
      overflow = TextOverflow.Ellipsis,
    )
  }
}

private fun historyEntryToTrack(entry: HistoryEntry): Track = Track(
  videoId = entry.videoId,
  title = entry.title,
  artist = entry.artist.ifBlank { "YouTube Music" },
  artistId = entry.artistId,
  album = entry.album,
  albumId = null,
  durationSecs = entry.durationSecs,
  thumbnailUrl = entry.thumbnailUrl,
  explicit = false,
  isVideo = false,
)
