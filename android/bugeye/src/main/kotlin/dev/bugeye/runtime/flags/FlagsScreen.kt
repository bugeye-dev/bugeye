package dev.bugeye.runtime.flags

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bugeye.Bugeye
import dev.bugeye.flags.Flag
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.theme.BugeyeSwitch
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.EmptyState
import dev.bugeye.runtime.theme.ListCard
import dev.bugeye.runtime.theme.ListRow
import dev.bugeye.runtime.theme.ReadOnlyNotice
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.ToneKind

@Composable
internal fun FlagsScreen() {
    val store = BugeyeHub.instance?.flagBoard
    if (store == null) {
        EmptyState(Symbol.Error, "Bugeye not running", "The controller did not register.", tone = ToneKind.Danger)
        return
    }

    val overrides by store.overrides.collectAsState()
    val flags by store.registered.collectAsState()
    val readOnlyReason by store.readOnlyReason.collectAsState()

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(
            rememberScrollState(),
        ).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BugeyeText(
            "Switch in-progress features on for this device. Applies immediately; saved across restarts.",
            BugeyeType.supporting,
            color = BugeyeTheme.colors.textSecondary,
            overflow = TextOverflow.Visible,
        )
        ReadOnlyNotice(readOnlyReason, modifier = Modifier.padding(horizontal = 0.dp))
        if (flags.isEmpty()) {
            EmptyState(Symbol.Flag, "No flags registered", "Call Bugeye.registerFlags(...) from your app.")
        } else {
            ListCard {
                flags.forEachIndexed { index, flag ->
                    ListRow(
                        title = flag.title,
                        subtitle = flag.summary.ifBlank { null },
                        trailing = {
                            BugeyeSwitch(checked = store.isEnabled(flag, overrides), onCheckedChange = {
                                store.set(flag, it)
                            })
                        },
                        chevron = false,
                        divider = index < flags.lastIndex,
                    )
                }
            }
        }
    }
}
