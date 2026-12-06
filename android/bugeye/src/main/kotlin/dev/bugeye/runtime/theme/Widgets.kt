package dev.bugeye.runtime.theme

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.bugeye.runtime.persist.ReadOnlyReason

internal val SearchBarShape = RoundedCornerShape(16.dp)

/** Pinned to the palette, as Material defaults resolve to near-black here. */
@Composable
internal fun searchFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = BugeyeTheme.colors.textPrimary,
    unfocusedTextColor = BugeyeTheme.colors.textPrimary,
    cursorColor = BugeyeTheme.colors.accentText,
    focusedBorderColor = BugeyeTheme.colors.accentText,
    unfocusedBorderColor = BugeyeTheme.colors.border,
)

/** Title and back for every screen but the home list. */
@Composable
internal fun ScreenTitleBar(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clickable(role = Role.Button, onClick = onBack)
                .semantics { contentDescription = "Back" },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                imageVector = BackChevron,
                contentDescription = null,
                colorFilter = ColorFilter.tint(BugeyeTheme.colors.textPrimary),
                modifier = Modifier.size(24.dp),
            )
        }
        TitleText(text = title, color = BugeyeTheme.colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private val BackChevron: ImageVector = ImageVector.Builder(
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).path(
    stroke = SolidColor(Color.Black),
    strokeLineWidth = 2f,
    strokeLineCap = StrokeCap.Round,
    strokeLineJoin = StrokeJoin.Round,
    pathFillType = PathFillType.NonZero,
) {
    moveTo(15f, 5f)
    lineTo(8f, 12f)
    lineTo(15f, 19f)
}.build()

@Composable
internal fun PillTabRow(
    tabs: List<String>,
    selectedIndex: Int,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 16.dp,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = 8.dp),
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
            .background(if (isSelected) BugeyeTheme.colors.accentText else Color.Transparent, shape)
            .border(1.dp, if (isSelected) BugeyeTheme.colors.accentText else BugeyeTheme.colors.border, shape)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LabelText(
            text = title,
            color = if (isSelected) BugeyeTheme.colors.onAccent else BugeyeTheme.colors.textPrimary,
        )
    }
}

@Composable
internal fun EmptyPane(title: String, detail: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TitleText(text = title, color = BugeyeTheme.colors.textPrimary)
        VGap.H8()
        BodyText(text = detail, color = BugeyeTheme.colors.textSecondary)
    }
}

@Composable
internal fun RaisedCard(modifier: Modifier = Modifier, cornerRadius: Int = 12, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(cornerRadius.dp),
        color = BugeyeTheme.colors.surface,
        content = content,
    )
}

@Composable
internal fun KeyValueRow(key: String, value: String, keyWeight: Float = 0.4f) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        CaptionText(text = key, color = BugeyeTheme.colors.textSecondary, modifier = Modifier.weight(keyWeight))
        CaptionText(text = value, color = BugeyeTheme.colors.textPrimary, modifier = Modifier.weight(1f - keyWeight))
    }
}
