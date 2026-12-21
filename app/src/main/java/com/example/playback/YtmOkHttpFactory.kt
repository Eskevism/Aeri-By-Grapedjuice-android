package com.example.playback

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp builder for ExoPlayer so stream downloads always match the proxy
 * used by `ytm-core` and mirror upstream `stream.rs` network resilience:
 * - per-stream `User-Agent` matching the resolving client
 * - `second_host` failover (`&mn=a,b` query or `/mn/a,b/` HLS path)
 */
object YtmOkHttpFactory {
  private const val CONNECT_TIMEOUT_SEC = 15L
  private const val READ_TIMEOUT_SEC = 30L
  const val DEFAULT_VISIONOS_UA =
    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"

  @Volatile
  private var activeUserAgent: String = DEFAULT_VISIONOS_UA

  fun setActiveUserAgent(userAgent: String) {
    if (userAgent.isNotBlank()) activeUserAgent = userAgent
  }

  fun build(proxyUrl: String? = null): OkHttpClient {
    val builder = OkHttpClient.Builder()
      .connectTimeout(CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
      .readTimeout(READ_TIMEOUT_SEC, TimeUnit.SECONDS)
      .retryOnConnectionFailure(true)
      .addInterceptor(GooglevideoInterceptor { activeUserAgent })

    parseProxy(proxyUrl)?.let { builder.proxy(it) }
    return builder.build()
  }

  private fun parseProxy(raw: String?): Proxy? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    return runCatching {
      val uri = URI(trimmed)
      val host = uri.host ?: return null
      val port = if (uri.port > 0) uri.port else when (uri.scheme?.lowercase()) {
        "socks5", "socks5h" -> 1080
        "https" -> 443
        else -> 8080
      }
      val type = if (uri.scheme?.lowercase()?.startsWith("socks") == true) {
        Proxy.Type.SOCKS
      } else {
        Proxy.Type.HTTP
      }
      Proxy(type, InetSocketAddress.createUnresolved(host, port))
    }.getOrNull()
  }

  /**
   * Computes GoogleVideo failover CDN host from `fvip` and second `mn` entry,
   * mirroring upstream `stream::second_host`.
   */
  fun secondHost(url: HttpUrl): HttpUrl? {
    if (!url.host.endsWith(".googlevideo.com")) return null
    val fvip = url.queryParameter("fvip")
      ?: pathParam(url.encodedPath, "fvip")
      ?: return null
    val mnList = (url.queryParameter("mn") ?: pathParam(url.encodedPath, "mn"))
      ?.split(',')
      ?.filter { it.isNotBlank() }
      ?: return null
    if (mnList.size < 2) return null
    val altHost = "rr${fvip}---${mnList[1]}.googlevideo.com"
    if (altHost == url.host) return null
    return url.newBuilder().host(altHost).build()
  }

  private fun pathParam(path: String, key: String): String? {
    val segments = path.split('/')
    val idx = segments.indexOf(key)
    return if (idx >= 0 && idx + 1 < segments.size) segments[idx + 1] else null
  }
}

private class GooglevideoInterceptor(
  private val userAgentProvider: () -> String,
) : Interceptor {
  override fun intercept(chain: Interceptor.Chain): Response {
    val request = chain.request().newBuilder()
      .header("User-Agent", userAgentProvider())
      .build()
    val response = chain.proceed(request)
    if (response.code == 403 || response.code >= 500) {
      val fallback = YtmOkHttpFactory.secondHost(request.url)
      if (fallback != null) {
        response.close()
        val retry = request.newBuilder().url(fallback).build()
        return chain.proceed(retry)
      }
    }
    return response
  }
}
