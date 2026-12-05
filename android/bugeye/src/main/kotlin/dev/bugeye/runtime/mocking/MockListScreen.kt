package dev.bugeye.runtime.mocking

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.SubtitleText
import dev.bugeye.runtime.theme.TitleText
import dev.bugeye.runtime.theme.VGap

@Composable
internal fun MockListScreen(onEdit: (String?) -> Unit) {
    val store = BugeyeHub.instance?.mockBook
    if (store == null) {
        MockEmptyState("Bugeye not running", "The controller did not register.")
        return
    }

    val rules by store.rules.collectAsState()

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TitleText(text = "Mock rules", color = MockOnSurface, modifier = Modifier.weight(1f))
            TextButton(onClick = { onEdit(null) }) {
                CaptionText(text = "New rule", color = MockAccent)
            }
        }
        CaptionText(
            text = "The first enabled rule that matches wins. Matching calls never reach the network.",
            color = MockOnSurfaceMuted,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        VGap.H8()

        if (rules.isEmpty()) {
            MockEmptyState(
                "No mock rules",
                "Create one here, or open a captured call and tap \"Mock this call\".",
            )
            return
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(rules, key = { it.id }) { rule ->
                MockRuleRow(
                    rule = rule,
                    onToggle = { store.setEnabled(rule.id, it) },
                    onClick = { onEdit(rule.id) },
                    onDelete = { store.delete(rule.id) },
                )
            }
        }
    }
}

@Composable
private fun MockRuleRow(
    rule: MockRule,
    onToggle: (Boolean) -> Unit,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MockCard,
    ) {
        Column(modifier = Modifier.clickable(onClick = onClick).padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SubtitleText(
                    text = rule.label.ifBlank { rule.pattern },
                    color = MockOnSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = rule.enabled, onCheckedChange = onToggle)
            }
            VGap.H4()
            CaptionText(
                text = buildString {
                    append(rule.method ?: "ANY")
                    append("  ·  ${rule.matchType.name.lowercase()}: ${rule.pattern}")
                },
                color = MockOnSurfaceMuted,
            )
            VGap.H4()
            Row(verticalAlignment = Alignment.CenterVertically) {
                CaptionText(
                    text = rule.failWithError?.let { "fails: $it" }
                        ?: "→ ${rule.responseCode}  ·  ${rule.delayMillis} ms delay",
                    color = if (rule.failWithError != null) MockError else MockSuccess,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDelete) {
                    CaptionText(text = "Delete", color = MockError)
                }
            }
        }
    }
}
