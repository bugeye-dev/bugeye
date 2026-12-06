package dev.bugeye.sample

import android.os.Bundle
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import dev.bugeye.webview.WebViewTracker

/** Loads a page in a tracked WebView, so the WebView trail gets a visit. */
class WebActivity : ComponentActivity() {

    private lateinit var webView: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        webView = WebView(this).apply {
            webViewClient = WebViewTracker.client()
            WebViewTracker.trackLoad(title = "Sample form", requestedUrl = PAGE, loadedUrl = PAGE, webView = this)
            loadUrl(PAGE)
        }
        setContent { AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize().systemBarsPadding()) }
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }

    private companion object {
        const val PAGE = "https://httpbin.org/forms/post"
    }
}
