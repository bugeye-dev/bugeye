@file:OptIn(ExperimentalBugeyeApi::class)

package dev.bugeye.sample

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.bugeye.ExperimentalBugeyeApi
import dev.bugeye.tools.BugeyeScreenScope
import dev.bugeye.tools.BugeyeScreens

internal fun registerDebugScreens() {
    BugeyeScreens.register(id = "palette", title = "Colour palette", section = "Design") { scope ->
        MaterialTheme { Palette(scope) }
    }
}

private val swatches = listOf(
    "Teal" to 0xFF2DD4BF,
    "Indigo" to 0xFF4F46E5,
    "Amber" to 0xFFF59E0B,
    "Rose" to 0xFFE11D48,
    "Slate" to 0xFF334155,
)

@Composable
private fun Palette(scope: BugeyeScreenScope) {
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Tap a colour to see its hex.", style = MaterialTheme.typography.bodyMedium)
            swatches.forEach { (name, argb) ->
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { scope.showMessage("$name #%06X".format(argb and 0xFFFFFF)) }
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(Color(argb)))
                    Text(name, style = MaterialTheme.typography.titleMedium)
                }
            }
            Box(Modifier.height(8.dp))
        }
    }
}
