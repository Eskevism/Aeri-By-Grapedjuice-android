package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.CoreState
import com.example.playback.AudioCacheStore
import com.example.playback.AudioFxStore
import com.example.playback.PlaybackOptionsStore
import com.example.scrobble.ScrobbleManager
import com.example.ui.JamUiState
import com.example.ui.theme.ACCENT_PRESETS
import com.example.ui.theme.FontChoice
import com.example.ui.theme.ThemeMode
import com.example.ui.theme.ThemeStore

private fun formatBytes(bytes: Long): String {
  if (bytes < 1024L) return "$bytes B"
  val kb = bytes / 1024.0
  if (kb < 1024.0) return "%.1f KB".format(kb)
  val mb = kb / 1024.0
  if (mb < 1024.0) return "%.1f MB".format(mb)
  return "%.2f GB".format(mb / 1024.0)
}

@Composable
fun SettingsScreen(
  coreState: CoreState,
  hasSavedSession: Boolean,
  sleepTimerEndsAt: Long? = null,
  onSetSleepTimer: (Int) -> Unit = {},
  jamState: JamUiState = JamUiState(),
  onBack: () -> Unit,
  onOpenAudioFx: () -> Unit,
  onSignInClick: () -> Unit,
  onLogoutClick: () -> Unit,
  onWarmSolverClick: () -> Unit,
  onCreateJam: () -> Unit = {},
  onJoinJam: (String) -> Unit = {},
  onLeaveJam: () -> Unit = {},
  onSetJamControl: (Boolean, Boolean) -> Unit = { _, _ -> },
  jamShareLink: () -> String? = { null },
) {
  BackHandler { onBack() }
  val fx by AudioFxStore.settings.collectAsStateWithLifecycle()
  val theme by ThemeStore.settings.collectAsStateWithLifecycle()

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .testTag("settings_screen"),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      IconButton(
        onClick = onBack,
        modifier = Modifier.testTag("settings_back_button"),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.ArrowBack,
          contentDescription = "Kembali",
        )
      }
      Text(
        text = "Pengaturan",
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
      )
    }

    LazyColumn(
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      // Official Aeri Brand / About Hero
      item(key = "settings_brand") {
        Card(
          shape = RoundedCornerShape(22.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
          ) {
            Box(
              modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.background),
              contentAlignment = Alignment.Center,
            ) {
              Image(
                painter = painterResource(id = R.drawable.ic_aeri_logo),
                contentDescription = "Logo Aeri",
                modifier = Modifier.size(56.dp),
              )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(
                text = "Aeri",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = when (coreState) {
                  is CoreState.Ready -> "ytm-core v${coreState.status.version} · Audio-Only"
                  else -> "Pemutar musik YouTube Music (Audio-Only)"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
              )
              Text(
                text = "Lisensi GPL-3.0-only · Bebas video",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }

      // Appearance: accent colour, dark/light mode, font family, text scale, corner radius
      item(key = "settings_appearance") {
        Card(
          shape = RoundedCornerShape(18.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth().testTag("settings_appearance_card"),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Text(
              text = "Tampilan",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.Bold,
            )
            Text(
              text = "Warna aksen",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
              modifier = Modifier.horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              ACCENT_PRESETS.forEach { preset ->
                val selected = theme.accentArgb == preset.argb
                Box(
                  modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color(preset.argb))
                    .then(
                      if (selected) {
                        Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                      } else {
                        Modifier
                      },
                    )
                    .clickable { ThemeStore.setAccent(preset.argb) }
                    .testTag("accent_${preset.label}"),
                )
              }
            }
            Text(
              text = "Mode tema",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
              modifier = Modifier.horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              ThemeMode.entries.forEach { mode ->
                val selected = theme.mode == mode
                Surface(
                  color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                  shape = RoundedCornerShape(12.dp),
                  modifier = Modifier.clickable { ThemeStore.setMode(mode) },
                ) {
                  Text(
                    text = mode.label,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                  )
                }
              }
            }
            Text(
              text = "Font",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
              modifier = Modifier.horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              FontChoice.entries.forEach { font ->
                val selected = theme.font == font
                Surface(
                  color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                  shape = RoundedCornerShape(12.dp),
                  modifier = Modifier.clickable { ThemeStore.setFont(font) },
                ) {
                  Text(
                    text = font.label,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                  )
                }
              }
            }
            Text(
              text = "Ukuran teks: ${(theme.fontScale * 100).toInt()}%",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
              value = theme.fontScale,
              onValueChange = { ThemeStore.setFontScale(it) },
              valueRange = 0.85f..1.25f,
              steps = 7,
            )
            Text(
              text = "Sudut sudut UI: ${theme.cornerDp} dp",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
              value = theme.cornerDp.toFloat(),
              onValueChange = { ThemeStore.setCornerDp(it.toInt()) },
              valueRange = 4f..28f,
              steps = 11,
            )
            Text(
              text = "Font Poppins & Bebas Neue (OFL) dibundel di aplikasi.",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      // Sleep timer
      item(key = "settings_sleep_timer") {
        Card(
          shape = RoundedCornerShape(20.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth().testTag("settings_sleep_timer_card"),
        ) {
          Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
              text = "Timer Tidur",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = if (sleepTimerEndsAt != null) {
                val left = ((sleepTimerEndsAt - System.currentTimeMillis()) / 60000L).coerceAtLeast(0L)
                "Pemutaran akan dijeda dalam ±${left + 1} menit."
              } else {
                "Jeda pemutaran otomatis setelah waktu tertentu."
              },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              listOf(15 to "15m", 30 to "30m", 45 to "45m", 60 to "1j").forEach { (mins, label) ->
                Surface(
                  color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                  shape = RoundedCornerShape(12.dp),
                  modifier = Modifier.weight(1f),
                ) {
                  TextButton(
                    onClick = { onSetSleepTimer(mins) },
                    modifier = Modifier.testTag("sleep_timer_$mins"),
                  ) { Text(label, style = MaterialTheme.typography.labelMedium) }
                }
              }
            }
            if (sleepTimerEndsAt != null) {
              TextButton(
                onClick = { onSetSleepTimer(0) },
                modifier = Modifier.testTag("sleep_timer_cancel"),
              ) { Text("Batalkan Timer") }
            }
          }
        }
      }

      // Equalizer & Stereo Entry
      item(key = "settings_audio_fx") {
        val fxSummary = buildList {
          add(if (fx.eqEnabled) "EQ: ${fx.activePresetName ?: "Kustom"}" else "EQ: Mati")
          if (fx.crossfeed.key != "off") add("Crossfeed: ${fx.crossfeed.label}")
          if (fx.forceMono) add("Mono")
          if (fx.balance != 0) add("Balance: ${fx.balance}")
        }.joinToString(" · ")

        Surface(
          color = MaterialTheme.colorScheme.surface,
          shape = RoundedCornerShape(18.dp),
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onOpenAudioFx)
            .testTag("settings_audio_fx_row"),
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            Box(
              modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = Icons.Filled.Equalizer,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
              )
            }
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Equalizer & Kontrol Stereo",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = fxSummary,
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

      // Crossfade & gapless
      item(key = "settings_transitions") {
        var crossfadeMs by remember { mutableStateOf(PlaybackOptionsStore.crossfadeMs()) }
        var gapless by remember { mutableStateOf(PlaybackOptionsStore.gapless()) }
        Card(
          shape = RoundedCornerShape(20.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth().testTag("settings_transitions_card"),
        ) {
          Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
              text = "Transisi Lagu",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = "Crossfade: ${if (crossfadeMs <= 0L) "Mati" else "${crossfadeMs / 1000} detik"}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              listOf(0L to "Mati", 3_000L to "3s", 6_000L to "6s", 10_000L to "10s").forEach { (ms, label) ->
                Surface(
                  color = if (crossfadeMs == ms) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                  shape = RoundedCornerShape(12.dp),
                  modifier = Modifier.weight(1f),
                ) {
                  TextButton(
                    onClick = {
                      PlaybackOptionsStore.setCrossfadeMs(ms)
                      crossfadeMs = ms
                    },
                    modifier = Modifier.testTag("crossfade_$label"),
                  ) { Text(label, style = MaterialTheme.typography.labelMedium) }
                }
              }
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text("Gapless", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(
                  text = "Sambung langsung tanpa jeda antar lagu",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Switch(
                checked = gapless,
                onCheckedChange = {
                  gapless = it
                  PlaybackOptionsStore.setGapless(it)
                },
                modifier = Modifier.testTag("gapless_switch"),
              )
            }
          }
        }
      }

      // Streaming audio cache (upstream audio_cache.rs)
      item(key = "settings_cache") {
        val cacheSettings by AudioCacheStore.settings.collectAsStateWithLifecycle()
        val cacheSize by AudioCacheStore.sizeBytes.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { AudioCacheStore.refreshSize() }
        Card(
          shape = RoundedCornerShape(18.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth().testTag("settings_cache_card"),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "Cache Audio Streaming",
                  style = MaterialTheme.typography.titleSmall,
                  fontWeight = FontWeight.Bold,
                )
                Text(
                  text = "Simpan lagu yang di-stream agar tidak diunduh ulang (LRU).",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Switch(
                checked = cacheSettings.enabled,
                onCheckedChange = { AudioCacheStore.setEnabled(it) },
                modifier = Modifier.testTag("cache_enabled_switch"),
              )
            }
            Row(
              modifier = Modifier.horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              AudioCacheStore.CAPS_GB.forEach { gb ->
                val selected = cacheSettings.capGb == gb
                Surface(
                  color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                  shape = RoundedCornerShape(12.dp),
                  modifier = Modifier.clickable { AudioCacheStore.setCapGb(gb) },
                ) {
                  Text(
                    text = "$gb GB",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                  )
                }
              }
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = "Terpakai: ${formatBytes(cacheSize)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              OutlinedButton(
                onClick = { AudioCacheStore.clearCache() },
                modifier = Modifier.testTag("cache_clear_button"),
              ) {
                Text("Bersihkan Cache")
              }
            }
          }
        }
      }

      // Listen together (Jam) card (upstream jam.rs + ui/jam.rs)
      item(key = "settings_jam") {
        val context = LocalContext.current
        var jamCode by remember { mutableStateOf("") }
        Card(
          shape = RoundedCornerShape(18.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth().testTag("settings_jam_card"),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text(
              text = "Jam — Dengar Bersama",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.Bold,
            )
            Text(
              text = "Semua anggota mendengar lagu yang sama di waktu yang sama. Audio tetap di-stream dari YouTube di perangkat masing-masing.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!jamState.active) {
              Button(onClick = onCreateJam, modifier = Modifier.testTag("jam_create_button")) {
                Text("Buat Room (Jadi Host)")
              }
              OutlinedTextField(
                value = jamCode,
                onValueChange = { jamCode = it },
                label = { Text("Kode room (6 karakter)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("jam_code_field"),
              )
              OutlinedButton(
                onClick = { onJoinJam(jamCode) },
                modifier = Modifier.testTag("jam_join_button"),
              ) {
                Text("Gabung ke Room")
              }
            } else {
              Text(
                text = "Kode room: ${jamState.code.orEmpty()}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
              )
              Text(
                text = (if (jamState.isHost) "Anda host" else "Anda tamu") +
                  " · ${jamState.members.size} anggota" +
                  (if (jamState.reconnecting) " · menyambung ulang…" else ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              jamState.status?.let { st ->
                Text(st, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              if (jamState.isHost) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text("Tamu boleh kontrol pemutaran", style = MaterialTheme.typography.bodySmall)
                  Switch(
                    checked = jamState.control,
                    onCheckedChange = { onSetJamControl(it, jamState.queue) },
                  )
                }
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text("Tamu boleh tambah lagu", style = MaterialTheme.typography.bodySmall)
                  Switch(
                    checked = jamState.queue,
                    onCheckedChange = { onSetJamControl(jamState.control, it) },
                  )
                }
              } else {
                Text(
                  text = when {
                    jamState.control && jamState.queue -> "Anda bisa kontrol dan menambah lagu."
                    jamState.control -> "Anda bisa kontrol pemutaran; tambah lagu dimatikan host."
                    jamState.queue -> "Anda bisa menambah lagu; kontrol pemutaran milik host."
                    else -> "Hanya host yang bisa mengontrol dan menambah lagu."
                  },
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                  val link = jamShareLink() ?: return@OutlinedButton
                  val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "Ayo dengar bareng di Aeri Jam: $link")
                  }
                  runCatching {
                    context.startActivity(Intent.createChooser(send, "Bagikan kode Jam").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                  }
                }) {
                  Text("Bagikan Kode")
                }
                Button(onClick = onLeaveJam, modifier = Modifier.testTag("jam_leave_button")) {
                  Text(if (jamState.isHost) "Akhiri Room" else "Keluar")
                }
              }
            }
          }
        }
      }

      // Scrobble integrations: ListenBrainz + Last.fm (upstream listenbrainz.rs / lastfm.rs)
      item(key = "settings_scrobble") {
        val context = LocalContext.current
        val lbUser by ScrobbleManager.listenBrainzUser.collectAsStateWithLifecycle()
        val lfUser by ScrobbleManager.lastFmUser.collectAsStateWithLifecycle()
        val lfAuthUrl by ScrobbleManager.lastFmAuthUrl.collectAsStateWithLifecycle()
        val status by ScrobbleManager.status.collectAsStateWithLifecycle()
        var lbServer by remember { mutableStateOf("") }
        var lbToken by remember { mutableStateOf("") }
        var lfKey by remember { mutableStateOf("") }
        var lfSecret by remember { mutableStateOf("") }

        LaunchedEffect(lfAuthUrl) {
          val url = lfAuthUrl ?: return@LaunchedEffect
          runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
          }
        }

        Card(
          shape = RoundedCornerShape(18.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth().testTag("settings_scrobble_card"),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text(
              text = "Scrobble (ListenBrainz & Last.fm)",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.Bold,
            )
            Text(
              text = "ListenBrainz",
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.primary,
            )
            Text(
              text = if (lbUser != null) "Terhubung: $lbUser" else "Belum terhubung",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (lbUser == null) {
              OutlinedTextField(
                value = lbToken,
                onValueChange = { lbToken = it },
                label = { Text("Token ListenBrainz") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
              )
              OutlinedTextField(
                value = lbServer,
                onValueChange = { lbServer = it },
                label = { Text("Server kustom (opsional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
              )
              Button(onClick = { ScrobbleManager.connectListenBrainz(lbServer, lbToken) }) {
                Text("Hubungkan ListenBrainz")
              }
            } else {
              OutlinedButton(onClick = { ScrobbleManager.disconnectListenBrainz() }) {
                Text("Putuskan ListenBrainz")
              }
            }
            Text(
              text = "Last.fm",
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.primary,
            )
            Text(
              text = if (lfUser != null) "Terhubung: $lfUser" else "Belum terhubung",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (lfUser == null) {
              OutlinedTextField(
                value = lfKey,
                onValueChange = { lfKey = it },
                label = { Text("API key Last.fm") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
              )
              OutlinedTextField(
                value = lfSecret,
                onValueChange = { lfSecret = it },
                label = { Text("API secret Last.fm") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
              )
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                  ScrobbleManager.setLastFmApi(lfKey, lfSecret)
                  ScrobbleManager.connectLastFm()
                }) {
                  Text("Hubungkan Last.fm")
                }
                if (lfAuthUrl != null) {
                  OutlinedButton(onClick = { ScrobbleManager.completeLastFm() }) {
                    Text("Selesaikan")
                  }
                }
              }
            } else {
              OutlinedButton(onClick = { ScrobbleManager.disconnectLastFm() }) {
                Text("Putuskan Last.fm")
              }
            }
            val msg = status
            if (!msg.isNullOrBlank()) {
              Text(
                text = msg,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }

      // Account Card
      item(key = "settings_account") {
        Card(
          shape = RoundedCornerShape(18.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            Icon(
              imageVector = Icons.Filled.Person,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
            )
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = if (hasSavedSession) "Akun Google Terhubung" else "Mode Tamu",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = if (hasSavedSession) {
                  "Sesi disimpan terenkripsi di Android Keystore."
                } else {
                  "Masuk untuk playlist dan Lagu yang Disukai."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            if (hasSavedSession) {
              OutlinedButton(onClick = onLogoutClick) {
                Text("Keluar")
              }
            } else {
              Button(onClick = onSignInClick) {
                Text("Masuk")
              }
            }
          }
        }
      }

      // Core Solver Card
      item(key = "settings_solver") {
        Card(
          shape = RoundedCornerShape(18.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            Icon(
              imageVector = Icons.Filled.Memory,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
            )
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "QuickJS Solver",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = when (coreState) {
                  is CoreState.Ready ->
                    "Mode stream: ${if (coreState.status.visionosHlsSticky) "HLS" else "VISIONOS"} · Solver: ${if (coreState.status.solverReady) "Siap" else "Belum hangat"}"
                  else -> "Tersedia saat libytm_core.so aktif."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            OutlinedButton(onClick = onWarmSolverClick) {
              Text("Siapkan")
            }
          }
        }
      }

      // About Info
      item(key = "settings_about") {
        Card(
          shape = RoundedCornerShape(18.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(18.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            Icon(
              imageVector = Icons.Filled.Info,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(
                text = "Tentang Aplikasi",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = "Port Android dari ytm-rs (Aeri) dengan engine audio murni Rust/Media3, lirik tersinkronisasi, SponsorBlock otomatis, 10-band EQ, dan kontrol stereo headphone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }

      item { Spacer(Modifier.height(16.dp)) }
    }
  }
}
