package com.johnnp2010.musicnoad

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.ByteArrayInputStream

class MainActivity : AppCompatActivity() {

    private lateinit var webView: BackgroundWebView

    companion object {
        private const val HOME_URL = "https://music.youtube.com"
        private const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private val AD_HOST_MARKERS = listOf(
            "doubleclick.net",
            "googlesyndication.com",
            "googleadservices.com",
            "adservice.google.",
            "pagead2.googlesyndication.com",
            "tpc.googlesyndication.com",
            "fundingchoicesmessages.google.com"
        )

        private val AD_PATH_MARKERS = listOf(
            "/pagead/",
            "/ptracking",
            "/api/stats/ads",
            "/youtubei/v1/log_event",
            "/get_midroll_info"
        )

        private val AD_BLOCK_AND_BG_JS = """
            (function() {
              if (window.__musicNoAdInjected) return;
              window.__musicNoAdInjected = true;

              // Keep playback alive when screen locks or app is backgrounded
              try {
                Object.defineProperty(document, 'hidden', { get: () => false, configurable: true });
                Object.defineProperty(document, 'webkitHidden', { get: () => false, configurable: true });
                Object.defineProperty(document, 'visibilityState', { get: () => 'visible', configurable: true });
                Object.defineProperty(document, 'webkitVisibilityState', { get: () => 'visible', configurable: true });
                ['visibilitychange', 'webkitvisibilitychange', 'pagehide', 'freeze', 'blur'].forEach(function(evt) {
                  document.addEventListener(evt, function(e) { e.stopImmediatePropagation(); }, true);
                  window.addEventListener(evt, function(e) { e.stopImmediatePropagation(); }, true);
                });
              } catch (e) {}

              // Hide promo/upgrade banners and ad containers
              const style = document.createElement('style');
              style.textContent = `
                ytmusic-mealbar-promo-renderer,
                ytmusic-statement-banner-renderer,
                ytmusic-you-there-renderer,
                .ytp-ad-module,
                .ytp-ad-overlay-container,
                .ytp-ad-player-overlay,
                #player-ads,
                tp-yt-paper-dialog:has(ytmusic-mealbar-promo-renderer) {
                  display: none !important;
                }
              `;
              (document.head || document.documentElement).appendChild(style);

              // Auto-skip / mute any ad that slips through
              setInterval(function() {
                try {
                  const skipBtn = document.querySelector('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button');
                  if (skipBtn) skipBtn.click();

                  const player = document.querySelector('.html5-video-player');
                  const video = document.querySelector('video');
                  if (player && video && player.classList.contains('ad-showing')) {
                    video.muted = true;
                    if (isFinite(video.duration) && video.duration > 0) {
                      video.currentTime = video.duration;
                    }
                  }
                } catch (e) {}
              }, 400);
            })();
        """.trimIndent()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestNotificationPermissionIfNeeded()
        startBackgroundService()

        webView = BackgroundWebView(this).apply {
            setBackgroundColor(Color.parseColor("#060B14"))
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                userAgentString = MOBILE_UA
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                setSupportZoom(false)
            }

            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val uri = request?.url ?: return super.shouldInterceptRequest(view, request)
                    val host = uri.host?.lowercase().orEmpty()
                    val path = uri.path?.lowercase().orEmpty()
                    if (AD_HOST_MARKERS.any { host.contains(it) } ||
                        AD_PATH_MARKERS.any { path.contains(it) }
                    ) {
                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    view?.evaluateJavascript(AD_BLOCK_AND_BG_JS, null)
                }
            }
        }

        setContentView(webView)
        webView.loadUrl(HOME_URL)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    moveTaskToBack(true)
                }
            }
        })
    }

    private fun startBackgroundService() {
        val intent = Intent(this, MusicPlaybackService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        } catch (_: Exception) {
            // Ignore if foreground start is restricted until user interacts
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    100
                )
            }
        }
    }

    override fun onPause() {
        super.onPause()
        // Keep WebView timers and audio active when app goes to background or screen locks
        webView.onResume()
        webView.resumeTimers()
    }

    override fun onDestroy() {
        stopService(Intent(this, MusicPlaybackService::class.java))
        super.onDestroy()
    }
}
