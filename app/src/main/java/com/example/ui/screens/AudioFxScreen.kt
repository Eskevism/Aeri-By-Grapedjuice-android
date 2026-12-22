package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.playback.AudioFxSettings
import com.example.playback.AudioFxStore
import com.example.playback.CrossfeedLevel
import com.example.playback.EQ_PRESETS
import com.example.playback.EqConstants
import com.example.playback.ReverbRoomPreset
import kotlin.math.roundToInt

@Composable
fun AudioFxScreen(
  onBack: () -> Unit,
) {
  BackHandler { onBack() }
  val settings by AudioFxStore.settings.collectAsStateWithLifecycle()

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .testTag("audio_fx_screen"),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      IconButton(
        onClick = onBack,
        modifier = Modifier.testTag("audio_fx_back_button"),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.ArrowBack,
          contentDescription = "Kembali",
        )
      }
      Text(
        text = "Equalizer & Stereo",
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.weight(1f),
      )
      TextButton(
        onClick = { AudioFxStore.resetAll() },
        modifier = Modifier.testTag("audio_fx_reset_button"),
      ) {
        Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text("Reset")
      }
    }

    AudioFxBody(
      settings = settings,
      modifier = Modifier.weight(1f),
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioFxSheet(
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val settings by AudioFxStore.settings.collectAsStateWithLifecycle()

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = MaterialTheme.colorScheme.background,
    modifier = Modifier.testTag("audio_fx_sheet"),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding(),
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 20.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "Equalizer & Stereo",
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Bold,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
          TextButton(onClick = { AudioFxStore.resetAll() }) {
            Text("Reset")
          }
          IconButton(onClick = onDismiss) {
            Icon(Icons.Filled.Close, contentDescription = "Tutup")
          }
        }
      }
      AudioFxBody(
        settings = settings,
        modifier = Modifier
          .fillMaxWidth()
          .height(540.dp),
      )
    }
  }
}

