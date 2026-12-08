import Foundation

/// Copied at one moment so the export does not race the app.
struct SessionSnapshot {
    var exchanges: [HttpExchange] = []
    var events: [EventEntry] = []
    var crashes: [CrashEntry] = []
    var webVisits: [WebVisit] = []
    var launchSamples: [SpecLaunchSample] = []
    var flagOverrides: [String: Bool] = [:]
    var mockRules: [MockRule] = []
    /// Their values are read at export time, off the main thread.
    var tools: [ToolItem] = []

    /// Main thread.
    static func current() -> SessionSnapshot {
        let launch = LaunchStats.shared.samples.flatMap { metric, samples in
            samples.map {
                SpecLaunchSample(
                    metric: metric.specName, durationMs: $0.durationMs,
                    timestamp: $0.timestamp, prewarmed: $0.prewarmed)
            }
        }.sorted { $0.timestamp < $1.timestamp }
        return SessionSnapshot(
            exchanges: TrafficLog.shared.transactions,
            events: EventLog.shared.records + SdkEventLog.shared.eventsBySdk.values.flatMap { $0 },
            crashes: CrashLog.shared.records,
            webVisits: WebTrail.shared.sessions,
            launchSamples: launch,
            flagOverrides: FlagBoard.shared.currentOverrides,
            mockRules: MockBook.shared.rules,
            tools: ToolRegistry.shared.all)
    }
}
