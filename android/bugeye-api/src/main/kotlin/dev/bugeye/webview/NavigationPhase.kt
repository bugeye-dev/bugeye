package dev.bugeye.webview

import dev.bugeye.BugeyeInternalApi

/** Where in its life a page navigation was observed. */
@BugeyeInternalApi
public enum class NavigationPhase {
    STARTED,
    FINISHED,

    /** A navigation the page asked for and was allowed to make. */
    REDIRECT,

    /** A navigation the host swallowed. */
    BLOCKED,

    /** `doUpdateVisitedHistory`. */
    HISTORY,
}
