package dev.bugeye.webview

import dev.bugeye.BugeyeInternalApi

/** Where in its life a page navigation was observed; the names are the spec's `phase` values. */
@BugeyeInternalApi
public enum class NavigationPhase {
    STARTED,
    COMMITTED,
    FINISHED,

    /** A navigation the page asked for and was allowed to make. */
    REDIRECTED,

    /** A navigation the host swallowed. */
    BLOCKED,

    /** `doUpdateVisitedHistory`. */
    HISTORY_UPDATED,

    /** Handed to another app instead of loading in the WebView. */
    OPENED_EXTERNALLY,
}
