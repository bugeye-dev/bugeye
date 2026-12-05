package dev.bugeye.runtime.theme

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import dev.bugeye.runtime.R

/** Bundled Onest (SIL OFL 1.1, see `ONEST_OFL.txt`): regular for body copy, semibold for titles. */
internal val BugeyeFont = FontFamily(
    Font(R.font.bugeye_onest_regular, FontWeight.Normal),
    Font(R.font.bugeye_onest_semibold, FontWeight.SemiBold),
)

@Composable
internal fun HeadlineText(
    text: String?,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    textStyle: TextStyle = LocalTextStyle.current,
) {
    if (text == null) return
    HeadlineText(
        text = AnnotatedString(text),
        modifier = modifier,
        color = color,
        textDecoration = textDecoration,
        textAlign = textAlign,
        overflow = overflow,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout ?: {},
        textStyle = textStyle,
    )
}

@Composable
internal fun HeadlineText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    textStyle: TextStyle = LocalTextStyle.current,
) {
    Text(
        modifier = modifier,
        text = text,
        fontFamily = BugeyeFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 36.sp,
        color = color,
        textDecoration = textDecoration,
        textAlign = textAlign,
        overflow = overflow,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout ?: {},
        style = textStyle.copy(platformStyle = PlatformTextStyle(includeFontPadding = false)),
    )
}

@Composable
internal fun TitleText(
    text: String?,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    textStyle: TextStyle = LocalTextStyle.current,
) {
    if (text == null) return
    TitleText(
        text = AnnotatedString(text),
        modifier = modifier,
        color = color,
        textDecoration = textDecoration,
        textAlign = textAlign,
        overflow = overflow,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout ?: {},
        textStyle = textStyle,
    )
}

@Composable
internal fun TitleText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    textStyle: TextStyle = LocalTextStyle.current,
) {
    Text(
        modifier = modifier,
        text = text,
        fontFamily = BugeyeFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        color = color,
        textDecoration = textDecoration,
        textAlign = textAlign,
        overflow = overflow,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout ?: {},
        style = textStyle.copy(platformStyle = PlatformTextStyle(includeFontPadding = false)),
    )
}

@Composable
internal fun SubtitleText(
    text: String?,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    textStyle: TextStyle = LocalTextStyle.current,
) {
    if (text == null) return
    SubtitleText(
        text = AnnotatedString(text),
        modifier = modifier,
        color = color,
        textDecoration = textDecoration,
        textAlign = textAlign,
        overflow = overflow,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout ?: {},
        textStyle = textStyle,
    )
}

@Composable
internal fun SubtitleText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    textStyle: TextStyle = LocalTextStyle.current,
) {
    Text(
        modifier = modifier,
        text = text,
        fontFamily = BugeyeFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = color,
        textDecoration = textDecoration,
        textAlign = textAlign,
        overflow = overflow,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout ?: {},
        style = textStyle.copy(platformStyle = PlatformTextStyle(includeFontPadding = false)),
    )
}

@Composable
internal fun LabelText(
    text: String?,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    textStyle: TextStyle = LocalTextStyle.current,
) {
    if (text == null) return
    LabelText(
        text = AnnotatedString(text),
        modifier = modifier,
        color = color,
        textDecoration = textDecoration,
        textAlign = textAlign,
        overflow = overflow,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout ?: {},
        textStyle = textStyle,
    )
}

@Composable
internal fun LabelText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    textStyle: TextStyle = LocalTextStyle.current,
) {
    Text(
        modifier = modifier,
        text = text,
        fontFamily = BugeyeFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = color,
        textDecoration = textDecoration,
        textAlign = textAlign,
        overflow = overflow,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout ?: {},
        style = textStyle.copy(platformStyle = PlatformTextStyle(includeFontPadding = false)),
    )
}

@Composable
internal fun BodyText(
    text: String?,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    textStyle: TextStyle = LocalTextStyle.current,
) {
    if (text == null) return
    BodyText(
        text = AnnotatedString(text),
        modifier = modifier,
        color = color,
        textDecoration = textDecoration,
        textAlign = textAlign,
        overflow = overflow,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout ?: {},
        textStyle = textStyle,
    )
}

@Composable
internal fun BodyText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    textStyle: TextStyle = LocalTextStyle.current,
) {
    Text(
        modifier = modifier,
        text = text,
        fontFamily = BugeyeFont,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = color,
        textDecoration = textDecoration,
        textAlign = textAlign,
        overflow = overflow,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout ?: {},
        style = textStyle.copy(platformStyle = PlatformTextStyle(includeFontPadding = false)),
    )
}

@Composable
internal fun CaptionText(
    text: String?,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    textStyle: TextStyle = LocalTextStyle.current,
) {
    if (text == null) return
    CaptionText(
        text = AnnotatedString(text),
        modifier = modifier,
        color = color,
        textDecoration = textDecoration,
        textAlign = textAlign,
        overflow = overflow,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout ?: {},
        textStyle = textStyle,
    )
}

@Composable
internal fun CaptionText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    textStyle: TextStyle = LocalTextStyle.current,
) {
    Text(
        modifier = modifier,
        text = text,
        fontFamily = BugeyeFont,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = color,
        textDecoration = textDecoration,
        textAlign = textAlign,
        overflow = overflow,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout ?: {},
        style = textStyle.copy(platformStyle = PlatformTextStyle(includeFontPadding = false)),
    )
}

@Composable
internal fun MicroText(
    text: String?,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    textStyle: TextStyle = LocalTextStyle.current,
) {
    if (text == null) return
    MicroText(
        text = AnnotatedString(text),
        modifier = modifier,
        color = color,
        textDecoration = textDecoration,
        textAlign = textAlign,
        overflow = overflow,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout ?: {},
        textStyle = textStyle,
    )
}

@Composable
internal fun MicroText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    textStyle: TextStyle = LocalTextStyle.current,
) {
    Text(
        modifier = modifier,
        text = text,
        fontFamily = BugeyeFont,
        fontWeight = FontWeight.Normal,
        fontSize = 10.sp,
        lineHeight = 14.sp,
        color = color,
        textDecoration = textDecoration,
        textAlign = textAlign,
        overflow = overflow,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout ?: {},
        style = textStyle.copy(platformStyle = PlatformTextStyle(includeFontPadding = false)),
    )
}

