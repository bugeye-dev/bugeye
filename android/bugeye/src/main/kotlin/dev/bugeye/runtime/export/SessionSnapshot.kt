package dev.bugeye.runtime.export

import dev.bugeye.network.HttpExchange
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.events.EventEntry
import dev.bugeye.runtime.mocking.MockRule
import dev.bugeye.runtime.startup.LaunchRecord
import dev.bugeye.runtime.tools.AppDataSnapshot
import dev.bugeye.runtime.webview.WebSession

internal data class SessionSnapshot(
    val exchanges: List<HttpExchange> = emptyList(),
    val events: List<EventEntry> = emptyList(),
    val crashLines: List<String> = emptyList(),
    val webVisits: List<WebSession> = emptyList(),
    val launchRecords: List<LaunchRecord> = emptyList(),
    val flagOverrides: Map<String, Boolean> = emptyMap(),
    val mockRules: List<MockRule> = emptyList(),
    /** Null when the app registered nothing to export. */
    val appData: AppDataSnapshot? = null,
) {
    companion object {
        fun current(hub: BugeyeHub): SessionSnapshot = SessionSnapshot(
            exchanges = hub.traffic.exchanges.value,
            events = hub.eventLog.events.value,
            crashLines = hub.crashLog.storedLines(),
            webVisits = hub.webTrail.sessions.value,
            launchRecords = hub.launchStats.samples.value.values.flatten()
                .map { LaunchRecord.of(it) }.sortedBy { it.timestampMillis },
            flagOverrides = hub.flagBoard.overrides.value,
            mockRules = hub.mockBook.rules.value,
        )
    }
}
