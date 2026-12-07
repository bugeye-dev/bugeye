package dev.bugeye.runtime.theme

import android.graphics.Outline
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.bugeye.runtime.persist.ReadOnlyReason
import kotlin.math.max
import kotlin.math.min

internal enum class ButtonStyle { Primary, Outline, Ghost }

internal enum class ButtonSize { Large, Small }

/** Pill button. Primary fills with the accent; outline and ghost are strokes. */
@Composable
internal fun BugeyeButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: ButtonStyle = ButtonStyle.Primary,
    size: ButtonSize = ButtonSize.Large,
    leading: Symbol? = null,
    trailing: Symbol? = null,
    enabled: Boolean = true,
    destructive: Boolean = false,
    swap: (() -> ContentTransform)? = null,
) {
    val colors = BugeyeTheme.colors
    val large = size == ButtonSize.Large
    val ink = when {
        destructive -> colors.dangerText
        style == ButtonStyle.Primary -> colors.onAccent
        style == ButtonStyle.Outline -> colors.accentText
        else -> colors.accentText
    }
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(BugeyeRadius.pill)
    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.4f)
            .clip(shape)
            .pressable(
                onClick = {
                    if (style == ButtonStyle.Primary) haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    onClick()
                },
                enabled = enabled,
                button = true,
            )
            .background(
                when {
                    style != ButtonStyle.Primary -> Color.Transparent
                    destructive -> colors.danger
                    else -> colors.accent
                },
                shape,
            )
            .then(
                when (style) {
                    ButtonStyle.Primary -> Modifier

                    ButtonStyle.Outline -> Modifier.border(
                        1.5.dp,
                        if (destructive) colors.dangerText else colors.accentText,
                        shape,
                    )

                    ButtonStyle.Ghost -> Modifier.border(
                        1.dp,
                        if (destructive) colors.dangerText else colors.accentText,
                        shape,
                    )
                },
            )
            .heightIn(min = if (large) 44.dp else 32.dp)
            .padding(horizontal = if (large) 24.dp else 16.dp, vertical = if (large) 12.dp else 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val face: @Composable (Pair<String, Symbol?>) -> Unit = { (text, icon) ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) Icon(icon, ink, size = if (large) 18.dp else 14.dp)
                BugeyeText(text, if (large) BugeyeType.button else BugeyeType.labelSmall, color = ink, maxLines = 1)
            }
        }
        if (swap == null) {
            face(label to leading)
        } else {
            AnimatedContent(label to leading, transitionSpec = { swap() }, label = "buttonFace") { face(it) }
        }
        if (trailing != null) Icon(trailing, ink, size = if (large) 16.dp else 14.dp)
    }
}

/** Outlined 44 dp disc; the primary variant is filled with the accent. */
@Composable
internal fun BugeyeIconButton(
    symbol: Symbol,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    badge: Int = 0,
) {
    val colors = BugeyeTheme.colors
    Box(modifier = modifier.size(BugeyeSpace.touch)) {
        Box(
            modifier = Modifier
                .size(BugeyeSpace.touch)
                .clip(RoundedCornerShape(BugeyeRadius.pill))
                .background(if (primary) colors.accent else colors.surface)
                .then(
                    if (primary) {
                        Modifier
                    } else {
                        Modifier.border(
                            1.dp,
                            colors.border,
                            RoundedCornerShape(BugeyeRadius.pill),
                        )
                    },
                )
                .pressable(onClick, button = true)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            Icon(symbol, if (primary) colors.onAccent else colors.textPrimary, size = if (primary) 16.dp else 18.dp)
        }
        if (badge > 0) CounterBadge(badge, modifier = Modifier.align(Alignment.TopEnd))
    }
}

/** A number over an icon: accent pill with a 2 dp surface ring; hidden at 0, "99+" past 99. */
@Composable
internal fun CounterBadge(count: Int, modifier: Modifier = Modifier) {
    if (count <= 0) return
    val colors = BugeyeTheme.colors
    val shape = RoundedCornerShape(BugeyeRadius.pill)
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 16.dp)
            .border(2.dp, colors.surface, shape)
            .background(colors.accent, shape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        BugeyeText(
            if (count >
                99
            ) {
                "99+"
            } else {
                count.toString()
            },
            BugeyeType.caption.tnum,
            color = colors.onAccent,
            maxLines = 1,
        )
    }
}

/** Failure counts take the error tone, never the host accent. */
internal enum class BadgeTone { Accent, Danger }

