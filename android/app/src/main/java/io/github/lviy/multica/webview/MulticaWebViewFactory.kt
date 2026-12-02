package io.github.lviy.multica.webview

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Environment
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Toast

object MulticaWebViewFactory {

    @SuppressLint("SetJavaScriptEnabled")
    fun create(
        context: Context,
        pinchZoomEnabled: Boolean,
        webViewClient: MulticaWebViewClient,
        webChromeClient: MulticaWebChromeClient,
    ): WebView {
        return WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(Color.parseColor("#0E1117"))
            isFocusable = true
            isFocusableInTouchMode = true

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = true
                textZoom = 100
                setSupportZoom(pinchZoomEnabled)
                builtInZoomControls = pinchZoomEnabled
                displayZoomControls = false
                allowFileAccess = true
                allowContentAccess = true
                mediaPlaybackRequiresUserGesture = false
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                cacheMode = WebSettings.LOAD_DEFAULT
            }

            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(this, true)

            this.webViewClient = webViewClient
            this.webChromeClient = webChromeClient

            setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                enqueueDownload(context, url, userAgent, contentDisposition, mimeType)
            }
        }
    }

    fun applyRelayCookies(originUrl: String, cookies: List<String>) {
        if (cookies.isEmpty()) return
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookies.forEach { cookie ->
            cookieManager.setCookie(originUrl, cookie)
        }
        cookieManager.flush()
    }

    fun injectViewportScale(webView: WebView, spec: ViewportScaleSpec) {
        webView.settings.apply {
            setSupportZoom(spec.pinchZoomEnabled)
            builtInZoomControls = spec.pinchZoomEnabled
            displayZoomControls = false
            textZoom = 100
        }
        val script = ViewportScaleEngine.buildInjectionScript(spec)
        webView.evaluateJavascript(script, null)
    }

    private fun enqueueDownload(
        context: Context,
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimeType: String,
    ) {
        try {
            val uri = Uri.parse(url)
            if (uri.scheme != "http" && uri.scheme != "https") {
                Toast.makeText(context, "Unsupported download scheme", Toast.LENGTH_SHORT).show()
                return
            }
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val request = DownloadManager.Request(uri).apply {
                setMimeType(mimeType)
                val cookies = CookieManager.getInstance().getCookie(url)
                if (!cookies.isNullOrBlank()) {
                    addRequestHeader("Cookie", cookies)
                }
                if (userAgent.isNotBlank()) {
                    addRequestHeader("User-Agent", userAgent)
                }
                setTitle(fileName)
                setDescription("Downloading from Multica")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            }
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(request)
            Toast.makeText(context, "Downloading $fileName", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(
                context,
                "Download failed: ${e.message ?: "unknown error"}",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
}
