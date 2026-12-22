package com.example.playback

import android.content.Context
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Port Android dari `audio_cache.rs` upstream: lagu yang di-stream disimpan di disk
 * (`audio_cache/`) agar pemutaran berikutnya tidak mengunduh ulang. Ukuran dibatasi
 * LRU 1/2/5/10 GB, default 2 GB. Nonaktif secara default.
 */
data class AudioCacheSettings(
  val enabled: Boolean = false,
  val capGb: Int = 2,
) {
  val capBytes: Long get() = capGb.toLong() shl 30
}

object AudioCacheStore {
  val CAPS_GB = listOf(1, 2, 5, 10)

  private const val PREFS = "aeri_audio_cache"
  private const val KEY_ENABLED = "enabled"
  private const val KEY_CAP = "cap_gb"

  private val _settings = MutableStateFlow(AudioCacheSettings())
  val settings: StateFlow<AudioCacheSettings> = _settings.asStateFlow()
  private val _sizeBytes = MutableStateFlow(0L)
  val sizeBytes: StateFlow<Long> = _sizeBytes.asStateFlow()

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var appContext: Context? = null
  private var simpleCache: SimpleCache? = null

  @Synchronized
  fun init(context: Context) {
    if (appContext != null) return
    val ctx = context.applicationContext
    appContext = ctx
    val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    _settings.value = AudioCacheSettings(
      enabled = prefs.getBoolean(KEY_ENABLED, false),
      capGb = prefs.getInt(KEY_CAP, 2).takeIf { it in CAPS_GB } ?: 2,
    )
  }

  fun setEnabled(enabled: Boolean) {
    update { it.copy(enabled = enabled) }
  }

  fun setCapGb(gb: Int) {
    val safe = if (gb in CAPS_GB) gb else 2
    update { it.copy(capGb = safe) }
  }

  private fun update(transform: (AudioCacheSettings) -> AudioCacheSettings) {
    val next = transform(_settings.value)
    val changedCap = next.capGb != _settings.value.capGb
    _settings.value = next
    val ctx = appContext ?: return
    ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
      .putBoolean(KEY_ENABLED, next.enabled)
      .putInt(KEY_CAP, next.capGb)
      .apply()
    if (changedCap) {
      // New capacity takes effect after restarting playback service/app.
      releaseCache()
    }
    refreshSize()
  }

  /**
   * The shared Media3 cache (null when disabled). Created lazily with the chosen
   * LRU eviction cap.
   */
  @Synchronized
  fun cache(context: Context): SimpleCache? {
    init(context)
    if (!_settings.value.enabled) return null
    simpleCache?.let { return it }
    return runCatching {
      val ctx = context.applicationContext
      val dir = File(ctx.filesDir, "audio_cache")
      if (!dir.exists()) dir.mkdirs()
      val created = SimpleCache(
        dir,
        LeastRecentlyUsedCacheEvictor(_settings.value.capBytes),
        StandaloneDatabaseProvider(ctx),
      )
      simpleCache = created
      created
    }.getOrNull()
  }

  @Synchronized
  private fun releaseCache() {
    runCatching { simpleCache?.release() }
    simpleCache = null
  }

  fun refreshSize() {
    val ctx = appContext ?: return
    scope.launch {
      val dir = File(ctx.filesDir, "audio_cache")
      val total = runCatching {
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
      }.getOrDefault(0L)
      _sizeBytes.value = total
    }
  }

  fun clearCache() {
    val ctx = appContext ?: return
    scope.launch {
      val cache = simpleCache
      if (cache != null) {
        runCatching {
          cache.keys.toList().forEach { key -> cache.removeResource(key) }
        }
      } else {
        // Not created in this process yet: remove the folder contents.
        val dir = File(ctx.filesDir, "audio_cache")
        runCatching {
          dir.listFiles()?.forEach { it.deleteRecursively() }
        }
      }
      refreshSize()
    }
  }

  /** Builds the CacheDataSource factory wrapping the upstream HTTP data source. */
  fun cacheDataSourceFactory(
    context: Context,
    upstream: androidx.media3.datasource.DataSource.Factory,
  ): CacheDataSource.Factory? {
    val cache = cache(context) ?: return null
    return CacheDataSource.Factory()
      .setCache(cache)
      .setUpstreamDataSourceFactory(upstream)
      .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
  }
}
