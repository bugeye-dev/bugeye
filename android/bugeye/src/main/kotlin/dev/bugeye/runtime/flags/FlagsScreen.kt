package dev.bugeye.runtime.flags

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.bugeye.flags.Flag
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.HGap
import dev.bugeye.runtime.theme.ReadOnlyNotice
import dev.bugeye.runtime.theme.SubtitleText
import dev.bugeye.runtime.theme.TitleText
import dev.bugeye.runtime.theme.VGap

@Composable
internal fun FlagsScreen() {
    val store = BugeyeHub.instance?.flagBoard
    if (store == null) {
        CaptionText(text = "Bugeye not running", color = FfOnSurfaceMuted, modifier = Modifier.padding(20.dp))
        return
    }

    val overrides by store.overrides.collectAsState()
    val flags by store.registered.collectAsState()
    val readOnlyReason by store.readOnlyReason.collectAsState()

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            TitleText(text = "Flags", color = FfOnSurface)
            CaptionText(
                text = "Switch in-progress features on for this device. Applies immediately; saved across restarts.",
                color = FfOnSurfaceMuted,
            )
        }
        ReadOnlyNotice(readOnlyReason)
        VGap.H8()

        if (flags.isEmpty()) {
            CaptionText(
                text = "No flags registered. Call Bugeye.registerFlags(...) from your app.",
                color = FfOnSurfaceMuted,
                modifier = Modifier.padding(20.dp),
            )
        }
        flags.forEach { flag ->
            FlagRow(
                flag = flag,
                isEnabled = store.isEnabled(flag, overrides),
                onToggle = { store.set(flag, it) },
            )
            VGap.H12()
        }
        VGap.H24()
    }
}

@Composable
private fun FlagRow(flag: Flag, isEnabled: Boolean, onToggle: (Boolean) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        shape = RoundedCornerShape(12.dp),
        color = FfCard,
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                SubtitleText(text = flag.title, color = FfOnSurface)
                VGap.H4()
                CaptionText(text = flag.description, color = FfOnSurfaceMuted)
            }
            HGap.W12()
            Switch(
                checked = isEnabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = FfOnAccent,
                    checkedTrackColor = FfAccent,
                ),
            )
        }
    }
}

private val FfCard: Color get() = BugeyeTheme.surfaceRaised
private val FfOnSurface: Color get() = BugeyeTheme.textPrimary
private val FfOnSurfaceMuted: Color get() = BugeyeTheme.textSecondary
private val FfAccent: Color get() = BugeyeTheme.accent
private val FfOnAccent: Color get() = BugeyeTheme.onAccent