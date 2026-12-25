package com.ktlandrop.companion.tools

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.ktlandrop.companion.ui.KTLanDropTheme

class WebToolActivity : ComponentActivity() {

    private var webViewRef: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val targetUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "网页工具" }
        val cfClientId = intent.getStringExtra(EXTRA_CF_ID).orEmpty()
        val cfClientSecret = intent.getStringExtra(EXTRA_CF_SECRET).orEmpty()
        val targetHost = runCatching { Uri.parse(targetUrl).host.orEmpty() }.getOrDefault("")

        if (targetUrl.isBlank()) {
            finish()
            return
        }

        val cfHeaders: Map<String, String> = if (cfClientId.isNotBlank() && cfClientSecret.isNotBlank()) {
            mapOf(
                "CF-Access-Client-Id" to cfClientId,
                "CF-Access-Client-Secret" to cfClientSecret
            )
        } else {
            emptyMap()
        }

        setContent {
            KTLanDropTheme {
                var progress by remember { mutableIntStateOf(0) }
                var pageTitle by remember { mutableStateOf(title) }

                BackHandler {
                    val wv = webViewRef
                    if (wv != null && wv.canGoBack()) {
                        wv.goBack()
                    } else {
                        finish()
                    }
                }

                Column(modifier = Modifier.fillMaxSize()) {
                    Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .statusBarsPadding()
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = { finish() }) {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "关闭")
                                }
                                Text(
                                    text = pageTitle,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { webViewRef?.reload() }) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新")
                                }
                            }
                            if (progress in 1..99) {
                                LinearProgressIndicator(
                                    progress = { progress / 100f },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }

                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                webViewRef = this
                                val cm = CookieManager.getInstance()
                                cm.setAcceptCookie(true)
                                cm.setAcceptThirdPartyCookies(this, true)

                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                settings.useWideViewPort = true
                                settings.loadWithOverviewMode = true
                                settings.setSupportZoom(true)
                                settings.builtInZoomControls = true
                                settings.displayZoomControls = false
                                // Use standard Chrome Mobile UA without "; wv" token so Cloudflare Access / Turnstile accepts it smoothly
                                settings.userAgentString = settings.userAgentString.replace("; wv)", ")")

                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        progress = newProgress
                                    }

                                    override fun onReceivedTitle(view: WebView?, receivedTitle: String?) {
                                        if (!receivedTitle.isNullOrBlank()) {
                                            pageTitle = receivedTitle
                                        }
                                    }
                                }

                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val uri = request?.url ?: return false
                                        if (cfHeaders.isNotEmpty() &&
                                            targetHost.isNotBlank() &&
                                            uri.host.equals(targetHost, ignoreCase = true)
                                        ) {
                                            view?.loadUrl(uri.toString(), cfHeaders)
                                            return true
                                        }
                                        return false
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        CookieManager.getInstance().flush()
                                    }
                                }

                                if (cfHeaders.isNotEmpty()) {
                                    loadUrl(targetUrl, cfHeaders)
                                } else {
                                    loadUrl(targetUrl)
                                }
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        CookieManager.getInstance().flush()
        webViewRef?.destroy()
        webViewRef = null
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_URL = "extra_url"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_CF_ID = "extra_cf_id"
        private const val EXTRA_CF_SECRET = "extra_cf_secret"

        fun launch(
            context: Context,
            url: String,
            title: String,
            cfClientId: String = "",
            cfClientSecret: String = ""
        ) {
            // When no CF Service Token is configured, use Chrome Custom Tabs:
            // - 100% Chrome engine speed (HTTP/3, GPU)
            // - Automatically shares Chrome's existing Cloudflare Access login cookies (no re-login!)
            // - Hides URL bar on scroll and returns cleanly to KTLanDrop on back/close
            if (cfClientId.isBlank() || cfClientSecret.isBlank()) {
                val opened = runCatching {
                    val customTabsIntent = CustomTabsIntent.Builder()
                        .setShowTitle(true)
                        .setUrlBarHidingEnabled(true)
                        .build()
                    customTabsIntent.launchUrl(context, Uri.parse(url))
                    true
                }.getOrDefault(false)
                if (opened) return
            }

            context.startActivity(
                Intent(context, WebToolActivity::class.java).apply {
                    putExtra(EXTRA_URL, url)
                    putExtra(EXTRA_TITLE, title)
                    putExtra(EXTRA_CF_ID, cfClientId)
                    putExtra(EXTRA_CF_SECRET, cfClientSecret)
                }
            )
        }
    }
}
