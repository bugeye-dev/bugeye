package dev.bugeye.runtime.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Back glyph, title, optional subtitle and trailing actions, on the canvas. No monogram on inner screens. */
@Composable
internal fun TopBar(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = BugeyeTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(BugeyeSpace.topBar)
            .padding(start = if (onBack != null) 6.dp else 16.dp, end = 16.dp, top = 7.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            Box(
                modifier = Modifier
                    .size(BugeyeSpace.touch)
                    .clickable(role = Role.Button, onClick = onBack)
                    .semantics { contentDescription = "Back" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Symbol.ArrowBack, colors.textPrimary, size = 24.dp)
            }
        }
        Column(modifier = Modifier.weight(1f).padding(horizontal = if (onBack != null) 4.dp else 0.dp)) {
            BugeyeText(title, BugeyeType.topBarTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                BugeyeText(
                    subtitle,
                    BugeyeType.topBarSubtitle,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(BugeyeSpace.s8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            actions()
        }
    }
}

/** A 44 dp target with a 24 dp glyph, for the top bar's trailing end. */
@Composable
internal fun TopBarAction(
    symbol: Symbol,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: Int = 0,
) {
    Box(
        modifier = modifier
            .size(BugeyeSpace.touch)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(symbol, BugeyeTheme.colors.textPrimary, size = 24.dp)
        if (badge > 0) CounterBadge(badge, modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 2.dp))
    }
}

/** The page frame: top bar over the canvas, the body, and an optional footer. */
@Composable
internal fun Screen(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    footer: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(modifier = modifier.fillMaxSize().background(BugeyeTheme.colors.canvas)) {
        TopBar(title = title, onBack = onBack, subtitle = subtitle, actions = actions)
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) { content() }
        if (footer != null) footer()
    }
}

/** Surface with the `raised` shadow in light, and a 1 dp top rule in dark. */
@Composable
internal fun FooterBar(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val colors = BugeyeTheme.colors
    val lifted = if (colors.night) {
        Modifier
    } else {
        Modifier.shadow(8.dp, RectangleShape, ambientColor = Color(0xFF070D37), spotColor = Color(0xFF070D37))
    }
    Column(modifier = modifier.fillMaxWidth().then(lifted).background(colors.surface)) {
        if (colors.night) Divider()
        Box(modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 20.dp)) { content() }
    }
}
