package dev.bugeye.runtime.events

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.SubtitleText
import dev.bugeye.runtime.theme.TitleText
import dev.bugeye.runtime.theme.VGap

@Composable
internal fun GlobalPropertiesCard(count: Int, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = LogCard,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                SubtitleText(text = "Global properties", color = LogOnSurface)
                VGap.H4()
                CaptionText(
                    text = "$count global properties merged onto every event",
                    color = LogOnSurfaceMuted,
                )
            }
            SubtitleText(text = "›", color = LogAccent)
        }
    }
}

@Composable
internal fun GlobalPropertiesScreen() {
    val store = BugeyeHub.instance?.globalProperties
    if (store == null) {
        LogEmptyState("Bugeye not running", "The controller did not register.")
        return
    }

    val properties by store.properties.collectAsState()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TitleText(
                text = "Global properties",
                color = LogOnSurface,
                modifier = Modifier.weight(1f),
            )
            LogActionButton("Copy JSON") {
                clipboard.setText(AnnotatedString(properties.toShareableJson()))
                Toast.makeText(context, "Global properties JSON copied", Toast.LENGTH_SHORT).show()
            }
        }
        VGap.H4()
        CaptionText(
            text = "Global properties currently registered. The SDK merges these onto " +
                "every event after capture, so they are not shown on individual events.",
            color = LogOnSurfaceMuted,
        )
        VGap.H16()

        if (properties.isEmpty()) {
            LogEmptyState(
                "No global properties",
                "They register after login / profile load and appear here.",
            )
            return
        }

        LogSection("Properties (${properties.size})") {
            properties.toSortedMap().forEach { (k, v) -> LogKeyValue(k, v.displayText()) }
        }
        VGap.H24()
    }
}
