package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.auth.GoogleSignInWebView
import com.example.ui.screens.CollectionDetailScreen
import com.example.ui.screens.ExploreScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.MiniPlayerBar
import com.example.ui.screens.NowPlayingSheet
import com.example.ui.screens.QueueSheet
import com.example.ui.screens.SearchScreen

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
  val homeState by viewModel.homeState.collectAsStateWithLifecycle()
  val exploreState by viewModel.exploreState.collectAsStateWithLifecycle()
  val moodState by viewModel.moodState.collectAsStateWithLifecycle()
  val libraryState by viewModel.libraryState.collectAsStateWithLifecycle()
  val collectionState by viewModel.collectionState.collectAsStateWithLifecycle()
  val searchState by viewModel.searchState.collectAsStateWithLifecycle()
  val lyricsState by viewModel.lyricsState.collectAsStateWithLifecycle()
  val lastNotice by viewModel.lastNotice.collectAsStateWithLifecycle()
  val hasSavedSession by viewModel.hasSavedSession.collectAsStateWithLifecycle()
  val playerState by viewModel.playerState.collectAsStateWithLifecycle()

  var selectedTab by remember { mutableStateOf(AeriTab.Home) }
  var showLoginWebView by remember { mutableStateOf(false) }
  var showNowPlaying by remember { mutableStateOf(false) }
  var showQueueSheet by remember { mutableStateOf(false) }
  var searchQuery by remember { mutableStateOf("") }
  val snackbarHostState = remember { SnackbarHostState() }

  LaunchedEffect(lastNotice) {
    val msg = lastNotice ?: return@LaunchedEffect
    snackbarHostState.showSnackbar(msg)
    viewModel.clearNotice()
  }

  LaunchedEffect(selectedTab) {
    when (selectedTab) {
      AeriTab.Explore -> viewModel.loadExplore()
      AeriTab.Library -> if (hasSavedSession) viewModel.loadLibrary()
      else -> Unit
    }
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
      if (collectionState is CollectionDetailState.Closed) {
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
      }
    },
    bottomBar = {
      Column(modifier = Modifier.background(MaterialTheme.colorScheme.surface)) {
        MiniPlayerBar(
          state = playerState,
          onClick = { showNowPlaying = true },
          onTogglePlay = { viewModel.togglePlayPause() },
          onNext = { viewModel.playNext() },
        )
        NavigationBar(
          containerColor = MaterialTheme.colorScheme.surface,
          windowInsets = WindowInsets.navigationBars,
        ) {
          AeriTab.entries.forEach { tab ->
            val selected = tab == selectedTab
            NavigationBarItem(
              selected = selected,
              onClick = {
                if (collectionState !is CollectionDetailState.Closed) {
                  viewModel.closeCollection()
                }
                selectedTab = tab
              },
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
        if (collectionState !is CollectionDetailState.Closed) {
          CollectionDetailScreen(
            state = collectionState,
            currentVideoId = playerState.currentVideoId,
            onBack = { viewModel.closeCollection() },
            onRetry = { id, title -> viewModel.openCollection(id, title) },
            onPlayAll = { tracks -> viewModel.playAll(tracks) },
            onShufflePlay = { tracks -> viewModel.shufflePlay(tracks) },
            onTrackClick = { track, list -> viewModel.playTrack(track, list) },
          )
        } else {
          when (selectedTab) {
            AeriTab.Home -> HomeScreen(
              coreState = coreState,
              homeState = homeState,
              currentVideoId = playerState.currentVideoId,
              hasSavedSession = hasSavedSession,
              onSignInClick = { showLoginWebView = true },
              onLogoutClick = { viewModel.logout() },
              onWarmSolverClick = { viewModel.warmSolver() },
              onRetryHome = { viewModel.loadHome(force = true) },
              onTrackClick = { track, list -> viewModel.playTrack(track, list) },
              onCardClick = { card -> viewModel.playCard(card) },
            )

            AeriTab.Explore -> ExploreScreen(
              coreState = coreState,
              exploreState = exploreState,
              moodState = moodState,
              currentVideoId = playerState.currentVideoId,
              onRefresh = { viewModel.refreshExplore() },
              onMoodClick = { mood -> viewModel.openMood(mood) },
              onCloseMood = { viewModel.closeMood() },
              onTrackClick = { track, list -> viewModel.playTrack(track, list) },
              onCardClick = { card -> viewModel.playCard(card) },
            )

            AeriTab.Search -> SearchScreen(
              query = searchQuery,
              searchState = searchState,
              currentVideoId = playerState.currentVideoId,
              onQueryChange = { searchQuery = it },
              onSubmitSearch = { viewModel.search(it) },
              onTrackClick = { track, list -> viewModel.playTrack(track, list) },
            )

            AeriTab.Library -> LibraryScreen(
              coreState = coreState,
              libraryState = libraryState,
              hasSavedSession = hasSavedSession,
              onSignInClick = { showLoginWebView = true },
              onLogoutClick = { viewModel.logout() },
              onRefresh = { viewModel.refreshLibrary() },
              onCardClick = { card -> viewModel.playCard(card) },
              onLikedSongsClick = { viewModel.openCollection("LM", "Lagu yang Disukai") },
            )
          }
        }
      }
    }
  }

  if (showNowPlaying) {
    NowPlayingSheet(
      state = playerState,
      lyricsState = lyricsState,
      onDismiss = { showNowPlaying = false },
      onTogglePlay = { viewModel.togglePlayPause() },
      onNext = { viewModel.playNext() },
      onPrevious = { viewModel.playPrevious() },
      onSeekTo = { targetMs -> viewModel.seekTo(targetMs) },
      onToggleShuffle = { viewModel.toggleShuffle() },
      onCycleRepeat = { viewModel.cycleRepeatMode() },
      onRetryLyrics = {
        viewModel.activeTrackOrNull()?.let { viewModel.loadLyricsFor(it, force = true) }
      },
      onOpenQueue = { showQueueSheet = true },
    )
  }

  if (showQueueSheet) {
    QueueSheet(
      state = playerState,
      onDismiss = { showQueueSheet = false },
      onPlayIndex = { idx -> viewModel.playQueueItem(idx) },
      onRemoveIndex = { idx -> viewModel.removeFromQueue(idx) },
    )
  }
}
