package dev.bugeye.runtime.mocking

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.Layout
import android.text.NoCopySpan
import android.text.Selection
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.CharacterStyle
import android.text.style.LeadingMarginSpan
import android.text.style.UpdateLayout
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import androidx.core.view.doOnLayout
import dev.bugeye.runtime.json.JsonFormatter
import dev.bugeye.runtime.json.JsonMatches
import dev.bugeye.runtime.json.JsonToken
import dev.bugeye.runtime.json.JsonTokenizer
import dev.bugeye.runtime.json.SpanBuilder
import kotlin.math.roundToInt

/** The colours and metrics the editor's spans read as they draw, so a theme change only needs a redraw. */
internal class EditorInk(val typeface: Typeface?, val textSize: Float, val lineHeight: Float) {
    val tokens = IntArray(JsonToken.entries.size)
    var punctuation = 0
    var plain = 0
    var guide = 0
    var match = 0
    var currentMatch = 0
    var cursor = 0
    var selection = 0

    val advance: Float = TextPaint().also {
        it.typeface = typeface
        it.textSize = textSize
    }.measureText(" ")

    /** The widest hanging indent, so a deeply nested line keeps room for its text. */
    var maxHang = Float.MAX_VALUE

    /** About how many characters fit on a line; lines longer than this wrap. */
    var lineChars = Int.MAX_VALUE
}

/**
 * The mock body editor. An EditText rather than a Compose field, because it lays out again only the lines an
 * edit touches. Colours are spans kept only around what is on screen: every edit walks the spans after it, so
 * a whole 1 MB body of them would stall each keystroke.
 */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
internal class BodyEditText(context: Context, private val ink: EditorInk) : EditText(context) {
    /** Called after every edit, once the edited lines are coloured. */
    var onEdited: (() -> Unit)? = null

    private var matches = JsonMatches.NONE
    private var current = -1
    private var json = false
    private var shaping = false
    private var styledInsert = false
    private var editStart = 0
    private var editBefore = 0
    private var editEnd = 0

    // The coloured stretch of text, [paintedFrom, paintedTo); it follows the scroll.
    private var paintedFrom = 0
    private var paintedTo = 0
    private var edits = 0
    private var caretAfterEdit = -1
    private val guidePaint = Paint()
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markPath = Path()
    private var glide: ValueAnimator? = null

    init {
        typeface = ink.typeface
        setTextSize(TypedValue.COMPLEX_UNIT_PX, ink.textSize)
        includeFontPadding = false
        val metrics = paint.fontMetricsInt
        setLineSpacing(ink.lineHeight - (metrics.descent - metrics.ascent), 1f)
        background = null
        gravity = Gravity.TOP or Gravity.START
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        setHorizontallyScrolling(false)
        // A body is code: hyphens would mislead, and finding where to put them makes a long one slow to lay out.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
        isVerticalScrollBarEnabled = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        val pad = (PADDING_DP * resources.displayMetrics.density).roundToInt()
        setPadding(pad, pad, pad, pad)
        setEditableFactory(KeepStyled)
        filters = arrayOf(Shaper())
        addTextChangedListener(Watcher())
        applyInk()
    }

    /** False while a long body is still being added in slices. */
    val loaded: Boolean get() = pending == null

    private var pending: SpannableStringBuilder? = null
    private var pendingAt = 0

    /**
     * Shows [styled], its hanging indents already set off the main thread. A long body goes in a slice per
     * frame, so the first screen shows at once and the main thread never stalls; it waits for the first layout,
     * because text laid out at no width puts every character on a line of its own.
     */
    fun load(styled: SpannableStringBuilder) {
        if (width == 0) {
            doOnLayout { load(styled) }
            return
        }
        val first = sliceEnd(styled, 0)
        shaping = true
        // Appending keeps every span; copying a range would drop the indents, which are never copied.
        setText(SpannableStringBuilder().append(styled, 0, first), BufferType.EDITABLE)
        shaping = false
        json = JsonFormatter.looksLikeJson(styled)
        applyInk()
        if (first < styled.length) {
            pending = styled
            pendingAt = first
            // No caret while loading, or every slice would scroll back to it; no typing into half a body.
            Selection.removeSelection(text)
            isFocusableInTouchMode = false
            postOnAnimation(addSlices)
        }
    }

    private val addSlices = object : Runnable {
        override fun run() {
            val source = pending ?: return
            val started = SystemClock.uptimeMillis()
            shaping = true
            try {
                while (pendingAt < source.length && SystemClock.uptimeMillis() - started < SLICE_MS) {
                    val end = sliceEnd(source, pendingAt)
                    text.append(source, pendingAt, end)
                    pendingAt = end
                }
            } finally {
                shaping = false
            }
            if (pendingAt < source.length) {
                postOnAnimation(this)
            } else {
                pending = null
                isFocusableInTouchMode = true
            }
        }
    }

