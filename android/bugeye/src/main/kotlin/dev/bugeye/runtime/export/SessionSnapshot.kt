package dev.bugeye.runtime.export

import dev.bugeye.runtime.events.EventEntry
import dev.bugeye.network.HttpExchange
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.mocking.MockRule
import dev.bugeye.runtime.startup.LaunchRecord
import dev.bugeye.runtime.webview.WebSession

/** Everything a session export reads, copied at one moment so the export does not race the app. */
internal data class SessionSnapshot(
    /** Newest first, as the log holds them. */
    val exchanges: List<HttpExchange> = emptyList(),
    /** Newest first. */
    val events: List<EventEntry> = emptyList(),
    /** The stored crash log lines, oldest first, header excluded. */
    val crashLines: List<String> = emptyList(),
    /** Newest first. */
    val webVisits: List<WebSession> = emptyList(),
    /** Oldest first. */
    val launchRecords: List<LaunchRecord> = emptyList(),
    val flagOverrides: Map<String, Boolean> = emptyMap(),
    val mockRules: List<MockRule> = emptyList(),
) {
    companion object {
        /** The live stores. */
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
