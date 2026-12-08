@file:OptIn(ExperimentalBugeyeApi::class)

package dev.bugeye.runtime.screenshots

import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.core.view.children
import dev.bugeye.ExperimentalBugeyeApi
import dev.bugeye.runtime.tools.GuardedComposeHost
import dev.bugeye.runtime.tools.ScreenTool
import dev.bugeye.runtime.tools.ToolScreenPage
import dev.bugeye.runtime.tools.ToolSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal class ToolScreenScreenshotTest : ScreenshotTest() {

    private val palette = ScreenTool("palette", "Colour palette", "Design", { scope ->
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(0xFF0B57D0, 0xFF146C2E, 0xFFB3261E, 0xFF7D5260).forEach { argb ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier.weight(
                            1f,
                        ).height(56.dp).clip(RoundedCornerShape(12.dp)).background(Color(argb)),
                    )
                }
            }
            Button(onClick = scope::close) { Text("Done") }
        }
    })

    @Test
    fun appContentUnderBugeyesTopBar() {
        show(title = null) { ToolScreenPage(palette, onBack = {}) }
        captureFirstRoot("tools-screen")
    }

    @Test
    fun appContentUnderBugeyesTopBarDark() {
        useDark()
        show(title = null) { ToolScreenPage(palette, onBack = {}) }
        captureFirstRoot("tools-screen")
    }

    private fun windowRoot(): View =
        (rule.onAllNodes(isRoot()).onFirst().fetchSemanticsNode().root as ViewRootForTest).view.rootView

    private fun hostIn(view: View): GuardedComposeHost = view as? GuardedComposeHost
        ?: (view as ViewGroup).children.firstNotNullOf { runCatching { hostIn(it) }.getOrNull() }

    private fun assertStopped(message: String) {
        rule.waitForIdle()
        rule.onNodeWithText("This screen stopped").assertExists()
        rule.onNodeWithText(message).assertExists()
    }

    @Test
    fun aSectionThatIsOneScreenOpensIt() {
        assertEquals(palette, ToolSection("Design", listOf(palette)).singleScreen)
    }

    @Test
    fun aScreenThatThrowsWhileComposingStopsItselfNotTheApp() {
        val broken = ScreenTool("broken", "Broken", "App", { error("palette missing") })
        show(title = null) { ToolScreenPage(broken, onBack = {}) }
        assertStopped("palette missing")
    }

    @Test
    fun aScreenThatThrowsWhenItsStateChangesStopsItselfNotTheApp() {
        val count = mutableIntStateOf(0)
        val counter = ScreenTool("counter", "Counter", "App", {
            check(count.intValue < 1) { "count too high" }
            Text("Count ${count.intValue}")
        })
        show(title = null) { ToolScreenPage(counter, onBack = {}) }
        rule.onNodeWithText("Count 0").assertExists()
        count.intValue = 1
        assertStopped("count too high")
    }

    @Test
    fun aScreenWhoseEffectThrowsStopsItselfNotTheApp() {
        val loading = ScreenTool("loading", "Loading", "App", {
            LaunchedEffect(Unit) { error("load failed") }
            Text("Loading")
        })
        show(title = null) { ToolScreenPage(loading, onBack = {}) }
        assertStopped("load failed")
    }

    @Test
    fun aScreenThatThrowsOnATapStopsItselfNotTheApp() {
        var closed = false
        val tapped = ScreenTool("tap", "Tap", "App", {
            Button(onClick = { error("tap failed") }) { Text("Tap me") }
        })
        show(title = null) { ToolScreenPage(tapped, onBack = { closed = true }) }
        // Through the host view, as a real finger arrives; the test's own injection skips the views above.
        val bounds = rule.onNodeWithText("Tap me").fetchSemanticsNode().boundsInWindow
        rule.runOnUiThread {
            val host = hostIn(windowRoot())
            val origin = IntArray(2).also(host::getLocationInWindow)
            val x = bounds.center.x - origin[0]
            val y = bounds.center.y - origin[1]
            val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, x, y, 0)
            val up = MotionEvent.obtain(0, 50, MotionEvent.ACTION_UP, x, y, 0)
            host.dispatchTouchEvent(down)
            host.dispatchTouchEvent(up)
        }
        assertStopped("tap failed")
        assertTrue(!closed)
    }
}
