package dev.bugeye.runtime.webview

import dev.bugeye.webview.NavigationPhase
import java.util.concurrent.atomic.AtomicLong

/**
 * One WebView the host opened: the URL that reached `loadUrl()`, the token it handed over, what it
 * wrote into `localStorage` and where the page navigated afterwards.
 */
internal data class WebVisit(
    val title: String,
    /** The URL as the caller passed it, before extra parameters were appended. */
    val requestedUrl: String,
    val loadedUrl: String,
    val attributes: Map<String, String> = emptyMap(),
    /** Never written to disk. */
    val authToken: String = "",
    /** Never written to disk. */
    val payload: String? = null,
    val localStorage: List<LocalStorageEntry> = emptyList(),
    val navigations: List<Navigation> = emptyList(),
    val id: Long = nextId(),
    val timestampMillis: Long = System.currentTimeMillis(),
) {

    data class LocalStorageEntry(
        val key: String,
        val value: String,
        val timestampMillis: Long = System.currentTimeMillis(),
    )

    data class Navigation(
        val url: String,
        val phase: NavigationPhase,
        val timestampMillis: Long = System.currentTimeMillis(),
    )

    companion object {
        /** The key that stands for a `localStorage.clear()`. */
        const val CLEAR_KEY: String = "localStorage.clear()"
    }
}

private val idGenerator = AtomicLong()

private fun nextId(): Long = idGenerator.incrementAndGet()
