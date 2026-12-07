package dev.bugeye.runtime.theme

import android.os.Build
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import dev.bugeye.runtime.R

/**
 * Bundled Onest (SIL OFL 1.1, see `ONEST_OFL.txt`), a variable font. Below API 26 it cannot vary,
 * so the system font is used.
 */
@OptIn(ExperimentalTextApi::class)
internal val BugeyeFont: FontFamily =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        FontFamily(
            listOf(400 to FontWeight.Normal, 500 to FontWeight.Medium, 600 to FontWeight.SemiBold, 700 to FontWeight.Bold)
                .map { (axis, weight) ->
                    Font(R.font.bugeye_onest, weight, variationSettings = FontVariation.Settings(FontVariation.weight(axis)))
                },
        )
    } else {
        FontFamily.Default
    }

/** Bundled JetBrains Mono Regular (SIL OFL 1.1, see `JETBRAINS_MONO_OFL.txt`), for bodies and other code. */
internal val BugeyeCodeFont: FontFamily = FontFamily(Font(R.font.bugeye_jetbrains_mono, FontWeight.Normal))

/** The type scale from the design system. Numbers that should line up add [tnum]. */
internal object BugeyeType {
    private fun style(
        size: Int,
        line: Float,
        weight: FontWeight,
        tracking: Float = 0f,
        family: FontFamily = BugeyeFont,
    ) = TextStyle(
        fontFamily = family,
        fontSize = size.sp,
        lineHeight = line.sp,
        fontWeight = weight,
        letterSpacing = tracking.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )

    val pageTitle = style(24, 29f, FontWeight.Bold)
    val topBarTitle = style(20, 26f, FontWeight.Bold)
    val sectionTitle = style(20, 25f, FontWeight.Bold)
    val titleLarge = style(16, 22f, FontWeight.Bold)
    val body = style(14, 21f, FontWeight.Normal, -0.25f)
    val bodyStrong = style(14, 20f, FontWeight.SemiBold)
    val button = style(14, 20f, FontWeight.Bold)
    val search = style(13, 21f, FontWeight.Normal, -0.25f)
    val supporting = style(12, 18f, FontWeight.Normal)
    val topBarSubtitle = style(12, 16f, FontWeight.Normal)
    val supportingStrong = style(12, 16f, FontWeight.SemiBold)
    val labelSmall = style(12, 16f, FontWeight.Bold)
    val link = style(12, 18f, FontWeight.Bold)
    val mono = style(12, 18f, FontWeight.Normal, family = FontFamily.Monospace)

    /** Bodies and other JSON: rows exactly 1.5 times the size tall, so indent guides meet. */
    val code = TextStyle(
        fontFamily = BugeyeCodeFont,
        fontSize = 13.sp,
        lineHeight = 19.5.sp,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )
    val overline = style(11, 15f, FontWeight.Bold, 2f)
    val tab = style(11, 16.5f, FontWeight.Medium)
    val badge = style(10, 14f, FontWeight.SemiBold, 0.6f)
    val caption = style(9, 12f, FontWeight.SemiBold)
}

/** Tabular figures, so digits line up in columns and counters don't jitter. */
internal val TextStyle.tnum: TextStyle get() = copy(fontFeatureSettings = "tnum")

@Composable
internal fun BugeyeText(
    text: AnnotatedString,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.colors.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        textDecoration = textDecoration,
        textAlign = textAlign,
        overflow = overflow,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout ?: {},
        style = style,
    )
}

@Composable
internal fun BugeyeText(
    text: String?,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.colors.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    if (text == null) return
    // A plain string takes Compose's simple text node, far cheaper per row than the annotated one.
    Text(
        text = text,
        modifier = modifier,
        color = color,
        textDecoration = textDecoration,
        textAlign = textAlign,
        overflow = overflow,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout,
        style = style,
    )
}

@Composable
internal fun HeadlineText(
    text: String?,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.colors.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) = BugeyeText(text, BugeyeType.pageTitle, modifier, color, textDecoration, textAlign, overflow, maxLines, minLines, onTextLayout)

@Composable
internal fun HeadlineText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.colors.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) = BugeyeText(text, BugeyeType.pageTitle, modifier, color, textDecoration, textAlign, overflow, maxLines, minLines, onTextLayout)

@Composable
internal fun TitleText(
    text: String?,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.colors.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) = BugeyeText(text, BugeyeType.titleLarge, modifier, color, textDecoration, textAlign, overflow, maxLines, minLines, onTextLayout)

@Composable
internal fun TitleText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.colors.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) = BugeyeText(text, BugeyeType.titleLarge, modifier, color, textDecoration, textAlign, overflow, maxLines, minLines, onTextLayout)

@Composable
internal fun SubtitleText(
    text: String?,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.colors.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) = BugeyeText(text, BugeyeType.bodyStrong, modifier, color, textDecoration, textAlign, overflow, maxLines, minLines, onTextLayout)

@Composable
internal fun SubtitleText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.colors.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) = BugeyeText(text, BugeyeType.bodyStrong, modifier, color, textDecoration, textAlign, overflow, maxLines, minLines, onTextLayout)

@Composable
internal fun LabelText(
    text: String?,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.colors.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) = BugeyeText(text, BugeyeType.supportingStrong, modifier, color, textDecoration, textAlign, overflow, maxLines, minLines, onTextLayout)

@Composable
internal fun LabelText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.colors.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) = BugeyeText(text, BugeyeType.supportingStrong, modifier, color, textDecoration, textAlign, overflow, maxLines, minLines, onTextLayout)

@Composable
internal fun BodyText(
    text: String?,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.colors.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) = BugeyeText(text, BugeyeType.body, modifier, color, textDecoration, textAlign, overflow, maxLines, minLines, onTextLayout)

@Composable
internal fun BodyText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.colors.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) = BugeyeText(text, BugeyeType.body, modifier, color, textDecoration, textAlign, overflow, maxLines, minLines, onTextLayout)

@Composable
internal fun CaptionText(
    text: String?,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.colors.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) = BugeyeText(text, BugeyeType.supporting, modifier, color, textDecoration, textAlign, overflow, maxLines, minLines, onTextLayout)

@Composable
internal fun CaptionText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.colors.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) = BugeyeText(text, BugeyeType.supporting, modifier, color, textDecoration, textAlign, overflow, maxLines, minLines, onTextLayout)

@Composable
internal fun MicroText(
    text: String?,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.colors.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) = BugeyeText(text, BugeyeType.topBarSubtitle, modifier, color, textDecoration, textAlign, overflow, maxLines, minLines, onTextLayout)

@Composable
internal fun MicroText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = BugeyeTheme.colors.textPrimary,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) = BugeyeText(text, BugeyeType.topBarSubtitle, modifier, color, textDecoration, textAlign, overflow, maxLines, minLines, onTextLayout)