/** A text bubble such as "3 failed". */
@Composable
internal fun CountBadge(text: String, modifier: Modifier = Modifier, tone: BadgeTone = BadgeTone.Accent) {
    val colors = BugeyeTheme.colors
    val danger = tone == BadgeTone.Danger
    BugeyeText(
        text,
        BugeyeType.supportingStrong.tnum,
        color = if (danger) colors.dangerText else colors.onAccent,
        maxLines = 1,
        modifier = modifier.background(
            if (danger) colors.dangerSubtle else colors.accent,
            RoundedCornerShape(BugeyeRadius.pill),
        ).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** One single-select filter chip; [count] shows after the label. */
@Composable
internal fun Chip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    count: Int? = null,
) {
    val colors = BugeyeTheme.colors
    val shape = RoundedCornerShape(BugeyeRadius.pill)
    val haptic = LocalHapticFeedback.current
    val fill by animateColorAsState(
        if (selected) colors.accentSubtle else colors.surface,
        BugeyeMotion.effects(),
        label = "chip",
    )
    val ink by animateColorAsState(
        if (selected) colors.accentText else colors.textPrimary,
        BugeyeMotion.effects(),
        label = "chipInk",
    )
    val edge by animateColorAsState(
        if (selected) colors.accentText else colors.border,
        BugeyeMotion.effects(),
        label = "chipEdge",
    )
    Row(
        modifier = modifier
            .clip(shape)
            .background(fill, shape)
            .border(if (selected) 1.5.dp else 1.dp, edge, shape)
            .clickable(role = Role.RadioButton) {
                if (!selected) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                onClick()
            }
            .padding(horizontal = 17.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BugeyeText(
            if (count !=
                null
            ) {
                "$label $count"
            } else {
                label
            },
            BugeyeType.supportingStrong.tnum,
            color = ink,
            maxLines = 1,
        )
    }
}

/** A horizontally scrolling row of [Chip]s. */
@Composable
internal fun FilterChips(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

/** Segmented pills on a bordered track; the selected pill slides to the new tab. */
@Composable
internal fun Tabs(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    fillWidth: Boolean = true,
) {
    val colors = BugeyeTheme.colors
    val xs = remember(labels) { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val target = xs[selected]
    val reduced = rememberReducedMotion()
    val haptic = LocalHapticFeedback.current
    val spec: AnimationSpec<Float> = if (reduced) snap() else BugeyeMotion.spatial()
    val x by animateFloatAsState(target?.first ?: 0f, spec, label = "tabX")
    val w by animateFloatAsState(target?.second ?: 0f, spec, label = "tabW")
    val shape = RoundedCornerShape(BugeyeRadius.pill)
    val pillColor = colors.accentSubtle
    Box(
        modifier = modifier
            .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.border, shape)
            .padding(4.dp),
    ) {
        Row(
            modifier = Modifier.drawBehind {
                if (target != null) {
                    drawRoundRect(
                        color = pillColor,
                        topLeft = Offset(x, 0f),
                        size = Size(w, size.height),
                        cornerRadius = CornerRadius(size.height / 2f),
                    )
                }
            },
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            labels.forEachIndexed { i, label ->
                Box(
                    modifier = Modifier
                        .then(if (fillWidth) Modifier.weight(1f) else Modifier)
                        .onPlaced {
                            // Written only on a real change: a screen sliding in moved every pill each frame.
                            val bounds = it.positionInParent().x to it.size.width.toFloat()
                            if (xs[i] != bounds) xs[i] = bounds
                        }
                        .clip(shape)
                        .clickable(role = Role.Tab) {
                            if (i != selected) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            onSelect(i)
                        }
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val ink by animateColorAsState(
                        if (i == selected) colors.accentText else colors.textPrimary.copy(alpha = 0.7f),
                        tween(BugeyeMotion.FAST, easing = BugeyeMotion.ease),
                        label = "tabInk",
                    )
                    BugeyeText(label, BugeyeType.tab, color = ink, maxLines = 1)
                }
            }
        }
    }
}

/** A small label pill; [colors] come from the `tag*` set. */
@Composable
internal fun Tag(text: String, colors: TagColors, modifier: Modifier = Modifier, symbol: Symbol? = null) {
    val shape = RoundedCornerShape(BugeyeRadius.pill)
    Row(
        modifier = modifier
            .background(colors.fill, shape)
            .then(if (colors.border != null) Modifier.border(1.dp, colors.border, shape) else Modifier)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (symbol != null) Icon(symbol, colors.text, size = 12.dp)
        BugeyeText(text.uppercase(), BugeyeType.badge, color = colors.text, maxLines = 1)
    }
}

/** Dot and text on a tinted pill: success (on, 2xx), live (failed) or off. */
@Composable
internal fun StatusPill(text: String, kind: PillKind, modifier: Modifier = Modifier) {
    val colors = BugeyeTheme.colors
    val shape = RoundedCornerShape(BugeyeRadius.pill)
    val (fill, dot, ink) = when (kind) {
        PillKind.Active -> Triple(colors.successSubtle, colors.success, colors.successText)
        PillKind.Live -> Triple(Color.Transparent, colors.danger, colors.dangerText)
        PillKind.Off -> Triple(colors.subtle, colors.borderStrong, colors.textSecondary)
        PillKind.Warn -> Triple(colors.warningSubtle, colors.warning, colors.warningText)
    }
    Row(
        modifier = modifier.background(fill, shape).padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(6.dp).background(dot, RoundedCornerShape(BugeyeRadius.pill)))
        BugeyeText(
            if (kind == PillKind.Live) text.uppercase() else text,
            if (kind == PillKind.Live) BugeyeType.labelSmall else BugeyeType.supportingStrong,
            color = ink,
            maxLines = 1,
        )
    }
}

internal enum class PillKind { Active, Live, Off, Warn }

/** A link-style action with a chevron. */
@Composable
internal fun Link(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.clickable(role = Role.Button, onClick = onClick).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BugeyeText(text, BugeyeType.link, color = BugeyeTheme.colors.accentText, maxLines = 1)
        Icon(Symbol.ChevronRight, BugeyeTheme.colors.accentText, size = 14.dp)
    }
}

/** Pill field with a search icon; focused it takes the accent-text border. */
@Composable
internal fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    /** The keyboard's search key; it leaves the keyboard up. */
    onSearch: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = BugeyeTheme.colors
    val source = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(BugeyeRadius.pill)
    val actions = if (onSearch == null) KeyboardActions.Default else KeyboardActions(onSearch = { onSearch() })
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .background(colors.surface, shape)
            .border(if (focused) 1.5.dp else 1.dp, if (focused) colors.accentText else colors.border, shape)
            .padding(start = 16.dp, end = if (trailing != null) 4.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Symbol.Search, colors.textTertiary, size = 18.dp)
        HGap.W10()
        Box(modifier = Modifier.weight(1f)) {
            if (value.isEmpty()) BugeyeText(placeholder, BugeyeType.search, color = colors.textTertiary, maxLines = 1)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = BugeyeType.search.copy(color = colors.textPrimary),
                cursorBrush = SolidColor(colors.accentText),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = actions,
                interactionSource = source,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                    .onFocusChanged { focused = it.isFocused },
            )
        }
        if (trailing != null) trailing()
    }
}

