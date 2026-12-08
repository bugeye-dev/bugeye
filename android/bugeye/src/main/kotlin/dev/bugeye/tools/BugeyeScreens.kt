package dev.bugeye.tools

import androidx.compose.runtime.Composable
import dev.bugeye.Bugeye
import dev.bugeye.ExperimentalBugeyeApi
import dev.bugeye.runtime.tools.ScreenTool

/** The app's own Compose screens inside Bugeye. Register them from debug code: this artifact is debug-only. */
@ExperimentalBugeyeApi
public object BugeyeScreens {

    /**
     * Adds [content] under [section]. Bugeye draws the top bar with [title] and Back, and leaves the theme to
     * the app. Remove it with [Bugeye.unregisterTool].
     */
    public fun register(
        id: String,
        title: String,
        section: String = "App",
        content: @Composable (BugeyeScreenScope) -> Unit,
    ) {
        Bugeye.registerTool(ScreenTool(id, title, section, content))
    }
}

/** What an app screen can ask of Bugeye. */
@ExperimentalBugeyeApi
public interface BugeyeScreenScope {
    /** Goes back to where the screen was opened from. */
    public fun close()

    /** Shows [text] briefly. Callable from any thread. */
    public fun showMessage(text: String)
}