@Composable
private fun AudioFxBody(
  settings: AudioFxSettings,
  modifier: Modifier = Modifier,
) {
  LazyColumn(
    modifier = modifier,
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    // --- 10-Band Equalizer Card ---
    item(key = "eq_card") {
      Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(18.dp),
          verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(
                imageVector = Icons.Filled.Equalizer,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
              )
              Column {
                Text(
                  text = "Equalizer 10-Band",
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                )
                Text(
                  text = if (settings.eqEnabled) {
                    settings.activePresetName?.let { "Preset: $it" } ?: "Kustom"
                  } else {
                    "Nonaktif (bypass langsung)"
                  },
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
            Switch(
              checked = settings.eqEnabled,
              onCheckedChange = { AudioFxStore.setEqEnabled(it) },
              colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
              ),
              modifier = Modifier.testTag("eq_enable_switch"),
            )
          }

          EqCurvePreview(
            gainsDb = if (settings.eqEnabled) settings.gainsDb else List(10) { 0f },
            accent = MaterialTheme.colorScheme.primary,
            gridColor = MaterialTheme.colorScheme.outline,
            modifier = Modifier
              .fillMaxWidth()
              .height(84.dp),
          )

          // Presets Row
          LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            items(EQ_PRESETS, key = { it.name }) { preset ->
              val selected = settings.eqEnabled && settings.activePresetName == preset.name
              FilterChip(
                selected = selected,
                onClick = { AudioFxStore.applyPreset(preset) },
                label = { Text(preset.name) },
                colors = FilterChipDefaults.filterChipColors(
                  selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                  selectedLabelColor = MaterialTheme.colorScheme.primary,
                ),
                modifier = Modifier.testTag("eq_preset_${preset.name.lowercase().replace(' ', '_')}"),
              )
            }
          }

          // Anti-clip headroom switch
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Cegah Distorsi (Headroom)",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
              )
              Text(
                text = "Otomatis menurunkan level agar boost EQ tidak clipping.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(
              checked = settings.noClip,
              onCheckedChange = { AudioFxStore.setNoClip(it) },
              modifier = Modifier.testTag("eq_noclip_switch"),
            )
          }

          // 10-band sliders
          Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            EqConstants.BAND_LABELS.forEachIndexed { idx, label ->
              val db = settings.gainsDb.getOrElse(idx) { 0f }
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Text(
                  text = "${label}Hz",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.width(42.dp),
                )
                Slider(
                  value = db,
                  onValueChange = { value ->
                    val snapped = (value * 2f).roundToInt() / 2f
                    AudioFxStore.setBandGain(idx, snapped)
                  },
                  valueRange = -EqConstants.MAX_DB..EqConstants.MAX_DB,
                  colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f),
                  ),
                  modifier = Modifier
                    .weight(1f)
                    .testTag("eq_band_slider_$idx"),
                )
                Text(
                  text = if (db > 0f) "+${"%.1f".format(db)}" else "%.1f".format(db),
                  style = MaterialTheme.typography.labelSmall,
                  fontWeight = FontWeight.SemiBold,
                  color = if (settings.eqEnabled && db != 0f) {
                    MaterialTheme.colorScheme.primary
                  } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                  },
                  modifier = Modifier.width(38.dp),
                )
              }
            }
          }
        }
      }
    }

    // --- Stereo Controls Card ---
    item(key = "stereo_card") {
      Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(18.dp),
          verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(
              imageVector = Icons.Filled.Headphones,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
            )
            Column {
              Text(
                text = "Kontrol Stereo",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = "Crossfeed headphone (libbs2b), balance L–R, dan mono.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }

          // Crossfeed selector
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
              text = "Crossfeed / Stereo Width",
              style = MaterialTheme.typography.bodyMedium,
              fontWeight = FontWeight.Medium,
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              CrossfeedLevel.entries.forEach { level ->
                val selected = settings.crossfeed == level
                FilterChip(
                  selected = selected,
                  onClick = { AudioFxStore.setCrossfeed(level) },
                  label = { Text(level.label) },
                  colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                    selectedLabelColor = MaterialTheme.colorScheme.primary,
                  ),
                  modifier = Modifier
                    .weight(1f)
                    .testTag("stereo_crossfeed_${level.key}"),
                )
              }
            }
          }

          // Balance L–R
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "Balance Kiri–Kanan",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
              )
              Text(
                text = when {
                  settings.balance < 0 -> "Kiri ${-settings.balance}%"
                  settings.balance > 0 -> "Kanan ${settings.balance}%"
                  else -> "Tengah"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (settings.balance != 0) {
                  MaterialTheme.colorScheme.primary
                } else {
                  MaterialTheme.colorScheme.onSurfaceVariant
                },
                fontWeight = FontWeight.SemiBold,
              )
            }
            Slider(
              value = settings.balance.toFloat(),
              onValueChange = { AudioFxStore.setBalance(it.roundToInt()) },
              valueRange = -100f..100f,
              colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f),
              ),
              modifier = Modifier
                .fillMaxWidth()
                .testTag("stereo_balance_slider"),
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text("L", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              if (settings.balance != 0) {
                TextButton(onClick = { AudioFxStore.setBalance(0) }) {
                  Text("Pusatkan")
                }
              }
              Text("R", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }

          // Force Mono
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Force Mono",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
              )
              Text(
                text = "Gabungkan kanal kiri & kanan (cocok untuk satu earbud).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(
              checked = settings.forceMono,
              onCheckedChange = { AudioFxStore.setForceMono(it) },
              colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
              ),
              modifier = Modifier.testTag("stereo_mono_switch"),
            )
          }
        }
      }
    }

    // --- Speed, Pitch & Reverb Card ---
    item(key = "tempo_reverb_card") {
      Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(18.dp),
          verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(
              imageVector = Icons.Filled.Speed,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
            )
            Column {
              Text(
                text = "Kecepatan, Nada & Reverb",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = "Time-stretch Sonic Media3, transpose, dan reverb ruangan.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }

          // Playback speed
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "Kecepatan Putar",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
              )
              Text(
                text = "%.2fx".format(settings.speed),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (settings.speed != 1f) {
                  MaterialTheme.colorScheme.primary
                } else {
                  MaterialTheme.colorScheme.onSurfaceVariant
                },
              )
            }
            Slider(
              value = settings.speed,
              onValueChange = { AudioFxStore.setSpeed((it * 20f).roundToInt() / 20f) },
              valueRange = 0.5f..2.0f,
              colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f),
              ),
              modifier = Modifier
                .fillMaxWidth()
                .testTag("tempo_speed_slider"),
            )
          }

          // Keep pitch switch
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Pertahankan Nada",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
              )
              Text(
                text = "Aktif: pitch tetap saat kecepatan berubah. Nonaktif: pitch ikut berubah.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(
              checked = settings.keepPitch,
              onCheckedChange = { AudioFxStore.setKeepPitch(it) },
              colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
              ),
              modifier = Modifier.testTag("tempo_keep_pitch_switch"),
            )
          }

          // Pitch transpose
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "Transpose Nada",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
              )
              Text(
                text = if (settings.pitchSemitones > 0) {
                  "+${settings.pitchSemitones} semitone"
                } else {
                  "${settings.pitchSemitones} semitone"
                },
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (settings.pitchSemitones != 0) {
                  MaterialTheme.colorScheme.primary
                } else {
                  MaterialTheme.colorScheme.onSurfaceVariant
                },
              )
            }
            Slider(
              value = settings.pitchSemitones.toFloat(),
              onValueChange = { AudioFxStore.setPitchSemitones(it.roundToInt()) },
              valueRange = -12f..12f,
              steps = 23,
              colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f),
              ),
              modifier = Modifier
                .fillMaxWidth()
                .testTag("tempo_pitch_slider"),
            )
          }

          // Reverb amount + room preset
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "Reverb Ruangan",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
              )
              Text(
                text = "${settings.reverbAmount}%",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (settings.reverbAmount > 0) {
                  MaterialTheme.colorScheme.primary
                } else {
                  MaterialTheme.colorScheme.onSurfaceVariant
                },
              )
            }
            Slider(
              value = settings.reverbAmount.toFloat(),
              onValueChange = { AudioFxStore.setReverbAmount(it.roundToInt()) },
              valueRange = 0f..100f,
              colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f),
              ),
              modifier = Modifier
                .fillMaxWidth()
                .testTag("reverb_amount_slider"),
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              ReverbRoomPreset.entries.forEach { room ->
                val selected = settings.reverbRoom == room
                FilterChip(
                  selected = selected,
                  onClick = { AudioFxStore.setReverbRoom(room) },
                  label = { Text(room.label) },
                  colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                    selectedLabelColor = MaterialTheme.colorScheme.primary,
                  ),
                  modifier = Modifier
                    .weight(1f)
                    .testTag("reverb_room_${room.key}"),
                )
              }
            }
          }
        }
      }
    }

    item(key = "audio_fx_reset_row") {
      OutlinedButton(
        onClick = { AudioFxStore.resetAll() },
        modifier = Modifier
          .fillMaxWidth()
          .height(48.dp)
          .testTag("audio_fx_reset_all_button"),
      ) {
        Icon(Icons.Filled.RestartAlt, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text("Reset EQ, Stereo & Efek ke Default")
      }
    }

    item { Spacer(Modifier.height(16.dp)) }
  }
}

