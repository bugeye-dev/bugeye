@file:JvmName("WebViewStorage")

package dev.bugeye.webview

import android.util.Log
import android.webkit.WebView
import dev.bugeye.Bugeye

/** Clears `localStorage` and records the clear. Safe to call from any thread. */
public fun WebView.clearLocalStorageTracked() {
    val webView = this
    Bugeye.recordWebStorageCleared(webView)
    MainThread.android.run {
        webView.evaluateJavascript("localStorage.clear();") {
            Log.d("Bugeye", "localStorage cleared: $it")
        }
    }
}

/**
 * Writes [json] under [key] in `localStorage` and records it. Non-JSON text is stored as a string.
 * Posts to the main thread. [onResult] gets `false` on `about:blank` or with DOM storage off.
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
        view = webView,
        key = key,
        json = json,
        onResult = onResult,
    )
}

/**
 * Records a `localStorage` write your app already made, without running any script. JSON shows
 * formatted, anything else as text. Safe to call from any thread.
 */
public fun WebView.recordLocalStorageWrite(key: String, value: String) {
    WebViewTracker.trackStorageWrite(this, key, value)
}