    fun applyInk() {
        setTextColor(if (json) ink.punctuation else ink.plain)
        highlightColor = ink.selection
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            textCursorDrawable = GradientDrawable().apply {
                setColor(ink.cursor)
                setSize((CURSOR_DP * resources.displayMetrics.density).roundToInt(), 0)
            }
        }
        invalidate()
    }

    fun mark(matches: JsonMatches, current: Int) {
        if (matches == this.matches && current == this.current) return
        this.matches = matches
        this.current = current
        invalidate()
    }

    /** Scrolls until the line holding [offset] sits about a third of the way down. */
    fun reveal(offset: Int, animate: Boolean) {
        val layout = layout ?: return
        val line = layout.getLineForOffset(offset.coerceIn(0, text.length))
        val bottom = maxOf(0, layout.height + totalPaddingTop + totalPaddingBottom - height)
        val target = (layout.getLineTop(line) + totalPaddingTop - height / 3).coerceIn(0, bottom)
        glide?.cancel()
        if (!animate) {
            scrollTo(0, target)
            return
        }
        glide = ValueAnimator.ofInt(scrollY, target).apply {
            duration = GLIDE_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { scrollTo(0, it.animatedValue as Int) }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val room = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        ink.maxHang = maxOf(ink.advance * 2, room - ink.advance * MIN_ROOM_CHARS)
        if (room > 0) ink.lineChars = (room / ink.advance).toInt()
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onDraw(canvas: Canvas) {
        val layout = layout
        if (layout != null && text.isNotEmpty()) {
            val top = scrollY - totalPaddingTop
            val first = layout.getLineForVertical(maxOf(0, top))
            val last = layout.getLineForVertical(top + height)
            paintAround(layout, first, last)
            val clipTop = scrollY + extendedPaddingTop
            canvas.withClip(0, clipTop, width, scrollY + height - extendedPaddingBottom) {
                withTranslation(totalPaddingLeft.toFloat(), totalPaddingTop.toFloat()) {
                    if (json) drawGuides(this, layout, first, last)
                    drawMarks(this, layout, first, last)
                }
            }
        }
        super.onDraw(canvas)
    }

    /** Colours the lines on screen and a screen either side, and drops the colours of the last stretch. */
    private fun paintAround(layout: Layout, first: Int, last: Int) {
        val s = text
        if (paintedFrom < paintedTo && paintedFrom <= layout.getLineStart(first) &&
            layout.getLineEnd(last) <= paintedTo
        ) {
            return
        }
        val screen = last - first + 1
        val from = paragraphStart(s, layout.getLineStart(maxOf(0, first - screen)))
        val to = paragraphEnd(s, layout.getLineStart(minOf(layout.lineCount - 1, last + screen)))
        clearInk(s, paintedFrom, paintedTo)
        var start = from
        while (start <= to) {
            val end = paragraphEnd(s, start)
            ink(s, start, end, ink)
            start = end + 1
        }
        paintedFrom = from
        paintedTo = to
    }

    private fun clearInk(s: Editable, from: Int, to: Int) {
        if (from >= to) return
        for (span in s.getSpans(minOf(from, s.length), minOf(to, s.length), Ink::class.java)) s.removeSpan(span)
    }

    private fun drawGuides(canvas: Canvas, layout: Layout, first: Int, last: Int) {
        guidePaint.color = ink.guide
        val text = text
        var depth = 0
        for (line in first..last) {
            val start = layout.getLineStart(line)
            if (line == first || text[start - 1] == '\n') depth = leadingSpaces(text, paragraphStart(text, start)) / 2
            val top = layout.getLineTop(line).toFloat()
            val bottom = layout.getLineBottom(line).toFloat()
            for (level in 0 until depth) {
                val x = level * ink.advance * 2 + (ink.advance - HAIRLINE) / 2
                if (x > ink.maxHang) break
                canvas.drawRect(x, top, x + HAIRLINE, bottom, guidePaint)
            }
        }
    }

    private fun drawMarks(canvas: Canvas, layout: Layout, first: Int, last: Int) {
        if (matches.count == 0) return
        val from = layout.getLineStart(first)
        val to = layout.getLineEnd(last)
        val length = text.length
        // The line spacing sits under the text, so lift each mark by half of it to centre it on the glyphs.
        canvas.translate(0f, -lineSpacingExtra / 2)
        var index = matches.firstEndingAfter(from)
        while (index < matches.count && matches.start(index) < to) {
            val start = minOf(matches.start(index), length)
            val end = minOf(start + matches.length, length)
            if (start < end) {
                markPath.reset()
                layout.getSelectionPath(start, end, markPath)
                markPaint.color = if (index == current) ink.currentMatch else ink.match
                canvas.drawPath(markPath, markPaint)
            }
            index++
        }
        canvas.translate(0f, lineSpacingExtra / 2)
    }

    /** Return keeps the line's indent and opens a level after `{` or `[`; a pasted JSON container is formatted. */
    private inner class Shaper : InputFilter {
        override fun filter(
            source: CharSequence,
            start: Int,
            end: Int,
            dest: Spanned,
            dstart: Int,
            dend: Int,
        ): CharSequence? {
            if (shaping) return null
            if (end - start == 1 && source[start] == '\n') return newLine(dest, dstart, dend)
            if (end - start <= 2) return null
            val inserted = source.subSequence(start, end).toString()
            if (!JsonFormatter.looksLikeJson(inserted)) return null
            val lineStart = paragraphStart(dest, dstart)
            val indent = " ".repeat(minOf(leadingSpaces(dest, lineStart), dstart - lineStart))
            val formatted = JsonFormatter.formattedText(inserted, indent)
            if (formatted == null || formatted == inserted) return null
            styledInsert = true
            return styledBody(formatted, ink)
        }

        private fun newLine(dest: Spanned, dstart: Int, dend: Int): CharSequence? {
            val lineStart = paragraphStart(dest, dstart)
            val base = minOf(leadingSpaces(dest, lineStart), dstart - lineStart)
            var last = dstart - 1
            while (last >= lineStart && dest[last] == ' ') last--
            val opens = last >= lineStart && (dest[last] == '{' || dest[last] == '[')
            val indent = base + if (opens) INDENT else 0
            if (indent == 0) return null
            caretAfterEdit = dstart + 1 + indent
            val closes = opens && dend < dest.length && (dest[dend] == '}' || dest[dend] == ']')
            return if (closes) "\n" + " ".repeat(indent) + "\n" + " ".repeat(base) else "\n" + " ".repeat(indent)
        }
    }

    private inner class Watcher : TextWatcher {
        override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) = Unit

        override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
            editStart = start
            editBefore = before
            editEnd = start + count
        }

        override fun afterTextChanged(s: Editable) {
            if (shaping) return
            shaping = true
            beginBatchEdit()
            try {
                followEdit(s)
                // A big insert is coloured as it scrolls into view; a small one at once.
                if (styledInsert || editEnd - editStart > BIG_EDIT) {
                    repaint(s, editStart, editStart)
                    repaint(s, editEnd, editEnd)
                } else {
                    repaint(s, editStart, editEnd)
                }
            } finally {
                endBatchEdit()
                shaping = false
                styledInsert = false
            }
            val looksLikeJson = JsonFormatter.looksLikeJson(s)
            if (looksLikeJson != json) {
                json = looksLikeJson
                applyInk()
            }
            edits++
            val caret = caretAfterEdit
            caretAfterEdit = -1
            if (caret in 0..s.length) {
                setSelection(caret)
                // A keyboard that commits the newline places the caret after it once this returns.
                val stamp = edits
                post { if (edits == stamp && caret <= text.length) setSelection(caret) }
            }
            onEdited?.invoke()
        }
    }

    /** Moves the coloured stretch with the text; a big insert inside it starts the stretch again. */
    private fun followEdit(s: Editable) {
        if (paintedFrom >= paintedTo) return
        val delta = editEnd - editStart - editBefore
        when {
            editStart >= paintedTo -> Unit

            editStart + editBefore <= paintedFrom -> {
                paintedFrom += delta
                paintedTo += delta
            }

            editEnd - editStart > BIG_EDIT -> {
                clearInk(s, paintedFrom, paintedTo + delta)
                paintedFrom = 0
                paintedTo = 0
            }

            else -> paintedTo += delta
        }
    }

    /** Colours every line from the one holding [from] to the one holding [to] again. */
    private fun repaint(s: Editable, from: Int, to: Int) {
        var start = paragraphStart(s, minOf(from, s.length))
        while (true) {
            val end = paragraphEnd(s, start)
            for (span in s.getSpans(start, end, Ink::class.java)) s.removeSpan(span)
            ink(s, start, end, ink)
            rehang(s, start, end)
            if (end >= minOf(to, s.length) || end >= s.length) break
            start = end + 1
        }
    }

    /** Sets a line's hanging indent again if its indent or wrapping changed, and lays the line out again. */
    private fun rehang(s: Editable, start: Int, end: Int) {
        val old = s.getSpans(start, end, Hang::class.java)
        val spaces = hangSpaces(s, start, end, ink)
        if (old.size == 1 && old[0].spaces == spaces && s.getSpanStart(old[0]) == start &&
            s.getSpanEnd(old[0]) == end
        ) {
            return
        }
        if (old.isEmpty() && spaces == 0) return
        for (span in old) s.removeSpan(span)
        if (spaces > 0) s.setSpan(Hang(ink, spaces), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        // Indents don't lay text out again on their own, so that a shift never re-wraps every line below.
        if (end > start) {
            s.setSpan(Relayout, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            s.removeSpan(Relayout)
        }
    }

    private object KeepStyled : Editable.Factory() {
        override fun newEditable(source: CharSequence): Editable =
            source as? SpannableStringBuilder ?: super.newEditable(source)
    }

    private companion object {
        const val PADDING_DP = 12
        const val CURSOR_DP = 2
        const val HAIRLINE = 1f
        const val INDENT = 2
        const val MIN_ROOM_CHARS = 24
        const val GLIDE_MS = 300L
        const val BIG_EDIT = 4_096
        const val SLICE_CHARS = 4_096
        const val SLICE_MS = 6L

        /** About [SLICE_CHARS] from [from], ending after a newline so each slice holds whole lines. */
        fun sliceEnd(text: CharSequence, from: Int): Int {
            val target = from + SLICE_CHARS
            if (target >= text.length) return text.length
            val newline = TextUtils.indexOf(text, '\n', target)
            return if (newline < 0) text.length else newline + 1
        }
    }
}

/** [text] with the hanging indents of its wrapping lines, ready for [BodyEditText.load]; safe off the main thread. */
internal fun styledBody(text: String, ink: EditorInk): SpannableStringBuilder {
    val out = SpannableStringBuilder(text)
    var start = 0
    while (true) {
        val end = paragraphEnd(text, start)
        val spaces = hangSpaces(text, start, end, ink)
        if (spaces > 0) out.setSpan(Hang(ink, spaces), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (end >= text.length) break
        start = end + 1
    }
    return out
}

private fun ink(text: Spannable, start: Int, end: Int, ink: EditorInk) {
    if (start >= end) return
    val runs = SpanBuilder(RUNS_PER_LINE)
    JsonTokenizer.scan(text, start, end, 0, runs)
    val built = runs.build()
    for (i in 0 until built.size) {
        text.setSpan(Ink(ink, built.token(i).ordinal), built.starts[i], built.ends[i], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

/**
 * The indent a wrapped line continues under, or 0. Only lines long enough to wrap get one: each span is
 * visited on every edit before it, so short lines stay without.
 */
private fun hangSpaces(text: CharSequence, start: Int, end: Int, ink: EditorInk): Int {
    if (end - start <= ink.lineChars) return 0
    val spaces = leadingSpaces(text, start)
    return if (spaces < end - start) spaces else 0
}

private fun paragraphStart(text: CharSequence, offset: Int): Int =
    if (offset <= 0) 0 else TextUtils.lastIndexOf(text, '\n', offset - 1) + 1

private fun paragraphEnd(text: CharSequence, start: Int): Int =
    TextUtils.indexOf(text, '\n', start).let { if (it < 0) text.length else it }

private fun leadingSpaces(text: CharSequence, start: Int): Int {
    var i = start
    while (i < text.length && text[i] == ' ') i++
    return i - start
}

/** Not copied with the text, so a copy out of the editor is plain. */
private class Ink(private val ink: EditorInk, private val token: Int) :
    CharacterStyle(),
    NoCopySpan {
    override fun updateDrawState(paint: TextPaint) {
        paint.color = ink.tokens[token]
    }
}

private class Hang(private val ink: EditorInk, val spaces: Int) :
    LeadingMarginSpan,
    NoCopySpan {
    override fun getLeadingMargin(first: Boolean): Int =
        if (first) 0 else minOf(spaces * ink.advance, ink.maxHang).toInt()

    override fun drawLeadingMargin(
        canvas: Canvas,
        paint: Paint,
        x: Int,
        dir: Int,
        top: Int,
        baseline: Int,
        bottom: Int,
        text: CharSequence,
        start: Int,
        end: Int,
        first: Boolean,
        layout: Layout,
    ) = Unit
}

/** Added and removed at once to lay one line out again. */
private object Relayout : UpdateLayout

private const val RUNS_PER_LINE = 8