@Composable
private fun EqCurvePreview(
  gainsDb: List<Float>,
  accent: Color,
  gridColor: Color,
  modifier: Modifier = Modifier,
) {
  Canvas(modifier = modifier) {
    val midY = size.height / 2f
    // 0 dB center line
    drawLine(
      color = gridColor.copy(alpha = 0.55f),
      start = Offset(0f, midY),
      end = Offset(size.width, midY),
      strokeWidth = 1.5f,
    )
    if (gainsDb.size < 2) return@Canvas

    val stepX = size.width / (gainsDb.size - 1)
    val points = gainsDb.mapIndexed { i, db ->
      val norm = (-db / EqConstants.MAX_DB).coerceIn(-1f, 1f)
      Offset(i * stepX, midY + norm * (size.height * 0.42f))
    }

    val linePath = Path().apply {
      moveTo(points.first().x, points.first().y)
      for (i in 0 until points.lastIndex) {
        val p0 = points[i]
        val p1 = points[i + 1]
        val ctrlX = (p0.x + p1.x) / 2f
        cubicTo(ctrlX, p0.y, ctrlX, p1.y, p1.x, p1.y)
      }
    }

    val fillPath = Path().apply {
      addPath(linePath)
      lineTo(size.width, midY)
      lineTo(0f, midY)
      close()
    }

    drawPath(
      path = fillPath,
      brush = Brush.verticalGradient(
        listOf(accent.copy(alpha = 0.28f), accent.copy(alpha = 0.02f)),
      ),
    )
    drawPath(
      path = linePath,
      color = accent,
      style = Stroke(width = 4f, cap = StrokeCap.Round),
    )
    points.forEach { pt ->
      drawCircle(color = accent, radius = 5f, center = pt)
    }
  }
}
