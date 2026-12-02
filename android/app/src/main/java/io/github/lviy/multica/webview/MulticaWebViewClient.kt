package io.github.lviy.multica.webview

import android.graphics.Bitmap
import android.net.Uri
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import io.github.lviy.multica.data.UrlNormalizer

class MulticaWebViewClient(
    private val allowedOriginsProvider: () -> Set<String>,
    private val isRelayActiveProvider: () -> Boolean,
    private val onInjectViewport: (WebView) -> Unit,
    private val onPageStartedCallback: () -> Unit,
    private val onPageFinishedCallback: (canGoBack: Boolean, canGoForward: Boolean) -> Unit,
    private val onMainFrameError: (String) -> Unit,
    private val onRelayAuthExpired: () -> Unit,
    private val onExternalUrl: (String) -> Unit,
    private val onPairingUri: (String) -> Unit,
) : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val uri = request?.url ?: return false
        return handleUri(uri)
    }

    private fun handleUri(uri: Uri): Boolean {
        val raw = uri.toString()
        val scheme = uri.scheme?.lowercase().orEmpty()

        if (scheme == "multica" && uri.host.equals("connect", ignoreCase = true)) {
            onPairingUri(raw)
            return true
        }

        if (scheme == "about" || scheme == "blob" || scheme == "data") {
            return false
        }

        if (scheme == "http" || scheme == "https") {
            val allowedOrigins = allowedOriginsProvider()
            val targetOrigin = UrlNormalizer.originOf(raw)
            if (targetOrigin != null && targetOrigin in allowedOrigins) {
                return false
            }
            onExternalUrl(raw)
            return true
        }

        // mailto:, tel:, intent:, etc.
        onExternalUrl(raw)
        return true
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        onPageStartedCallback()
    }

    override fun onPageCommitVisible(view: WebView?, url: String?) {
        super.onPageCommitVisible(view, url)
        if (view != null) {
            onInjectViewport(view)
        }
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        super.onPageFinished(view, url)
        if (view != null) {
            onInjectViewport(view)
            onPageFinishedCallback(view.canGoBack(), view.canGoForward())
        }
    }

    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
        super.doUpdateVisitedHistory(view, url, isReload)
        if (view != null) {
            onInjectViewport(view)
            onPageFinishedCallback(view.canGoBack(), view.canGoForward())
        }
    }

    override fun onReceivedError(
        view: WebView?,
        request: WebResourceRequest?,
        error: WebResourceError?,
    ) {
        super.onReceivedError(view, request, error)
        if (request?.isForMainFrame == true) {
            val desc = error?.description?.toString()?.takeIf { it.isNotBlank() }
                ?: "Connection failed"
            onMainFrameError(desc)
        }
    }

    override fun onReceivedHttpError(
        view: WebView?,
        request: WebResourceRequest?,
        errorResponse: WebResourceResponse?,
    ) {
        super.onReceivedHttpError(view, request, errorResponse)
        if (request?.isForMainFrame != true || errorResponse == null) return
        val statusCode = errorResponse.statusCode
        if (statusCode == 401 && isRelayActiveProvider()) {
            onRelayAuthExpired()
        } else if (statusCode >= 500) {
            onMainFrameError("Server returned HTTP $statusCode")
        }
    }
}
