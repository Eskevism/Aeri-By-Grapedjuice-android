package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.auth.GoogleSignInWebView
import com.example.ui.screens.ArtistScreen
import com.example.ui.screens.AudioFxScreen
import com.example.ui.screens.AudioFxSheet
import com.example.ui.screens.CollectionDetailScreen
import com.example.ui.screens.CommentsSheet
import com.example.ui.screens.CommandPaletteDialog
import com.example.ui.screens.PaletteEntry
import com.example.ui.screens.ExploreScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.MiniPlayerBar
import com.example.ui.screens.NowPlayingSheet
import com.example.ui.screens.QueueSheet
import com.example.ui.screens.RelatedSheet
import com.example.ui.screens.SearchScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VideoPlayerScreen
import kotlinx.coroutines.delay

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
  val artistState by viewModel.artistState.collectAsStateWithLifecycle()
  val searchState by viewModel.searchState.collectAsStateWithLifecycle()
  val lyricsState by viewModel.lyricsState.collectAsStateWithLifecycle()
  val ratingState by viewModel.ratingState.collectAsStateWithLifecycle()
  val relatedState by viewModel.relatedState.collectAsStateWithLifecycle()
  val historyState by viewModel.historyState.collectAsStateWithLifecycle()
  val offlinePlaylists by viewModel.offlinePlaylists.collectAsStateWithLifecycle()
  val offlineTracks by viewModel.offlineTracks.collectAsStateWithLifecycle()
  val downloadingIds by viewModel.downloadingIds.collectAsStateWithLifecycle()
  val lastNotice by viewModel.lastNotice.collectAsStateWithLifecycle()
  val hasSavedSession by viewModel.hasSavedSession.collectAsStateWithLifecycle()
  val playerState by viewModel.playerState.collectAsStateWithLifecycle()
  val heatmap by viewModel.heatmap.collectAsStateWithLifecycle()
  val videoMode by viewModel.videoMode.collectAsStateWithLifecycle()
  val jamState by viewModel.jamState.collectAsStateWithLifecycle()
  val abLoop by viewModel.abLoop.collectAsStateWithLifecycle()
  val sleepTimerEndsAt by viewModel.sleepTimerEndsAt.collectAsStateWithLifecycle()

  var selectedTab by remember { mutableStateOf(AeriTab.Home) }
  var showLoginWebView by remember { mutableStateOf(false) }
  var showSettings by remember { mutableStateOf(false) }
  var showAudioFxScreen by remember { mutableStateOf(false) }
  var showAudioFxSheet by remember { mutableStateOf(false) }
  var showNowPlaying by remember { mutableStateOf(false) }
  var showQueueSheet by remember { mutableStateOf(false) }
  var showRelatedSheet by remember { mutableStateOf(false) }
  var showCommentsSheet by remember { mutableStateOf(false) }
  val commentsState by viewModel.commentsState.collectAsStateWithLifecycle()
  var showSplash by remember { mutableStateOf(true) }
  var showPalette by remember { mutableStateOf(false) }
  var searchQuery by remember { mutableStateOf("") }
  val snackbarHostState = remember { SnackbarHostState() }

  LaunchedEffect(Unit) {
    delay(650L)
    showSplash = false
  }

  LaunchedEffect(lastNotice) {
    val msg = lastNotice ?: return@LaunchedEffect
    snackbarHostState.showSnackbar(msg)
    viewModel.clearNotice()
  }

  LaunchedEffect(selectedTab) {
    when (selectedTab) {
      AeriTab.Explore -> viewModel.loadExplore()
      AeriTab.Library -> {
        viewModel.refreshLocalLibrary()
        if (hasSavedSession) viewModel.loadLibrary()
      }
      else -> Unit
    }
  }

  Box(modifier = Modifier.fillMaxSize()) {
    when {
      showLoginWebView -> {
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
      }

      showAudioFxScreen -> {
        Scaffold(
          snackbarHost = { SnackbarHost(snackbarHostState) },
          contentWindowInsets = WindowInsets.statusBars,
          containerColor = MaterialTheme.colorScheme.background,
        ) { innerPadding ->
          Box(
            modifier = Modifier
              .fillMaxSize()
              .padding(innerPadding)
              .windowInsetsPadding(WindowInsets.navigationBars),
            contentAlignment = Alignment.TopCenter,
          ) {
            Box(modifier = Modifier.widthIn(max = 600.dp)) {
              AudioFxScreen(onBack = { showAudioFxScreen = false })
            }
          }
        }
      }

      showSettings -> {
        Scaffold(
          snackbarHost = { SnackbarHost(snackbarHostState) },
          contentWindowInsets = WindowInsets.statusBars,
          containerColor = MaterialTheme.colorScheme.background,
        ) { innerPadding ->
          Box(
            modifier = Modifier
              .fillMaxSize()
              .padding(innerPadding)
              .windowInsetsPadding(WindowInsets.navigationBars),
            contentAlignment = Alignment.TopCenter,
          ) {
            Box(modifier = Modifier.widthIn(max = 600.dp)) {
              SettingsScreen(
                coreState = coreState,
                hasSavedSession = hasSavedSession,
                sleepTimerEndsAt = sleepTimerEndsAt,
                onSetSleepTimer = { minutes -> viewModel.setSleepTimer(minutes) },
                jamState = jamState,
                onBack = { showSettings = false },
                onOpenAudioFx = { showAudioFxScreen = true },
                onSignInClick = {
                  showSettings = false
                  showLoginWebView = true
                },
                onLogoutClick = { viewModel.logout() },
                onWarmSolverClick = { viewModel.warmSolver() },
                onCreateJam = { viewModel.createJamRoom() },
                onJoinJam = { code -> viewModel.joinJamRoom(code) },
                onLeaveJam = { viewModel.leaveJam() },
                onSetJamControl = { control, queue -> viewModel.setJamControl(control, queue) },
                jamShareLink = { viewModel.jamShareLink() },
              )
            }
          }
        }
      }

      else -> {
        val showMainTopBar =
          collectionState is CollectionDetailState.Closed && artistState is ArtistDetailState.Closed

        Scaffold(
          snackbarHost = { SnackbarHost(snackbarHostState) },
          topBar = {
            if (showMainTopBar) {
              TopAppBar(
                title = {
                  Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                      painter = painterResource(id = R.drawable.ic_aeri_logo),
                      contentDescription = "Logo Aeri",
                      modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp)),
                    )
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
                    onClick = { showPalette = true },
                    modifier = Modifier.testTag("palette_button"),
                  ) {
                    Icon(
                      imageVector = Icons.Filled.Search,
                      contentDescription = "Perintah cepat",
                      tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                  IconButton(
                    onClick = { showSettings = true },
                    modifier = Modifier.testTag("settings_button"),
                  ) {
                    Icon(
                      imageVector = Icons.Filled.Settings,
                      contentDescription = "Pengaturan & Equalizer",
                      tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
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
                      if (artistState !is ArtistDetailState.Closed) {
                        viewModel.closeArtist()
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
              when {
                // CollectionDetail sits above ArtistScreen so tapping an album/single from an artist returns cleanly.
                collectionState !is CollectionDetailState.Closed -> CollectionDetailScreen(
                  state = collectionState,
                  currentVideoId = playerState.currentVideoId,
                  onBack = { viewModel.closeCollection() },
                  onRetry = { id, title -> viewModel.openCollection(id, title) },
                  onPlayAll = { tracks -> viewModel.playAll(tracks) },
                  onShufflePlay = { tracks -> viewModel.shufflePlay(tracks) },
                  onDownloadPlaylist = { detail -> viewModel.downloadPlaylist(detail.tracks) },
                  onExportPlaylist = { detail, asCsv -> viewModel.exportPlaylist(detail, asCsv) },
                  onDeletePlaylist = { detail -> viewModel.deletePlaylist(detail) },
                  onEditPlaylist = { detail, title, desc -> viewModel.editPlaylist(detail, title, desc) },
                  onRemoveTrack = { detail, track -> viewModel.removeFromPlaylist(detail, track.videoId) },
                  onTrackClick = { track, list -> viewModel.playTrack(track, list) },
                  onArtistClick = { artistId, artistName ->
                    viewModel.closeCollection()
                    viewModel.openArtist(artistId, artistName)
                  },
                )

                artistState !is ArtistDetailState.Closed -> ArtistScreen(
                  state = artistState,
                  currentVideoId = playerState.currentVideoId,
                  onBack = { viewModel.closeArtist() },
                  onRetry = { id, name -> viewModel.openArtist(id, name) },
                  onPlayAll = { tracks -> viewModel.playAll(tracks) },
                  onShufflePlay = { tracks -> viewModel.shufflePlay(tracks) },
                  onTrackClick = { track, list -> viewModel.playTrack(track, list) },
                  onCardClick = { card -> viewModel.playCard(card) },
                )

                else -> when (selectedTab) {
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
                    onArtistClick = { artistId, artistName ->
                      viewModel.openArtist(artistId, artistName)
                    },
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
                    onArtistClick = { artistId, artistName ->
                      viewModel.openArtist(artistId, artistName)
                    },
                  )

                  AeriTab.Search -> SearchScreen(
                    query = searchQuery,
                    searchState = searchState,
                    currentVideoId = playerState.currentVideoId,
                    onQueryChange = { searchQuery = it },
                    onSubmitSearch = { viewModel.search(it) },
                    onTrackClick = { track, list -> viewModel.playTrack(track, list) },
                    onArtistClick = { artistId, artistName ->
                      viewModel.openArtist(artistId, artistName)
                    },
                  )

                  AeriTab.Library -> LibraryScreen(
                    coreState = coreState,
                    libraryState = libraryState,
                    hasSavedSession = hasSavedSession,
                    currentVideoId = playerState.currentVideoId,
                    history = historyState,
                    offlinePlaylists = offlinePlaylists,
                    offlineTracks = offlineTracks,
                    downloadingIds = downloadingIds,
                    onSignInClick = { showLoginWebView = true },
                    onLogoutClick = { viewModel.logout() },
                    onRefresh = {
                      viewModel.refreshLibrary()
                      viewModel.refreshLocalLibrary()
                    },
                    onCardClick = { card -> viewModel.playCard(card) },
                    onLikedSongsClick = { viewModel.openCollection("LM", "Lagu yang Disukai") },
                    onHistoryEntryClick = { entry -> viewModel.playHistoryEntry(entry) },
                    onRemoveHistoryEntry = { id -> viewModel.removeHistoryEntry(id) },
                    onClearHistory = { viewModel.clearHistory() },
                    onOfflinePlaylistClick = { detail -> viewModel.openOfflinePlaylist(detail) },
                    onRemoveOfflinePlaylist = { id -> viewModel.removeOfflinePlaylist(id) },
                    onOfflineTrackClick = { offline ->
                      viewModel.playTrack(offline.track, offlineTracks.map { it.track })
                    },
                    onRemoveOfflineTrack = { id -> viewModel.removeDownload(id) },
                    onClearOfflineTracks = { viewModel.clearDownloads() },
                    onEditOfflineTrack = { _ -> },
                    onSaveOfflineTags = { offline, tags -> viewModel.saveFileTags(offline, tags) },
                  )
                }
              }
            }
          }
        }
      }
    }

    // Brief branded splash overlay featuring the official Aeri ghost logo.
    AnimatedVisibility(
      visible = showSplash,
      exit = fadeOut(animationSpec = tween(durationMillis = 360)),
    ) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .background(
            Brush.radialGradient(
              listOf(
                MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                MaterialTheme.colorScheme.background,
                MaterialTheme.colorScheme.background,
              ),
            ),
          )
          .testTag("aeri_splash"),
        contentAlignment = Alignment.Center,
      ) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          Image(
            painter = painterResource(id = R.drawable.ic_aeri_logo),
            contentDescription = "Logo Aeri",
            modifier = Modifier.size(112.dp),
          )
          Text(
            text = "Aeri",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
          )
          Spacer(Modifier.height(2.dp))
          Text(
            text = "Pemutar musik audio-only",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }

  if (showPalette) {
    val paletteEntries = buildList {
      AeriTab.entries.forEach { tab ->
        add(PaletteEntry("page_${tab.name}", "Halaman", tab.label, tab.testTag) {
          if (collectionState !is CollectionDetailState.Closed) viewModel.closeCollection()
          if (artistState !is ArtistDetailState.Closed) viewModel.closeArtist()
          selectedTab = tab
        })
      }
      add(PaletteEntry("page_settings", "Halaman", "Pengaturan") { showSettings = true })
      add(PaletteEntry("page_audiofx", "Halaman", "Equalizer & Stereo") { showAudioFxScreen = true })
      add(PaletteEntry("act_playpause", "Aksi", if (playerState.isPlaying) "Jeda" else "Putar") { viewModel.togglePlayPause() })
      add(PaletteEntry("act_next", "Aksi", "Lagu berikutnya") { viewModel.playNext() })
      add(PaletteEntry("act_prev", "Aksi", "Lagu sebelumnya") { viewModel.playPrevious() })
      add(PaletteEntry("act_shuffle", "Aksi", "Acak antrean") { viewModel.toggleShuffle() })
      add(PaletteEntry("act_repeat", "Aksi", "Ulangi mode") { viewModel.cycleRepeatMode() })
      add(PaletteEntry("act_nowplaying", "Aksi", "Pemutar sekarang") { showNowPlaying = true })
      add(PaletteEntry("act_video", "Aksi", "Putar video") { showNowPlaying = false; viewModel.openVideoMode() })
      add(PaletteEntry("act_queue", "Aksi", "Antrean putar") { showQueueSheet = true })
      if (hasSavedSession) {
        val lists = (libraryState as? LibraryUiState.Success)?.page?.playlists ?: emptyList()
        lists.forEachIndexed { i, card ->
          val target = card.target
          if (target != null) {
            add(PaletteEntry("pl_${i}_${card.title}", "Playlist", card.title, card.subtitle) {
              viewModel.playCard(card)
            })
          }
        }
      }
    }
    CommandPaletteDialog(entries = paletteEntries, onDismiss = { showPalette = false })
  }

  if (showNowPlaying) {
    NowPlayingSheet(
      state = playerState,
      lyricsState = lyricsState,
      rating = ratingState,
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
      onToggleLike = { viewModel.toggleLike() },
      onToggleDislike = { viewModel.toggleDislike() },
      onOpenRelated = {
        viewModel.loadRelated()
        showRelatedSheet = true
      },
      onOpenComments = {
        viewModel.loadComments()
        showCommentsSheet = true
      },
      onArtistClick = { artistId, artistName ->
        showNowPlaying = false
        showSettings = false
        showAudioFxScreen = false
        if (collectionState !is CollectionDetailState.Closed) {
          viewModel.closeCollection()
        }
        viewModel.openArtist(artistId, artistName)
      },
      onOpenAudioFx = { showAudioFxSheet = true },
      isDownloaded = playerState.currentVideoId?.let { viewModel.isDownloaded(it) } ?: false,
      isDownloading = playerState.currentVideoId in downloadingIds,
      onDownloadToggle = {
        val track = viewModel.activeTrackOrNull()
        if (track != null) {
          if (viewModel.isDownloaded(track.videoId)) {
            viewModel.removeDownload(track.videoId)
          } else {
            viewModel.downloadTrack(track)
          }
        }
      },
      heatmap = heatmap,
      onOpenVideo = {
        showNowPlaying = false
        viewModel.openVideoMode()
      },
      abLoop = abLoop,
      onSetAbStart = { viewModel.setAbLoopStart() },
      onSetAbEnd = { viewModel.setAbLoopEnd() },
      onClearAbLoop = { viewModel.clearAbLoop() },
      playlists = (libraryState as? LibraryUiState.Success)?.page?.playlists ?: emptyList(),
      onRequestPlaylists = { viewModel.loadLibrary() },
      onAddToPlaylist = { playlistId ->
        val track = viewModel.activeTrackOrNull()
        if (track != null) viewModel.addToPlaylist(playlistId, track.videoId)
      },
      onCreatePlaylistWithTrack = { title ->
        val track = viewModel.activeTrackOrNull()
        viewModel.createPlaylist(title, if (track != null) listOf(track.videoId) else emptyList())
      },
    )
  }

  videoMode?.let { req ->
    VideoPlayerScreen(
      videoId = req.videoId,
      title = req.title,
      artist = req.artist,
      url = req.url,
      userAgent = req.userAgent,
      mimeType = req.mimeType,
      startPositionMs = req.startPositionMs,
      onClose = { pos -> viewModel.closeVideoMode(pos) },
    )
  }

  if (showAudioFxSheet) {
    AudioFxSheet(onDismiss = { showAudioFxSheet = false })
  }

  if (showQueueSheet) {
    QueueSheet(
      state = playerState,
      onDismiss = { showQueueSheet = false },
      onPlayIndex = { idx -> viewModel.playQueueItem(idx) },
      onRemoveIndex = { idx -> viewModel.removeFromQueue(idx) },
    )
  }

  if (showCommentsSheet) {
    CommentsSheet(
      state = commentsState,
      onDismiss = { showCommentsSheet = false },
      onRetry = { viewModel.loadComments(force = true) },
      onLoadMore = { viewModel.loadMoreComments() },
    )
  }

  if (showRelatedSheet) {
    RelatedSheet(
      state = relatedState,
      currentVideoId = playerState.currentVideoId,
      onDismiss = { showRelatedSheet = false },
      onRetry = { viewModel.loadRelated(force = true) },
      onTrackClick = { track, list -> viewModel.playTrack(track, list) },
      onCardClick = { card -> viewModel.playCard(card) },
    )
  }
}
