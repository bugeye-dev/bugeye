package dev.bugeye.sample

import android.os.Bundle
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
        setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize().systemBarsPadding()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { finish() }) { Text("Back") }
                        Text("Tracked web view", style = MaterialTheme.typography.titleMedium)
                    }
                    AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
                }
            }
        }
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }

    private companion object {
        const val PAGE = "https://httpbin.org/forms/post"
    }
}
