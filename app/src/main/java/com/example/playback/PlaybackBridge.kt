package com.example.playback

import uniffi.ytm_core.SkipSegment

/**
 * Lightweight bridge connecting `AeriViewModel` (queue + SponsorBlock fetcher)
 * to `PlaybackService` (Media3 `ForwardingPlayer` notification/lockscreen controls
 * and background auto-skip loop).
 */
object PlaybackBridge {
  interface Listener {
    fun hasNext(): Boolean
    fun hasPrevious(): Boolean
    fun onSkipToNext()
    fun onSkipToPrevious()
    suspend fun fetchSkipSegments(videoId: String): List<SkipSegment>
    fun onSponsorSkipped()
  }

  @Volatile
  private var listener: Listener? = null

  fun attach(newListener: Listener) {
    listener = newListener
  }

  fun detach(target: Listener) {
    if (listener === target) {
      listener = null
    }
  }

  fun hasNext(): Boolean = listener?.hasNext() == true
  fun hasPrevious(): Boolean = listener?.hasPrevious() == true
  fun requestNext() {
    listener?.onSkipToNext()
  }

  fun requestPrevious() {
    listener?.onSkipToPrevious()
  }

  suspend fun fetchSkipSegments(videoId: String): List<SkipSegment> {
    val active = listener ?: return emptyList()
    return runCatching { active.fetchSkipSegments(videoId) }.getOrDefault(emptyList())
  }

  fun notifySponsorSkipped() {
    listener?.onSponsorSkipped()
  }
}
