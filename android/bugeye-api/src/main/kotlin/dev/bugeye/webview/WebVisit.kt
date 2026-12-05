package dev.bugeye.webview

import dev.bugeye.BugeyeInternalApi
import java.util.concurrent.atomic.AtomicLong

/**
 * One WebView the host opened: the URL that actually reached `loadUrl()`, everything the host
 * wrote into `localStorage`, the token it handed over, and where the page navigated afterwards.
 *
 * Many WebViews are a hand-off: build a URL, drop a cookie, inject a few `localStorage` keys, and
 * the page takes it from there. This record captures the whole hand-off in one place.
 */
public data class WebVisit @BugeyeInternalApi constructor(
    val title: String,
    /** The URL as the caller passed it, before any extra parameters were appended. */
    val requestedUrl: String,
    /** The URL that actually went into `loadUrl()`. */
    val loadedUrl: String,
    /** Host-defined switches shown as chips and listed on the detail screen, e.g. `"embedded" to "true"`. */
    val attributes: Map<String, String> = emptyMap(),
    /** Credential handed to the page, typically also set as a cookie. Never written to disk. */
    val authToken: String = "",
    /** Any extra payload handed to the page, e.g. a serialized session. Never written to disk. */
    val payload: String? = null,
    val localStorage: List<LocalStorageEntry> = emptyList(),
    val navigations: List<Navigation> = emptyList(),
    val id: Long = nextId(),
    val timestampMillis: Long = System.currentTimeMillis(),
) {

    /** One `localStorage.setItem` (or a `clear()`) performed by the host, in order. */
    public data class LocalStorageEntry @BugeyeInternalApi constructor(
        val key: String,
        val value: String,
        val timestampMillis: Long = System.currentTimeMillis(),
    )

    /** One page navigation observed while the visit was open. */
    public data class Navigation @BugeyeInternalApi constructor(
        val url: String,
        val phase: Phase,
        val timestampMillis: Long = System.currentTimeMillis(),
    )

    /** Where in its life a navigation was observed. */
    public enum class Phase {
        STARTED,
        FINISHED,

        /** A navigation the page asked for and was allowed to make. */
        REDIRECT,

        /** A navigation the host swallowed. */
        BLOCKED,

        /** `doUpdateVisitedHistory`. */
        HISTORY,
    }

    public companion object {
        /** The sentinel key used to record a `localStorage.clear()`. */
        public const val CLEAR_KEY: String = "localStorage.clear()"
    }
}

private val idGenerator = AtomicLong()

private fun nextId(): Long = idGenerator.incrementAndGet()
