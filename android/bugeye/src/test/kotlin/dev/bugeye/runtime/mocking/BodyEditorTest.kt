package dev.bugeye.runtime.mocking

import android.text.TextPaint
import android.text.style.CharacterStyle
import android.text.style.LeadingMarginSpan
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ApplicationProvider
import dev.bugeye.runtime.json.JsonToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class BodyEditorTest {
    private val ink = EditorInk(null, 26f, 39f).apply {
        tokens.indices.forEach { tokens[it] = 0xFF000000.toInt() + it + 1 }
    }

    private fun editor(text: String, caret: Int = text.length) =
        BodyEditText(ApplicationProvider.getApplicationContext(), ink).apply {
            // Twelve characters to a line, and laid out, as the editor only takes text once it has a width.
            val width = (ink.advance * 12.5f).toInt() + paddingLeft + paddingRight
            layoutParams = ViewGroup.LayoutParams(width, 800)
            measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            )
            layout(0, 0, width, 800)
            load(styledBody(text, ink))
            setSelection(caret)
        }

    private fun BodyEditText.type(typed: String) {
        text.replace(selectionStart, selectionEnd, typed)
    }

    private fun BodyEditText.colourAt(offset: Int): Int? {
        val span = text.getSpans(offset, offset + 1, CharacterStyle::class.java).firstOrNull() ?: return null
        return TextPaint().also { span.updateDrawState(it) }.color
    }

    @Test
    fun theStatusLineHasThreeStatesAndNothingWhenEmpty() {
        assertNull(bodyStatus("  \n"))
        assertEquals("Valid JSON", bodyStatus("""{"a": [1, 2]}"""))
        assertEquals("Not JSON", bodyStatus("<html></html>"))
        assertEquals("Error at line 3, column 3: expected ','", bodyStatus("{\n  \"a\": 1\n  \"b\": 2\n}"))
    }

    @Test
    fun returnKeepsTheIndentAndOpensALevelAfterABrace() {
        val plain = editor("{\n  \"a\": 1,")
        plain.type("\n")
        assertEquals("{\n  \"a\": 1,\n  ", plain.text.toString())
        assertEquals(plain.text.length, plain.selectionStart)

        val pair = editor("{}", caret = 1)
        pair.type("\n")
        assertEquals("{\n  \n}", pair.text.toString())
        assertEquals(4, pair.selectionStart)
    }

    @Test
    fun aPastedContainerIsFormattedToTheLineItLandsOn() {
        val editor = editor("{\n  \"a\": ", caret = 9)
        editor.type("""{"b":[1,2]}""")
        assertEquals("{\n  \"a\": {\n    \"b\": [\n      1,\n      2\n    ]\n  }", editor.text.toString())
    }

    @Test
    fun textThatIsNotValidJsonIsPastedAsIs() {
        val editor = editor("")
        editor.type("""{"b": }""")
        assertEquals("""{"b": }""", editor.text.toString())
    }

    @Test
    fun anEditedLineIsColouredAtOnce() {
        val editor = editor("{\n  \"a\": 1\n}", caret = 10)
        editor.type("2")
        val number = ink.tokens[JsonToken.NUMBER.ordinal]
        assertEquals(number, editor.colourAt(9))
        assertEquals(number, editor.colourAt(10))
        editor.type("px")
        assertNull("12px is no longer a number", editor.colourAt(9))
    }

    @Test
    fun aWrappedLineHangsUnderItsIndent() {
        val editor = editor("{\n    \"a\": \"a long value\",\n    \"b\": 1\n}")
        val hang = editor.text.getSpans(2, 3, LeadingMarginSpan::class.java).single()
        assertEquals(0, hang.getLeadingMargin(true))
        assertTrue(hang.getLeadingMargin(false) > 0)
        assertTrue("a short line needs none", editor.text.getSpans(30, 31, LeadingMarginSpan::class.java).isEmpty())
    }
}