/** The one switch every screen uses: 52 x 32 pill, accent when on. */
@Composable
internal fun BugeyeSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = BugeyeTheme.colors
    val haptic = LocalHapticFeedback.current
    val track by animateColorAsState(
        if (checked) colors.accent else colors.borderStrong,
        tween(BugeyeMotion.BASE, easing = BugeyeMotion.ease),
        label = "track",
    )
    val handle by animateDpAsState(if (checked) 24.dp else 4.dp, BugeyeMotion.snappy(), label = "handle")
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.4f)
            .size(width = 52.dp, height = 44.dp)
            .then(
                if (onCheckedChange != null && enabled) {
                    Modifier.clickable(
                        role = Role.Switch,
                        indication = null,
                        interactionSource = remember {
                            MutableInteractionSource()
                        },
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.ToggleOn)
                        onCheckedChange(!checked)
                    }
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier.size(
                width = 52.dp,
                height = 32.dp,
            ).background(track, RoundedCornerShape(BugeyeRadius.pill)),
        ) {
            Box(
                modifier = Modifier.offset {
                    IntOffset(handle.roundToPx(), 4.dp.roundToPx())
                }.size(24.dp).background(colors.surface, RoundedCornerShape(BugeyeRadius.pill)),
            )
        }
    }
}

/** A calm dialog: title, content, and two pill buttons. Sized to its content. */
@Composable
internal fun BugeyeDialog(
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String = "Cancel",
    destructive: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = BugeyeTheme.colors
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(BugeyeRadius.panel), color = colors.surface) {
            Column(modifier = Modifier.padding(24.dp)) {
                BugeyeText(title, BugeyeType.titleLarge, overflow = TextOverflow.Visible)
                VGap.H8()
                content()
                VGap.H24()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                ) {
                    BugeyeButton(dismissLabel, onDismiss, style = ButtonStyle.Ghost, size = ButtonSize.Small)
                    BugeyeButton(confirmLabel, onConfirm, size = ButtonSize.Small, destructive = destructive)
                }
            }
        }
    }
}

