package dev.bugeye.webview

import android.graphics.Bitmap
import android.util.Log
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.bugeye.core.Bugeye

/**
 * Helpers the host calls so the WebView trail can show what was handed to each page.
 * Every call is a no-op while Bugeye is not installed.
 */
object WebViewTracker {

    /** Opens a visit. Call it right before `loadUrl()`; later writes and navigations attach to it. */
    fun trackLoad(
        title: String,
        requestedUrl: String,
        loadedUrl: String,
        authToken: String = "",
        payload: String? = null,
        attributes: Map<String, String> = emptyMap(),
    ) {
        Bugeye.recordWebVisit(
            WebVisit(
                title = title,
                requestedUrl = requestedUrl,
                loadedUrl = loadedUrl,
                attributes = attributes,
                authToken = authToken,
                payload = payload,
            )
        )
    }

    /** Records a page navigation against the newest visit. */
    fun trackNavigation(url: String, phase: WebVisit.Phase) {
        Bugeye.recordWebNavigation(url, phase)
    }

    /** Records a `localStorage` write against the newest visit. */
    fun trackStorageWrite(key: String, value: String) {
        Bugeye.recordWebStorage(key, value)
    }

    /**
     * A [WebViewClient] that reports started, finished and history events, forwarding every call
     * to [delegate] when one is given.
     */
    fun client(delegate: WebViewClient = WebViewClient()): WebViewClient = object : WebViewClient() {
        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            url?.let { trackNavigation(it, WebVisit.Phase.STARTED) }
            delegate.onPageStarted(view, url, favicon)
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            url?.let { trackNavigation(it, WebVisit.Phase.FINISHED) }
            delegate.onPageFinished(view, url)
        }

        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            url?.let { trackNavigation(it, WebVisit.Phase.HISTORY) }
            delegate.doUpdateVisitedHistory(view, url, isReload)
        }
    }
}

/** Clears `localStorage` and records the clear in the trail. */
fun WebView.clearLocalStorageTracked() {
    // Reported here rather than at the call sites so every caller is covered.
    WebViewTracker.trackStorageWrite(WebVisit.CLEAR_KEY, "cleared")
    evaluateJavascript("localStorage.clear();") {
        Log.d("Bugeye", "localStorage cleared: $it")
    }
}

/** Writes [json] (a JSON expression) under [key] in `localStorage` and records the write in the trail. */
fun WebView.setLocalStorageTracked(json: String, key: String) {
    WebViewTracker.trackStorageWrite(key, json)
    evaluateJavascript("localStorage.setItem('$key', JSON.stringify($json));", null)
}
