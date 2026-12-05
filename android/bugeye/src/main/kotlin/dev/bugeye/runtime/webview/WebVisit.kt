package dev.bugeye.runtime.webview

import dev.bugeye.webview.NavigationPhase
import java.util.concurrent.atomic.AtomicLong

internal data class WebVisit(
    val title: String,
    val requestedUrl: String,
    val loadedUrl: String,
    val attributes: Map<String, String> = emptyMap(),
    val authToken: String = "",
    val payload: String? = null,
    val owner: Any? = null,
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
        const val CLEAR_KEY: String = "localStorage.clear()"
    }
}

private val idGenerator = AtomicLong()

private fun nextId(): Long = idGenerator.incrementAndGet()
