package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.ui.SearchUiState
import uniffi.ytm_core.Track

private val SUGGESTIONS = listOf("Tulus", "NIKI", "Lo-fi beats", "Daft Punk", "Hindia")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
  query: String,
  searchState: SearchUiState,
  currentVideoId: String?,
  onQueryChange: (String) -> Unit,
  onSubmitSearch: (String) -> Unit,
  onTrackClick: (Track, List<Track>) -> Unit,
  onArtistClick: (artistId: String?, artistName: String) -> Unit,
) {
  val keyboardController = LocalSoftwareKeyboardController.current
  val triggerSearch: (String) -> Unit = { q ->
    keyboardController?.hide()
    onSubmitSearch(q)
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Spacer(Modifier.height(4.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
          .weight(1f)
          .testTag("search_input"),
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        leadingIcon = {
          Icon(imageVector = Icons.Filled.Search, contentDescription = null)
        },
        trailingIcon = {
          if (query.isNotEmpty()) {
            IconButton(
              onClick = {
                onQueryChange("")
                onSubmitSearch("")
              },
              modifier = Modifier.testTag("search_clear_button"),
            ) {
              Icon(imageVector = Icons.Filled.Clear, contentDescription = "Hapus")
            }
          }
        },
        placeholder = { Text("Cari lagu atau tempel tautan (YouTube Music, Spotify, Deezer, dll.)") },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { triggerSearch(query) }),
      )
      IconButton(
        onClick = { triggerSearch(query) },
        modifier = Modifier.testTag("search_submit_button"),
      ) {
        Icon(
          imageVector = Icons.Filled.Search,
          contentDescription = "Cari",
          tint = MaterialTheme.colorScheme.primary,
        )
      }
    }

    when (searchState) {
      is SearchUiState.Idle -> {
        Column(
          modifier = Modifier.padding(top = 8.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text(
            text = "Coba cari cepat",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            SUGGESTIONS.forEach { term ->
              AssistChip(
                onClick = {
                  onQueryChange(term)
                  triggerSearch(term)
                },
                label = { Text(term) },
                modifier = Modifier.testTag("search_chip_${term.lowercase().replace(' ', '_')}"),
              )
            }
          }
        }
      }

      is SearchUiState.Loading -> {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(top = 36.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          CircularProgressIndicator(
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(32.dp),
          )
          Text(
            text = "Mencari \"${searchState.query}\"…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      is SearchUiState.Error -> {
        Card(
          shape = RoundedCornerShape(18.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text(
              text = searchState.message,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.error,
            )
            Button(
              onClick = { triggerSearch(searchState.query) },
              modifier = Modifier.testTag("search_retry_button"),
            ) {
              Text("Coba Lagi")
            }
          }
        }
      }

      is SearchUiState.Success -> {
        if (searchState.tracks.isEmpty()) {
          Text(
            text = "Tidak ada hasil untuk \"${searchState.query}\".",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp),
          )
        } else {
          LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            items(searchState.tracks, key = { it.videoId }) { track ->
              TrackRow(
                track = track,
                isCurrent = track.videoId == currentVideoId,
                onClick = { onTrackClick(track, searchState.tracks) },
                onArtistClick = onArtistClick,
              )
            }
          }
        }
      }
    }
  }
}
