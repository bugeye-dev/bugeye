package dev.bugeye.runtime.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.bugeye.BugeyeIcon
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.IconTile
import dev.bugeye.runtime.tools.sectionTone
import dev.bugeye.runtime.tools.symbol
import org.junit.Test

/** Every [BugeyeIcon] in its tile, for the docs. */
internal class SectionIconsScreenshotTest : ScreenshotTest() {

    @Composable
    private fun Gallery() {
        Column(modifier = Modifier.testTag(TAG).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            BugeyeIcon.entries.withIndex().chunked(COLUMNS).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (index, icon) ->
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            IconTile(icon.symbol(), sectionTone(index), size = 48.dp)
                            BugeyeText(
                                icon.name,
                                BugeyeType.supporting,
                                color = BugeyeTheme.colors.textSecondary,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun gallery() {
        show(title = null) { Gallery() }
        captureNode(TAG, "section-icons")
    }

    private companion object {
        const val COLUMNS = 4
        const val TAG = "bugeye.sectionIcons"
    }
}
