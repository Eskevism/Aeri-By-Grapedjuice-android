package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.AeriApp
import com.example.ui.AeriViewModel
import com.example.playback.AudioFxStore
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.ThemeStore

class MainActivity : ComponentActivity() {
  private val pendingLink = mutableStateOf<String?>(null)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    pendingLink.value = intent?.dataString
    enableEdgeToEdge()
    ThemeStore.init(applicationContext)
    AudioFxStore.init(applicationContext)
    com.example.playback.PlaybackOptionsStore.init(applicationContext)
    setContent {
      MyApplicationTheme() {
        val notificationPermissionLauncher = rememberLauncherForActivityResult(
          contract = ActivityResultContracts.RequestPermission(),
        ) { /* Media3 playback works with or without notification grant */ }

        LaunchedEffect(Unit) {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
              this@MainActivity,
              Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
              notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
          }
        }

        val vm: AeriViewModel = viewModel()
        val link = pendingLink.value
        LaunchedEffect(link) {
          if (!link.isNullOrBlank()) {
            vm.handleLink(link)
            pendingLink.value = null
          }
        }
        AeriApp(viewModel = vm)
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    val link = intent.dataString
    if (!link.isNullOrBlank()) {
      pendingLink.value = link
    }
  }
}
