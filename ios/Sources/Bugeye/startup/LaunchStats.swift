import Foundation
import Combine
import UIKit

/// Launch timings (`launch-stats.json`). The in-memory samples update at once on the caller's
/// thread (main); the file is read and written on the I/O queue.
final class LaunchStats: ObservableObject {
    static let shared = LaunchStats(fileURL: BugeyeStorage.fileURL("launch-stats.json"),
                                    legacyFileURL: BugeyeStorage.legacyDirectory?.appendingPathComponent("bugeye_benchmarks.json"))
    static let maxSamples = 11

    /// Newest first per metric. Main thread only.
    @Published private(set) var samples: [LaunchMetric: [LaunchSample]] = [:]

    /// Why changes are not being saved, if they are not. Published on main after the load.
    @Published private(set) var readOnlyReason: ReadOnlyReason?

    private let file: SpecFile?
    private let legacyFileURL: URL?
    /// On `ioQueue` only: the file's flat list, oldest first.
    private var onDisk: [SpecLaunchSample] = []
    private var observers: [NSObjectProtocol] = []

    init(fileURL: URL?, legacyFileURL: URL? = nil) {
        file = fileURL.map { SpecFile(url: $0, format: "bugeye/launch-stats") }
        self.legacyFileURL = legacyFileURL
        BugeyeStorage.ioQueue.async { [self] in load() }
        observers.append(BugeyeStorage.reloadWhenProtectedDataAvailable(on: BugeyeStorage.ioQueue) { [weak self] in self?.retryLoad() })
    }

    deinit { for observer in observers { NotificationCenter.default.removeObserver(observer) } }

    /// Waits for pending I/O. Tests only.
    func flush() { BugeyeStorage.flush() }

    func add(_ metric: LaunchMetric, durationMs: Int, prewarmed: Bool = false) {
        guard durationMs >= 0 else { return }
        let sample = LaunchSample(durationMs: durationMs, timestamp: Date(), prewarmed: prewarmed)
        var list = samples[metric] ?? []
        list.insert(sample, at: 0)
        samples[metric] = Array(list.prefix(Self.maxSamples))
        let record = SpecLaunchSample(metric: metric.specName, durationMs: durationMs,
                                      timestamp: sample.timestamp, prewarmed: prewarmed)
        BugeyeStorage.ioQueue.async { [self] in
            onDisk.append(record)
            onDisk = LaunchStatsDocument(samples: onDisk).trimmed(perMetric: Self.maxSamples)
            file?.writeDocument(LaunchStatsDocument(samples: onDisk))
        }
    }

    func average(_ metric: LaunchMetric) -> Int? {
        guard let list = samples[metric], !list.isEmpty else { return nil }
        return Int((Double(list.map(\.durationMs).reduce(0, +)) / Double(list.count)).rounded())
    }

    func clear() {
        samples = [:]
        BugeyeStorage.ioQueue.async { [self] in
            onDisk = []
            file?.remove()
        }
    }

    private func load() {
        guard let file else { return }
        if let legacyFileURL { LegacyMigration.migrateLaunchStats(from: legacyFileURL, to: file) }
        merge(file.readDocument(LaunchStatsDocument.self))
    }

    /// Protected data became available: read again if the first read failed, and write what was added since.
    private func retryLoad() {
        guard let file, file.readOnlyReason == .unreadable else { return }
        merge(file.readDocument(LaunchStatsDocument.self))
        file.writeDocument(LaunchStatsDocument(samples: onDisk))
    }

    private func merge(_ read: SpecFile.DocumentRead<LaunchStatsDocument>) {
        let reason = file?.readOnlyReason
        guard case .loaded(let document) = read else {
            DispatchQueue.main.async { self.readOnlyReason = reason }
            return
        }
        let trimmed = document.trimmed(perMetric: Self.maxSamples)
        // Samples taken before the load finished are already in `onDisk`, after the loaded ones.
        onDisk = LaunchStatsDocument(samples: trimmed + onDisk).trimmed(perMetric: Self.maxSamples)
        DispatchQueue.main.async { [self] in
            readOnlyReason = reason
            for metric in LaunchMetric.allCases {
                let older = trimmed.filter { $0.metric == metric.specName }.reversed().map {
                    LaunchSample(durationMs: $0.durationMs, timestamp: $0.timestamp, prewarmed: $0.prewarmed)
                }
                guard !older.isEmpty else { continue }
                samples[metric] = Array(((samples[metric] ?? []) + older).prefix(Self.maxSamples))
            }
        }
    }
}
