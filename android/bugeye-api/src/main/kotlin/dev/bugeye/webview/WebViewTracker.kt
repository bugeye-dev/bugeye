package dev.bugeye.webview

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Message
import android.util.Log
import android.view.KeyEvent
import android.webkit.ClientCertRequest
import android.webkit.HttpAuthHandler
import android.webkit.RenderProcessGoneDetail
import android.webkit.SafeBrowsingResponse
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.bugeye.Bugeye
import org.json.JSONObject

/**
 * Helpers the host calls so the WebView trail can show what was handed to each page.
 * Every call is a no-op in a build without the runtime.
 */
public object WebViewTracker {

    /** Opens a visit. Call it right before `loadUrl()`; later writes and navigations attach to it. */
    public fun trackLoad(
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
    public fun trackNavigation(url: String, phase: WebVisit.Phase) {
        Bugeye.recordWebNavigation(url, phase)
    }

    /** Records a `localStorage` write against the newest visit. */
    public fun trackStorageWrite(key: String, value: String) {
        Bugeye.recordWebStorage(key, value)
    }

    /**
     * A [WebViewClient] that reports started, finished and history events, forwarding every
     * overridable callback to [delegate] and returning its results.
     */
    public fun client(delegate: WebViewClient = WebViewClient()): WebViewClient =
        TrackingWebViewClient(delegate)
}

/**
 * Forwards every [WebViewClient] callback so a host's own client keeps all of its behaviour;
 * only the navigation callbacks are observed on the way through.
 */
@Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
// The platform calls each override only on the API level that introduced it, so the delegate calls
// below never run on an older device.
@SuppressLint("NewApi")
internal class TrackingWebViewClient(private val delegate: WebViewClient) : WebViewClient() {

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        url?.let { WebViewTracker.trackNavigation(it, WebVisit.Phase.STARTED) }
        delegate.onPageStarted(view, url, favicon)
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        url?.let { WebViewTracker.trackNavigation(it, WebVisit.Phase.FINISHED) }
        delegate.onPageFinished(view, url)
    }

    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
        url?.let { WebViewTracker.trackNavigation(it, WebVisit.Phase.HISTORY) }
        delegate.doUpdateVisitedHistory(view, url, isReload)
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean =
        delegate.shouldOverrideUrlLoading(view, request)

    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean =
        delegate.shouldOverrideUrlLoading(view, url)

    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
        delegate.shouldInterceptRequest(view, request)

    override fun shouldInterceptRequest(view: WebView?, url: String?): WebResourceResponse? =
        delegate.shouldInterceptRequest(view, url)

    override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
        delegate.onReceivedError(view, request, error)
    }

    override fun onReceivedError(view: WebView?, errorCode: Int, description: String?, failingUrl: String?) {
        delegate.onReceivedError(view, errorCode, description, failingUrl)
    }

    override fun onReceivedHttpError(
        view: WebView?,
        request: WebResourceRequest?,
        errorResponse: WebResourceResponse?,
    ) {
        delegate.onReceivedHttpError(view, request, errorResponse)
    }

    override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
        delegate.onReceivedSslError(view, handler, error)
    }

    override fun onReceivedHttpAuthRequest(
        view: WebView?,
        handler: HttpAuthHandler?,
        host: String?,
        realm: String?,
    ) {
        delegate.onReceivedHttpAuthRequest(view, handler, host, realm)
    }

    override fun onReceivedClientCertRequest(view: WebView?, request: ClientCertRequest?) {
        delegate.onReceivedClientCertRequest(view, request)
    }

    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean =
        delegate.onRenderProcessGone(view, detail)

    override fun onPageCommitVisible(view: WebView?, url: String?) {
        delegate.onPageCommitVisible(view, url)
    }

    override fun onLoadResource(view: WebView?, url: String?) {
        delegate.onLoadResource(view, url)
    }

    override fun onFormResubmission(view: WebView?, dontResend: Message?, resend: Message?) {
        delegate.onFormResubmission(view, dontResend, resend)
    }

    override fun onScaleChanged(view: WebView?, oldScale: Float, newScale: Float) {
        delegate.onScaleChanged(view, oldScale, newScale)
    }

    override fun shouldOverrideKeyEvent(view: WebView?, event: KeyEvent?): Boolean =
        delegate.shouldOverrideKeyEvent(view, event)

    override fun onUnhandledKeyEvent(view: WebView?, event: KeyEvent?) {
        delegate.onUnhandledKeyEvent(view, event)
    }

    override fun onReceivedLoginRequest(view: WebView?, realm: String?, account: String?, args: String?) {
        delegate.onReceivedLoginRequest(view, realm, account, args)
    }

    override fun onSafeBrowsingHit(
        view: WebView?,
        request: WebResourceRequest?,
        threatType: Int,
        callback: SafeBrowsingResponse?,
    ) {
        delegate.onSafeBrowsingHit(view, request, threatType, callback)
    }

    override fun onTooManyRedirects(view: WebView?, cancelMsg: Message?, continueMsg: Message?) {
        delegate.onTooManyRedirects(view, cancelMsg, continueMsg)
    }
}

/** Clears `localStorage` and records the clear in the trail. */
public fun WebView.clearLocalStorageTracked() {
    // Reported here rather than at the call sites so every caller is covered.
    WebViewTracker.trackStorageWrite(WebVisit.CLEAR_KEY, "cleared")
    evaluateJavascript("localStorage.clear();") {
        Log.d("Bugeye", "localStorage cleared: $it")
    }
}

/**
 * Writes [json] under [key] in `localStorage` and records the write in the trail. [json] is parsed
 * as JSON and re-serialised; text that is not valid JSON is stored as a plain string.
 */
public fun WebView.setLocalStorageTracked(json: String, key: String) {
    WebViewTracker.trackStorageWrite(key, json)
    evaluateJavascript(localStorageSetScript(key, json), null)
}

/**
 * Script that stores [json] under [key]. Both arguments travel as quoted JS string literals, so
 * neither can break out of the script.
 */
internal fun localStorageSetScript(key: String, json: String): String {
    val quotedKey = JSONObject.quote(key)
    val quotedJson = JSONObject.quote(json)
    return "(function(){var v=$quotedJson;try{v=JSON.parse(v)}catch(e){}" +
        "localStorage.setItem($quotedKey,JSON.stringify(v));})();"
}