@Composable
internal fun BugeyeConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    dismissLabel: String = "Cancel",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    BugeyeDialog(title, confirmLabel, onConfirm, onDismiss, dismissLabel, destructive = true) {
        BugeyeText(message, BugeyeType.body, color = BugeyeTheme.colors.textSecondary, overflow = TextOverflow.Visible)
    }
}

/** Nothing shows while changes are saved. The wording is the spec's. */
@Composable
internal fun ReadOnlyNotice(reason: ReadOnlyReason?, modifier: Modifier = Modifier) {
    if (reason == null) return
    Callout(
        symbol = Symbol.Info,
        tone = ToneKind.Amber,
        title = "Read only",
        message = reason.notice,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

/** One entry of an [OverflowMenu]. */
internal class MenuItem(
    val label: String,
    val onClick: () -> Unit,
    val symbol: Symbol? = null,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
)

/** A top-bar button that opens a calm menu. */
@Composable
internal fun OverflowMenu(
    items: List<MenuItem>,
    modifier: Modifier = Modifier,
    symbol: Symbol = Symbol.MoreVert,
    description: String = "More",
) {
    val colors = BugeyeTheme.colors
    var open by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        TopBarAction(symbol, description, onClick = { open = true })
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = colors.surface,
            shape = RoundedCornerShape(BugeyeRadius.md),
            tonalElevation = 0.dp,
            shadowElevation = 8.dp,
        ) {
            items.forEach { item ->
                DropdownMenuItem(
                    enabled = item.enabled,
                    leadingIcon = item.symbol?.let { s ->
                        { Icon(s, if (item.destructive) colors.dangerText else colors.textSecondary, size = 18.dp) }
                    },
                    text = {
                        BugeyeText(
                            item.label,
                            BugeyeType.bodyStrong,
                            color = if (item.destructive) colors.dangerText else colors.textPrimary,
                            maxLines = 1,
                        )
                    },
                    onClick = {
                        open = false
                        item.onClick()
                    },
                )
            }
        }
    }
}

/** A labelled text input: surface, 1 dp border, accent-text border while focused. */
@Composable
internal fun BugeyeField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String = "",
    singleLine: Boolean = true,
    mono: Boolean = false,
    minLines: Int = 1,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    val colors = BugeyeTheme.colors
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(BugeyeRadius.tile)
    val style = (if (mono) BugeyeType.mono else BugeyeType.body).copy(color = colors.textPrimary)
    Column(modifier = modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f)) {
        if (label != null) {
            BugeyeText(label, BugeyeType.supportingStrong, color = colors.textSecondary)
            VGap.H6()
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .background(colors.surface, shape)
                .border(if (focused) 1.5.dp else 1.dp, if (focused) colors.accentText else colors.border, shape)
                .padding(horizontal = 14.dp, vertical = 11.dp),
            contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
        ) {
            if (value.isEmpty() && placeholder.isNotEmpty()) {
                BugeyeText(placeholder, style, color = colors.textTertiary, maxLines = 1)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = singleLine,
                minLines = minLines,
                textStyle = style,
                cursorBrush = SolidColor(colors.accentText),
                keyboardOptions = keyboardOptions,
                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            )
        }
    }
}

/** A field-shaped picker that opens a menu of [options]. */
@Composable
internal fun BugeyeSelect(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
) {
    val colors = BugeyeTheme.colors
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(BugeyeRadius.tile)
    Column(modifier = modifier.fillMaxWidth()) {
        if (label != null) {
            BugeyeText(label, BugeyeType.supportingStrong, color = colors.textSecondary)
            VGap.H6()
        }
        Box {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .background(colors.surface, shape)
                    .border(1.dp, colors.border, shape)
                    .clip(shape)
                    .clickable(role = Role.DropdownList) { open = true }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BugeyeText(
                    options.getOrElse(selectedIndex) {
                        ""
                    },
                    BugeyeType.body,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Icon(Symbol.ExpandMore, colors.textTertiary, size = 18.dp)
            }
            DropdownMenu(
                expanded = open,
                onDismissRequest = { open = false },
                containerColor = colors.surface,
                shape = RoundedCornerShape(BugeyeRadius.md),
                tonalElevation = 0.dp,
                modifier = Modifier.heightIn(max = 360.dp),
            ) {
                options.forEachIndexed { index, text ->
                    DropdownMenuItem(
                        text = {
                            BugeyeText(
                                text,
                                BugeyeType.bodyStrong,
                                color = if (index ==
                                    selectedIndex
                                ) {
                                    colors.accentText
                                } else {
                                    colors.textPrimary
                                },
                            )
                        },
                        onClick = {
                            open = false
                            onSelect(index)
                        },
                    )
                }
            }
        }
    }
}
