package dev.bugeye.webview

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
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
    @JvmStatic
    @JvmOverloads
    public fun trackLoad(
        title: String,
        requestedUrl: String,
        loadedUrl: String,
        authToken: String = "",
        payload: String? = null,
        attributes: Map<String, String> = emptyMap(),
    ) {
        Bugeye.recordWebVisit(title, requestedUrl, loadedUrl, authToken, payload, attributes)
    }

    internal fun trackNavigation(url: String, phase: NavigationPhase) {
        Bugeye.recordWebNavigation(url, phase)
    }

    internal fun trackStorageWrite(key: String, value: String) {
        Bugeye.recordWebStorage(key, value)
    }

    /**
     * A [WebViewClient] that reports started, finished and history events, forwarding every
     * overridable callback to [delegate] and returning its results.
     */
    @JvmStatic
    @JvmOverloads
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
        url?.let { WebViewTracker.trackNavigation(it, NavigationPhase.STARTED) }
        delegate.onPageStarted(view, url, favicon)
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        url?.let { WebViewTracker.trackNavigation(it, NavigationPhase.FINISHED) }
        delegate.onPageFinished(view, url)
    }

    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
        url?.let { WebViewTracker.trackNavigation(it, NavigationPhase.HISTORY_UPDATED) }
        delegate.doUpdateVisitedHistory(view, url, isReload)
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean =
        delegate.shouldOverrideUrlLoading(view, request).also { handled ->
            trackIfExternal(request?.url?.toString(), handled)
        }

    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean =
        delegate.shouldOverrideUrlLoading(view, url).also { handled -> trackIfExternal(url, handled) }

    private fun trackIfExternal(url: String?, handled: Boolean) {
        if (url != null && opensOutsideTheWebView(url, handled)) {
            WebViewTracker.trackNavigation(url, NavigationPhase.OPENED_EXTERNALLY)
        }
    }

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
        url?.let { WebViewTracker.trackNavigation(it, NavigationPhase.COMMITTED) }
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

private val WEB_SCHEMES = setOf("http", "https", "about", "file", "data", "javascript", "blob", "content")

/**
 * Whether a navigation the host took over (the client returned true) left the WebView for another
 * app. A web URL the host handled could be a block or a custom tab, which the client cannot tell
 * apart, so only other schemes (`mailto:`, `tel:`, `intent:`, app links) count.
 */
internal fun opensOutsideTheWebView(url: String, handled: Boolean): Boolean {
    if (!handled) return false
    val scheme = url.substringBefore(':', missingDelimiterValue = "").lowercase()
    return scheme.isNotEmpty() && scheme !in WEB_SCHEMES
}

/** Clears `localStorage` and records the clear in the trail. Safe to call from any thread. */
public fun WebView.clearLocalStorageTracked() {
    // Reported here rather than at the call sites so every caller is covered.
    Bugeye.recordWebStorageCleared()
    val webView = this
    MainThread.android.run {
        webView.evaluateJavascript("localStorage.clear();") {
            Log.d("Bugeye", "localStorage cleared: $it")
        }
    }
}

/**
 * Writes [json] under [key] in `localStorage` and records the write in the trail. [json] is parsed
 * as JSON and re-serialised; text that is not valid JSON is stored as a plain string.
 *
 * WebView calls must run on the main thread: when called from another thread the write is posted
 * there. [onResult] is called on the main thread once the page has answered, with `true` when the
 * value was stored, or with `false` and the reason when it was not. The write fails on
 * `about:blank` (and on any page where `localStorage` may not be touched) and when DOM storage is
 * disabled (`WebSettings.setDomStorageEnabled(false)`); the trail records the attempt either way.
 */
@JvmOverloads
public fun WebView.setLocalStorageTracked(
    json: String,
    key: String,
    onResult: ((success: Boolean, message: String?) -> Unit)? = null,
) {
    val webView = this
    writeLocalStorage(
        main = MainThread.android,
        evaluator = { script, callback -> webView.evaluateJavascript(script, callback) },
        key = key,
        json = json,
        onResult = onResult,
    )
}

/** Where WebView calls must run; a seam so the main-thread rule is testable without Android. */
internal class MainThread(private val isCurrent: () -> Boolean, private val post: (Runnable) -> Unit) {

    /** Runs [block] now when already on the main thread, otherwise posts it. */
    fun run(block: () -> Unit) {
        if (isCurrent()) block() else post(Runnable(block))
    }

    companion object {
        val android: MainThread by lazy {
            val looper = Looper.getMainLooper()
            val handler = Handler(looper)
            MainThread(isCurrent = { Looper.myLooper() == looper }, post = { handler.post(it) })
        }
    }
}

internal fun interface ScriptEvaluator {
    fun evaluate(script: String, callback: (String?) -> Unit)
}

internal fun writeLocalStorage(
    main: MainThread,
    evaluator: ScriptEvaluator,
    key: String,
    json: String,
    onResult: ((success: Boolean, message: String?) -> Unit)?,
) {
    WebViewTracker.trackStorageWrite(key, json)
    main.run {
        evaluator.evaluate(localStorageSetScript(key, json)) { raw ->
            if (onResult != null) {
                val (success, message) = parseStorageResult(raw)
                onResult(success, message)
            }
        }
    }
}

/**
 * Reads what [localStorageSetScript] returned: `evaluateJavascript` hands over the result as JSON,
 * so a string comes back quoted; `null` means the script did not run to its end.
 */
internal fun parseStorageResult(raw: String?): Pair<Boolean, String?> {
    val text = raw?.takeIf { it != "null" }
        ?.let { runCatching { JSONObject("{\"v\":$it}").optString("v") }.getOrNull() }
        ?: return false to "The page did not run the script"
    return if (text == STORAGE_OK) true to null else false to text.removePrefix(STORAGE_ERROR_PREFIX)
}

private const val STORAGE_OK = "ok"
private const val STORAGE_ERROR_PREFIX = "error: "

/**
 * Script that stores [json] under [key] and returns `ok`, or `error: <reason>` when the page
 * refuses (`about:blank`, DOM storage disabled, quota). Both arguments travel as quoted JS string
 * literals, so neither can break out of the script.
 */
internal fun localStorageSetScript(key: String, json: String): String {
    val quotedKey = JSONObject.quote(key)
    val quotedJson = JSONObject.quote(json)
    return "(function(){var v=$quotedJson;try{v=JSON.parse(v)}catch(e){}" +
        "try{localStorage.setItem($quotedKey,JSON.stringify(v));return\"$STORAGE_OK\"}" +
        "catch(e){return\"$STORAGE_ERROR_PREFIX\"+e}})();"
}
