package dev.bugeye.runtime.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.bugeye.runtime.theme.CodeBlock
import dev.bugeye.runtime.theme.CopyButton
import dev.bugeye.runtime.theme.NewRowsLabel
import org.junit.Test

/** Static states of the motion work; the movement itself is checked by the unit tests. */
internal class MotionScreenshotTest : ScreenshotTest() {

    @Test
    fun copiedCheck() {
        show(null) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                CopyButton(copied = false, onCopy = {})
                CopyButton(copied = true, onCopy = {})
                CodeBlock(AnnotatedString("{\"ok\": true}"), title = "Response", onCopy = {}, copied = true)
            }
        }
        capture("motion-copied")
    }

    @Test
    fun newRowsPill() {
        show(null) {
            Column(modifier = Modifier.padding(16.dp)) { NewRowsLabel(3, onClick = {}) }
        }
        capture("motion-new-rows-pill")
    }
}
