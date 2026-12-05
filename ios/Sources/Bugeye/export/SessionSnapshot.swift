import Foundation

/// Everything a session export reads, copied at one moment so the export does not race the app.
struct SessionSnapshot {
    var exchanges: [HttpExchange] = []
    var events: [EventEntry] = []
    var sdkEvents: [SdkEvent] = []
    /// Newest first, as the log holds them.
    var crashes: [CrashEntry] = []
    /// Newest first.
    var webVisits: [WebVisit] = []
    var launchSamples: [SpecLaunchSample] = []
    var flagOverrides: [String: Bool] = [:]
    var mockRules: [MockRule] = []

    /// The live stores. Main thread.
    static func current() -> SessionSnapshot {
        let launch = LaunchStats.shared.samples.flatMap { metric, samples in
            samples.map { SpecLaunchSample(metric: metric.specName, durationMs: $0.durationMs,
                                           timestamp: $0.timestamp, prewarmed: $0.prewarmed) }
        }.sorted { $0.timestamp < $1.timestamp }
        return SessionSnapshot(exchanges: TrafficLog.shared.transactions,
                               events: EventLog.shared.records,
                               sdkEvents: SdkEventLog.shared.eventsBySdk.values.flatMap { $0 },
                               crashes: CrashLog.shared.records,
                               webVisits: WebTrail.shared.sessions,
                               launchSamples: launch,
                               flagOverrides: FlagBoard.shared.currentOverrides,
                               mockRules: MockBook.shared.rules)
    }
}
