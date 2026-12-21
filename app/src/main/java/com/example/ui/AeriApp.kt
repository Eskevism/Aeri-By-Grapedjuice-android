package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.auth.GoogleSignInWebView
import com.example.core.CoreState

private enum class AeriTab(
  val label: String,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
  val testTag: String,
) {
  Home("Beranda", Icons.Filled.Home, Icons.Outlined.Home, "nav_home"),
  Explore("Jelajah", Icons.Filled.Explore, Icons.Outlined.Explore, "nav_explore"),
  Search("Cari", Icons.Filled.Search, Icons.Outlined.Search, "nav_search"),
  Library("Koleksi", Icons.Filled.LibraryMusic, Icons.Outlined.LibraryMusic, "nav_library"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AeriApp(viewModel: AeriViewModel) {
  val coreState by viewModel.coreState.collectAsStateWithLifecycle()
  val lastNotice by viewModel.lastNotice.collectAsStateWithLifecycle()
  val hasSavedSession by viewModel.hasSavedSession.collectAsStateWithLifecycle()
  val playerState by viewModel.playerState.collectAsStateWithLifecycle()

  var selectedTab by remember { mutableStateOf(AeriTab.Home) }
  var showLoginWebView by remember { mutableStateOf(false) }
  var searchQuery by remember { mutableStateOf("") }
  val snackbarHostState = remember { SnackbarHostState() }

  LaunchedEffect(lastNotice) {
    val msg = lastNotice ?: return@LaunchedEffect
    snackbarHostState.showSnackbar(msg)
    viewModel.clearNotice()
  }

  if (showLoginWebView) {
    BackHandler { showLoginWebView = false }
    Scaffold(
      topBar = {
        TopAppBar(
          title = { Text("Masuk Google / YouTube Music") },
          navigationIcon = {
            IconButton(
              onClick = { showLoginWebView = false },
              modifier = Modifier.testTag("login_back_button"),
            ) {
              Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Kembali",
              )
            }
          },
          colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
          ),
        )
      },
      contentWindowInsets = WindowInsets.statusBars,
    ) { innerPadding ->
      GoogleSignInWebView(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding)
          .windowInsetsPadding(WindowInsets.navigationBars),
        onCookieCaptured = { cookie ->
          viewModel.onCookieCaptured(cookie)
          showLoginWebView = false
        },
      )
    }
    return
  }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbarHostState) },
    topBar = {
      TopAppBar(
        title = {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
              modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(
                  Brush.linearGradient(
                    listOf(
                      MaterialTheme.colorScheme.primary,
                      MaterialTheme.colorScheme.tertiary,
                    ),
                  ),
                ),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = Icons.Filled.GraphicEq,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(16.dp),
              )
            }
            Spacer(Modifier.width(10.dp))
            Text(
              text = "Aeri",
              style = MaterialTheme.typography.titleLarge,
              fontWeight = FontWeight.Bold,
            )
          }
        },
        actions = {
          IconButton(
            onClick = { showLoginWebView = true },
            modifier = Modifier.testTag("account_button"),
          ) {
            Icon(
              imageVector = Icons.Filled.Person,
              contentDescription = if (hasSavedSession) "Akun Google terhubung" else "Masuk Google",
              tint = if (hasSavedSession) {
                MaterialTheme.colorScheme.primary
              } else {
                MaterialTheme.colorScheme.onSurfaceVariant
              },
            )
          }
        },
        colors = TopAppBarDefaults.topAppBarColors(
          containerColor = MaterialTheme.colorScheme.background,
        ),
      )
    },
    bottomBar = {
      Column(modifier = Modifier.background(MaterialTheme.colorScheme.surface)) {
        MiniPlayerBar(
          state = playerState,
          onTogglePlay = { viewModel.togglePlayPause() },
        )
        NavigationBar(
          containerColor = MaterialTheme.colorScheme.surface,
          windowInsets = WindowInsets.navigationBars,
        ) {
          AeriTab.entries.forEach { tab ->
            val selected = tab == selectedTab
            NavigationBarItem(
              selected = selected,
              onClick = { selectedTab = tab },
              modifier = Modifier.testTag(tab.testTag),
              icon = {
                Icon(
                  imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                  contentDescription = tab.label,
                )
              },
              label = { Text(tab.label) },
            )
          }
        }
      }
    },
    containerColor = MaterialTheme.colorScheme.background,
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
      contentAlignment = Alignment.TopCenter,
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .widthIn(max = 600.dp),
      ) {
        when (selectedTab) {
          AeriTab.Home -> HomeTabContent(
            coreState = coreState,
            hasSavedSession = hasSavedSession,
            onSignInClick = { showLoginWebView = true },
            onLogoutClick = { viewModel.logout() },
            onWarmSolverClick = { viewModel.warmSolver() },
          )
          AeriTab.Explore -> PlaceholderTabContent(
            icon = Icons.Filled.Explore,
            title = "Jelajah",
            subtitle = "Mood, tangga lagu, dan rilis baru akan dimuat setelah modul innertube.rs & ytmapi.rs selesai di-port ke ytm-core.",
          )
          AeriTab.Search -> SearchTabContent(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
          )
          AeriTab.Library -> LibraryTabContent(
            hasSavedSession = hasSavedSession,
            onSignInClick = { showLoginWebView = true },
            onLogoutClick = { viewModel.logout() },
          )
        }
      }
    }
  }
}

