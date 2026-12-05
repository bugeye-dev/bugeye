package dev.bugeye.runtime.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.bugeye.runtime.persist.ReadOnlyReason

/** Rounded corner shared by every search bar. */
internal val SearchBarShape = RoundedCornerShape(16.dp)

/** Outlined text-field colours pinned to the palette; Material defaults resolve to near-black here. */
@Composable
internal fun searchFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = BugeyeTheme.textPrimary,
    unfocusedTextColor = BugeyeTheme.textPrimary,
    cursorColor = BugeyeTheme.accent,
    focusedBorderColor = BugeyeTheme.accent,
    unfocusedBorderColor = BugeyeTheme.accent,
)

/** Outlined pill per option, the selected one filled with the accent. */
@Composable
internal fun PillTabRow(
    tabs: List<String>,
    selectedIndex: Int,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { index, title ->
            Pill(title = title, isSelected = index == selectedIndex, onClick = { onSelect(index) })
        }
    }
}

@Composable
private fun Pill(title: String, isSelected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .background(if (isSelected) BugeyeTheme.accent else Color.Transparent, shape)
            .border(1.dp, if (isSelected) BugeyeTheme.accent else BugeyeTheme.outline, shape)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LabelText(
            text = title,
            color = if (isSelected) BugeyeTheme.onAccent else BugeyeTheme.textPrimary,
        )
    }
}

/** Centered title and detail shown when a list or detail has nothing to display. */
@Composable
internal fun EmptyPane(title: String, detail: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TitleText(text = title, color = BugeyeTheme.textPrimary)
        VGap.H8()
        BodyText(text = detail, color = BugeyeTheme.textSecondary)
    }
}

/** Raised rounded card. */
@Composable
internal fun RaisedCard(
    modifier: Modifier = Modifier,
    cornerRadius: Int = 12,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(cornerRadius.dp),
        color = BugeyeTheme.surfaceRaised,
        content = content,
    )
}

/** Key on the left, value on the right, in a single row. */
@Composable
internal fun KeyValueRow(key: String, value: String, keyWeight: Float = 0.4f) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        CaptionText(text = key, color = BugeyeTheme.textSecondary, modifier = Modifier.weight(keyWeight))
        CaptionText(text = value, color = BugeyeTheme.textPrimary, modifier = Modifier.weight(1f - keyWeight))
    }
}

/** Small tinted label, e.g. for status flags next to a title. */
@Composable
internal fun StatusPill(text: String, color: Color) {
    RaisedCard(cornerRadius = 6) {
        CaptionText(text = text, color = color, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

/**
 * One line shown above a store's data when the store refuses to save ([reason] is its
 * `readOnlyReason`); nothing at all while changes are saved. The wording is the spec's.
 */
@Composable
internal fun ReadOnlyNotice(reason: ReadOnlyReason?, modifier: Modifier = Modifier) {
    if (reason == null) return
    CaptionText(
        text = reason.notice,
        color = BugeyeTheme.warning,
        modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
    )
}
