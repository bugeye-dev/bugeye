package dev.bugeye.sample

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.bugeye.Bugeye
import dev.bugeye.events.EventDelivery
import dev.bugeye.okhttp.BugeyeInterceptor
import dev.bugeye.startup.LaunchMetric
import dev.bugeye.startup.LaunchTimer
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {

    private val client = OkHttpClient.Builder()
        .addInterceptor(BugeyeInterceptor())
        .build()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                SampleScreen(onFireRequest = ::fireRequest)
            }
        }
        LaunchTimer.markFullyDrawn(this, LaunchMetric.PRIMARY_CONTENT)
    }

    private fun fireRequest() {
        thread {
            runCatching {
                client.newCall(Request.Builder().url("https://httpbin.org/get").build())
                    .execute()
                    .use { it.body.string() }
            }.onFailure { Bugeye.logError(it) }
        }
    }
}

@Composable
private fun SampleScreen(onFireRequest: () -> Unit) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Bugeye sample", style = MaterialTheme.typography.headlineSmall)
        Button(onClick = onFireRequest) { Text("Fire request") }
        Button(
            onClick = {
                Bugeye.logEvent(
                    name = "button_tapped",
                    properties = mapOf("screen" to "sample", "count" to 1),
                    deliveries = listOf(EventDelivery("Console")),
                )
            },
        ) { Text("Log event") }
        Button(
            onClick = {
                try {
                    error("Sample failure")
                } catch (e: IllegalStateException) {
                    Bugeye.logError(e)
                }
            },
        ) { Text("Throw & log crash") }
        Button(onClick = { Bugeye.open(context) }) { Text("Open Bugeye") }
    }
}