@Composable
private fun HomeTabContent(
  coreState: CoreState,
  hasSavedSession: Boolean,
  onSignInClick: () -> Unit,
  onLogoutClick: () -> Unit,
  onWarmSolverClick: () -> Unit,
) {
  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    item { Spacer(Modifier.height(4.dp)) }

    item {
      Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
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
            .padding(20.dp),
        ) {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
              text = "Aeri · MVP Fase 1",
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.primary,
            )
            Text(
              text = "Siap memutar musik & video dari ytm-core",
              style = MaterialTheme.typography.headlineSmall,
              fontWeight = FontWeight.Bold,
            )
            Text(
              text = when (coreState) {
                is CoreState.Initializing -> "Menginisialisasi core Rust…"
                is CoreState.Ready ->
                  "ytm-core v${coreState.status.version} aktif · ${coreState.status.uiLanguage} · TZ ${coreState.status.tzName}"
                is CoreState.NativeMissing -> coreState.message
                is CoreState.Error -> "Core error: ${coreState.message}"
              },
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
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
                Text("Warm Solver")
              }
            }
          }
        }
      }
    }

    item {
      StatusRowCard(
        title = "Status Native & Audio",
        items = listOf(
          "ABI Target CI" to "arm64-v8a (aarch64-linux-android)",
          "Engine JS" to "QuickJS (rquickjs) + yt.solver 0.8.0",
          "Media Engine" to "Media3 ExoPlayer + HLS + OkHttp",
          "Sesi Google" to if (hasSavedSession) "Tersimpan di Keystore" else "Mode Tamu",
          "Lisensi" to "GPL-3.0-only (fork ytm-rs v0.5.0)",
        ),
      )
    }

    item {
      PlaceholderTabContent(
        icon = Icons.Filled.GraphicEq,
        title = "Rak Beranda",
        subtitle = "Skeleton UniFFI, Keystore, WebView Login, dan Media3 Service sudah terpasang. Langkah berikutnya: porting innertube.rs, webmusic.rs, dan ytmapi.rs.",
      )
    }

    item { Spacer(Modifier.height(16.dp)) }
  }
}

@Composable
private fun SearchTabContent(
  query: String,
  onQueryChange: (String) -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Spacer(Modifier.height(4.dp))
    OutlinedTextField(
      value = query,
      onValueChange = onQueryChange,
      modifier = Modifier
        .fillMaxWidth()
        .testTag("search_input"),
      singleLine = true,
      shape = RoundedCornerShape(16.dp),
      leadingIcon = {
        Icon(imageVector = Icons.Filled.Search, contentDescription = null)
      },
      placeholder = { Text("Cari lagu, artis, atau tempel tautan YouTube Music") },
    )
    PlaceholderTabContent(
      icon = Icons.Filled.Search,
      title = if (query.isBlank()) "Cari atau tempel tautan" else "Siap mencari \"$query\"",
      subtitle = "Parser tautan YouTube Music (link.rs) sudah ada di ytm-core; hasil pencarian akan aktif setelah ytmapi.rs di-port.",
    )
  }
}

@Composable
private fun LibraryTabContent(
  hasSavedSession: Boolean,
  onSignInClick: () -> Unit,
  onLogoutClick: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Spacer(Modifier.height(4.dp))
    Card(
      shape = RoundedCornerShape(20.dp),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(
        modifier = Modifier.padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          text = if (hasSavedSession) "Akun Google Terhubung" else "Mode Tamu",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        Text(
          text = if (hasSavedSession) {
            "Cookie sesi disimpan terenkripsi di Android Keystore (AES-GCM)."
          } else {
            "Masuk untuk menyinkronkan playlist, lagu disukai, dan akses audio HQ Premium."
          },
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
          onClick = if (hasSavedSession) onLogoutClick else onSignInClick,
          modifier = Modifier.testTag("library_auth_button"),
        ) {
          Text(if (hasSavedSession) "Keluar" else "Masuk dengan Google")
        }
      }
    }
    PlaceholderTabContent(
      icon = Icons.Filled.LibraryMusic,
      title = "Playlist & Koleksi",
      subtitle = "Daftar playlist dan lagu tersimpan akan muncul di sini setelah koneksi ytmapi.rs aktif.",
    )
  }
}

@Composable
private fun StatusRowCard(
  title: String,
  items: List<Pair<String, String>>,
) {
  Card(
    shape = RoundedCornerShape(20.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
      items.forEach { (label, value) ->
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
          )
        }
      }
    }
  }
}

@Composable
private fun PlaceholderTabContent(
  icon: ImageVector,
  title: String,
  subtitle: String,
) {
  Card(
    shape = RoundedCornerShape(20.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    modifier = Modifier.fillMaxWidth(),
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
          .clip(CircleShape)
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

@Composable
private fun MiniPlayerBar(
  state: PlayerUiState,
  onTogglePlay: () -> Unit,
) {
  Surface(
    color = MaterialTheme.colorScheme.surfaceVariant,
    tonalElevation = 4.dp,
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 6.dp)
      .clip(RoundedCornerShape(16.dp)),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier = Modifier
          .size(40.dp)
          .clip(RoundedCornerShape(10.dp))
          .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Filled.GraphicEq,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(22.dp),
        )
      }
      Spacer(Modifier.width(12.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = state.title,
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = state.subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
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
  }
}
