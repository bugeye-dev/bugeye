package dev.bugeye.sample

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.bugeye.Bugeye
import dev.bugeye.crashes.ErrorOutcome
import dev.bugeye.events.EventDelivery
import dev.bugeye.okhttp.BugeyeInterceptor
import kotlin.concurrent.thread
import okhttp3.OkHttpClient
import okhttp3.Request

class MainActivity : ComponentActivity() {

    private val client = OkHttpClient.Builder()
        .addInterceptor(BugeyeInterceptor())
        .build()

    private var lastResult by mutableStateOf("No request yet")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                SampleScreen(lastResult = lastResult, onFetch = ::fetch)
            }
        }
        // Tells Bugeye, and Play Console, the first screen is ready.
        Bugeye.markFullyDrawn(this)
    }

    private fun fetch(url: String) {
        Bugeye.leaveBreadcrumb("fetch $url")
        thread {
            runCatching {
                client.newCall(Request.Builder().url(url).build()).execute().use { it.code to it.body.bytes().size }
            }.onSuccess { (code, size) ->
                runOnUiThread { lastResult = "${url.substringAfter("httpbin.org")} answered $code, $size bytes" }
            }.onFailure { error ->
                Bugeye.logError(error, ErrorOutcome.SUPPRESSED)
                runOnUiThread { lastResult = "Failed: ${error.message}" }
            }
        }
    }
}

@Composable
private fun SampleScreen(lastResult: String, onFetch: (String) -> Unit) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Bugeye sample", style = MaterialTheme.typography.headlineSmall)

        Section("Bugeye") {
            SampleButton("Open Bugeye") { Bugeye.open(context) }
            Text("Shake the device to open it too.", style = MaterialTheme.typography.bodySmall)
        }

        Section("Network") {
            SampleButton("Fire request") { onFetch("https://httpbin.org/get") }
            SampleButton("Error: 500") { onFetch("https://httpbin.org/status/500") }
            SampleButton("Redirect twice") { onFetch("https://httpbin.org/redirect/2") }
            SampleButton("Image (binary body)") { onFetch("https://httpbin.org/image/png") }
            // A pinned 2.8 MB file, over the 1 MiB capture limit, so the body shows as too large.
            SampleButton("Large body (2.8 MB)") {
                onFetch("https://cdn.jsdelivr.net/npm/@babel/standalone@7.23.5/babel.min.js")
            }
            // A pinned 0.9 MB JSON file, under the capture limit, to try formatting and Find on a big body.
            SampleButton("Large JSON (0.9 MB)") {
                onFetch("https://cdn.jsdelivr.net/npm/@iconify-json/carbon@1.1.27/icons.json")
            }
            Text(lastResult, style = MaterialTheme.typography.bodySmall)
        }

        Section("Analytics") {
            SampleButton("Log event") {
                Bugeye.logEvent(
                    name = "button_tapped",
                    properties = mapOf("screen" to "sample", "count" to 1),
                    deliveries = listOf(EventDelivery("Console")),
                )
            }
        }

        Section("Web") {
            SampleButton("Open a tracked web view") { context.startActivity(Intent(context, WebActivity::class.java)) }
        }

        Section("Images") {
            SampleButton("Show a hardware bitmap") { context.startActivity(Intent(context, ImageActivity::class.java)) }
        }

        Section("Crashes and freezes") {
            SampleButton("Leave breadcrumb") { Bugeye.leaveBreadcrumb("tapped the breadcrumb button") }
            SampleButton("Log error (reported)") {
                Bugeye.logError(IllegalStateException("Sample failure"), ErrorOutcome.REPORTED, "Sample failure")
            }
            SampleButton("Log error (suppressed)") {
                Bugeye.logError(
                    IllegalStateException("Sample failure"),
                    ErrorOutcome.SUPPRESSED,
                    "Swallowed on purpose",
                )
            }
            SampleButton("Freeze the main thread for 3 s") { Thread.sleep(3_000) }
            SampleButton("Crash the app (uncaught)") {
                // Reopen the app afterwards: the crash shows up as uncaught.
                Handler(Looper.getMainLooper()).post {
                    throw IllegalStateException("Sample uncaught crash")
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        content()
    }
}

@Composable
private fun SampleButton(label: String, onClick: () -> Unit) {
    Button(onClick = onClick) { Text(label) }
}
