package dev.bugeye.runtime.events

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bugeye.Bugeye
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.IconTile
import dev.bugeye.runtime.theme.ListCard
import dev.bugeye.runtime.theme.ListRow
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.ToneKind

@Composable
internal fun GlobalPropertiesCard(count: Int, onClick: () -> Unit) {
    ListCard {
        ListRow(
            title = "Global properties",
            subtitle = "${counted(count, "property", "properties")} merged onto every event",
            leading = { IconTile(Symbol.Public, ToneKind.Violet) },
            divider = false,
            onClick = onClick,
        )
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
        modifier = Modifier.fillMaxSize().verticalScroll(
            rememberScrollState(),
        ).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BugeyeText(
            "Global properties currently registered. The SDK merges these onto every event after capture, " +
                "so they are not shown on individual events.",
            BugeyeType.supporting,
            color = LogOnSurfaceMuted,
            overflow = TextOverflow.Visible,
        )
        if (properties.isEmpty()) {
            LogEmptyState("No global properties", "They register after login / profile load and appear here.")
            return
        }
        LogSection(
            "Properties (${properties.size})",
            action = {
                LogActionButton("Copy JSON") {
                    clipboard.setText(AnnotatedString(properties.toShareableJson()))
                    Toast.makeText(context, "Global properties JSON copied", Toast.LENGTH_SHORT).show()
                }
            },
        ) {
            properties.toSortedMap().forEach { (k, v) -> LogTypedValue(k, v) }
        }
    }
}
