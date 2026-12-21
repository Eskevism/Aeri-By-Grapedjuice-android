package com.example.auth

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

private const val YTM_ORIGIN = "https://music.youtube.com/"
private const val GOOGLE_LOGIN_URL =
  "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F"

/**
 * Android replacement for desktop `login.rs` (`tao`/`wry` subprocess).
 * Loads Google ServiceLogin, watches for `SAPISID` on `https://music.youtube.com/`,
 * passes the cookie header to Rust/Keystore, then immediately wipes WebView cookies
 * to match upstream `login::forget` and avoid stale-cookie revocations.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GoogleSignInWebView(
  modifier: Modifier = Modifier,
  onCookieCaptured: (String) -> Unit,
) {
  val captured = remember { mutableStateOf(false) }

  DisposableEffect(Unit) {
    onDispose {
      wipeWebViewCookies()
    }
  }

  AndroidView(
    modifier = modifier,
    factory = { context ->
      val cookieManager = CookieManager.getInstance()
      cookieManager.setAcceptCookie(true)
      WebView(context).apply {
        cookieManager.setAcceptThirdPartyCookies(this, true)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        webViewClient = object : WebViewClient() {
          override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?,
          ): Boolean = false

          override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            if (captured.value) return
            if (url?.startsWith(YTM_ORIGIN) == true) {
              val cookie = cookieManager.getCookie(YTM_ORIGIN).orEmpty()
              if (cookie.contains("SAPISID=")) {
                captured.value = true
                wipeWebViewCookies()
                onCookieCaptured(cookie)
              }
            }
          }
        }
        loadUrl(GOOGLE_LOGIN_URL)
      }
    },
  )
}

fun wipeWebViewCookies() {
  runCatching {
    val cm = CookieManager.getInstance()
    cm.removeAllCookies(null)
    cm.flush()
  }
}
