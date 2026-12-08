package dev.bugeye.runtime.screenshots

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.dropbox.differ.SimpleImageComparator
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.core.RuntimeState
import dev.bugeye.runtime.crashes.CrashLog
import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.runtime.mocking.MockBook
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.Screen
import java.util.Locale
import java.util.TimeZone
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders a Bugeye screen on the JVM at phone size and compares it with the committed image.
 *
 * Baselines sit in `src/test/screenshots`. Record or verify them with the Roborazzi tasks in CONTRIBUTING.md.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi")
internal abstract class ScreenshotTest {

    @get:Rule
    val rule: ComposeContentTestRule = createComposeRule()

    /** The real hub with fake data, installed as the singleton the screens read. */
    protected lateinit var hub: BugeyeHub

    private val application: Application get() = ApplicationProvider.getApplicationContext()
    private var zone: TimeZone = TimeZone.getDefault()
    private var locale: Locale = Locale.getDefault()

    @Before
    fun installHub() {
        // Times and numbers are formatted with the default zone and locale, so pin both.
        zone = TimeZone.getDefault()
        locale = Locale.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        Locale.setDefault(Locale.US)
        // The accent is set here, not read from any host theme, so the images stay the same everywhere.
        BugeyeTheme.resolveAccent(config = null, host = null)
        BugeyeTheme.setNight(false)
        val state = RuntimeState(FlagBoard(application), MockBook(application), CrashLog(application))
        hub = BugeyeHub(application, state)
        setInstance(hub)
        BugeyeStorage.flush()
    }

    @After
    fun removeHub() {
        hub.launchStats.flush()
        hub.webTrail.flush()
        BugeyeStorage.flush()
        setInstance(null)
        TimeZone.setDefault(zone)
        Locale.setDefault(locale)
    }

    // The setter is private, and start() would also wire up shortcuts, notifications and watchdogs.
    private fun setInstance(value: BugeyeHub?) {
        BugeyeHub::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, value)
    }

    /** Shows [content] under the title bar the hub draws, and waits for it to settle. */
    protected fun show(title: String?, fontScale: Float = 1f, content: @Composable () -> Unit) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                Surface(modifier = Modifier.fillMaxSize(), color = BugeyeTheme.colors.canvas) {
                    // The hub pads for the status bar; Robolectric reports none.
                    Box(modifier = Modifier.fillMaxSize().padding(top = STATUS_BAR)) {
                        if (title != null) Screen(title = title, onBack = {}) { content() } else content()
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    /** Swipes the first scrolling area up until it stops, so the end of a long screen shows. */
    protected fun scrollToEnd() {
        repeat(SWIPES) {
            rule.onAllNodes(hasScrollAction()).onFirst().performTouchInput {
                swipeUp(startY = height * 0.9f, endY = height * 0.1f, durationMillis = 400)
            }
            rule.waitForIdle()
        }
    }

    /** Switches to the derived dark set; call before [show]. */
    protected fun useDark() = BugeyeTheme.setNight(true)

    /** Saves or checks `<name>[_dark][_font<scale>].png`; light is the default. */
    protected fun capture(name: String, fontScale: Float = 1f) {
        rule.waitForIdle()
        val scale = if (fontScale == 1f) "" else "_font$fontScale"
        val theme = if (BugeyeTheme.colors.night) "_dark" else ""
        rule.onRoot().captureRoboImage("$BASELINES/$name$theme$scale.png", options)
    }

    /** Like [capture], for a screen that hosts a second Compose root, such as an app screen. */
    protected fun captureFirstRoot(name: String) {
        rule.waitForIdle()
        val theme = if (BugeyeTheme.colors.night) "_dark" else ""
        rule.onAllNodes(isRoot()).onFirst().captureRoboImage("$BASELINES/$name$theme.png", options)
    }

    /** Like [capture], for the node tagged [tag] only. */
    protected fun captureNode(tag: String, name: String) {
        rule.waitForIdle()
        val theme = if (BugeyeTheme.colors.night) "_dark" else ""
        rule.onNodeWithTag(tag).captureRoboImage("$BASELINES/$name$theme.png", options)
    }

    private companion object {
        const val SWIPES = 4
        const val BASELINES = "src/test/screenshots"
        val STATUS_BAR = 24.dp

        // Skia anti-aliasing differs a little between macOS and Linux: ignore faint per-pixel noise, and up to 0.1% of
        // pixels, but fail on a changed word, colour or layout.
        val options = RoborazziOptions(
            compareOptions = RoborazziOptions.CompareOptions(
                changeThreshold = 0.001f,
                imageComparator = SimpleImageComparator(maxDistance = 0.1f),
            ),
        )
    }
}
