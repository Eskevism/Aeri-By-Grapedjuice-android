package com.example.core

import android.content.Context
import android.os.LocaleList
import com.example.security.AndroidSecretStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import uniffi.ytm_core.CoreConfig
import uniffi.ytm_core.CoreEvent
import uniffi.ytm_core.CoreHandle
import uniffi.ytm_core.CoreStatus
import uniffi.ytm_core.EventListener
import java.util.TimeZone

sealed interface CoreState {
  data object Initializing : CoreState
  data class Ready(val status: CoreStatus) : CoreState
  data class NativeMissing(val message: String, val storedSessionPresent: Boolean) : CoreState
  data class Error(val message: String) : CoreState
}

/**
 * Owns the singleton `CoreHandle` lifecycle, Android Keystore secret store,
 * timezone/locale synchronization, and background event stream from Rust.
 */
class CoreRepository(context: Context) : EventListener {
  private val appContext = context.applicationContext
  private val secretStore = AndroidSecretStore(appContext)
  private var handle: CoreHandle? = null

  private val _state = MutableStateFlow<CoreState>(CoreState.Initializing)
  val state: StateFlow<CoreState> = _state.asStateFlow()

  private val _lastNotice = MutableStateFlow<String?>(null)
  val lastNotice: StateFlow<String?> = _lastNotice.asStateFlow()

  private val _hasSavedSession = MutableStateFlow(
    !secretStore.getSecret(KEY_GOOGLE_SESSION).isNullOrBlank(),
  )
  val hasSavedSession: StateFlow<Boolean> = _hasSavedSession.asStateFlow()

  fun initialize() {
    if (handle != null) return
    val tz = TimeZone.getDefault()
    val offsetMinutes = tz.getOffset(System.currentTimeMillis()) / 60_000
    val locales = LocaleList.getDefault().let { list ->
      (0 until list.size()).map { idx -> list.get(idx).toLanguageTag() }
    }
    val config = CoreConfig(
      dataDir = appContext.filesDir.absolutePath,
      uiLanguage = null,
      systemLocales = locales,
      contentHl = null,
      contentGl = null,
      tzName = tz.id,
      utcOffsetMinutes = offsetMinutes,
      proxyUrl = secretStore.getSecret(KEY_PROXY),
    )

    try {
      val core = CoreHandle(config, secretStore, this)
      handle = core
      val status = core.status()
      _hasSavedSession.value = status.signedIn
      _state.value = CoreState.Ready(status)
    } catch (e: UnsatisfiedLinkError) {
      _state.value = CoreState.NativeMissing(
        message = "libytm_core.so (arm64-v8a) belum dibundel. Push ke GitHub agar Actions membangun native library.",
        storedSessionPresent = _hasSavedSession.value,
      )
    } catch (t: Throwable) {
      _state.value = CoreState.Error(t.message ?: t::class.java.simpleName)
    }
  }

  fun onCookieCaptured(cookieHeader: String) {
    val core = handle
    if (core != null) {
      runCatching { core.setCookie(cookieHeader) }
        .onSuccess {
          refreshStatus()
          _lastNotice.value = "Sesi Google disimpan ke Android Keystore."
        }
        .onFailure { _lastNotice.value = "Gagal menyimpan sesi: ${it.message}" }
    } else {
      val saved = secretStore.setSecret(KEY_GOOGLE_SESSION, cookieHeader.trim())
      _hasSavedSession.value = saved
      _state.value = CoreState.NativeMissing(
        message = "Sesi sudah diamankan di Keystore, menunggu libytm_core.so dari GitHub Actions.",
        storedSessionPresent = saved,
      )
      _lastNotice.value = if (saved) {
        "Sesi Google disimpan aman ke Keystore."
      } else {
        "Gagal menyimpan sesi ke Keystore."
      }
    }
  }

  fun logout() {
    val core = handle
    if (core != null) {
      runCatching { core.logout() }
      refreshStatus()
    } else {
      secretStore.deleteSecret(KEY_GOOGLE_SESSION)
      _hasSavedSession.value = false
      _state.value = CoreState.NativeMissing(
        message = "libytm_core.so (arm64-v8a) belum dibundel.",
        storedSessionPresent = false,
      )
    }
    _lastNotice.value = "Keluar dari akun Google."
  }

  fun warmSolver() {
    val core = handle ?: run {
      _lastNotice.value = "Solver QuickJS aktif setelah APK dibangun via GitHub Actions."
      return
    }
    runCatching { core.warmSolver() }
      .onSuccess { _lastNotice.value = "Mempersiapkan QuickJS solver di background..." }
      .onFailure { _lastNotice.value = "Gagal warm-up solver: ${it.message}" }
  }

  fun clearNotice() {
    _lastNotice.value = null
  }

  override fun onEvent(event: CoreEvent) {
    when (event) {
      is CoreEvent.SessionChanged -> {
        _hasSavedSession.value = event.signedIn
        refreshStatus()
      }
      is CoreEvent.SolverReady -> {
        _lastNotice.value = "QuickJS solver siap (player ${event.playerId}, sts ${event.sts})."
        refreshStatus()
      }
      is CoreEvent.VisionOsHlsSticky -> {
        _lastNotice.value = "Beralih ke mode HLS untuk sesi ini."
        refreshStatus()
      }
      is CoreEvent.RateLimited -> {
        _lastNotice.value = "Dibatasi YouTube, coba lagi dalam ${event.retryAfterSecs} dtk."
      }
      is CoreEvent.ErrorNotice -> {
        _lastNotice.value = event.message
      }
    }
  }

  private fun refreshStatus() {
    val core = handle ?: return
    runCatching { core.status() }.onSuccess {
      _state.value = CoreState.Ready(it)
    }
  }

  fun close() {
    runCatching { handle?.close() }
    handle = null
  }

  companion object {
    const val KEY_GOOGLE_SESSION = "google session"
    const val KEY_PROXY = "proxy"
  }
}
