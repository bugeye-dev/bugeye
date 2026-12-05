import Foundation
import Combine
import UIKit

/// Samples update on main at once. File work runs on the I/O queue, with writes coalesced.
final class LaunchStats: ObservableObject {
    static let shared = LaunchStats(fileURL: BugeyeStorage.fileURL("launch-stats.json"),
                                    legacyFileURL: BugeyeStorage.legacyDirectory?.appendingPathComponent("bugeye_benchmarks.json"))
    static let maxSamples = 11

    /// Main thread only.
    @Published private(set) var samples: [LaunchMetric: [LaunchSample]] = [:]

    @Published private(set) var readOnlyReason: ReadOnlyReason?

    private let file: SpecFile?
    private let legacyFileURL: URL?
    /// On `ioQueue` only: the file's flat list, oldest first.
    private var onDisk: [SpecLaunchSample] = []
    private var coalescer: WriteCoalescer!
    private var observers: [NSObjectProtocol] = []

    init(fileURL: URL?, legacyFileURL: URL? = nil, writeDelay: TimeInterval = 1) {
        file = fileURL.map { SpecFile(url: $0, format: "bugeye/launch-stats") }
        self.legacyFileURL = legacyFileURL
        coalescer = WriteCoalescer(queue: BugeyeStorage.ioQueue, delay: writeDelay) { [weak self] in self?.write() }
        file?.onNoticeChange = { [weak self] in self?.publishNotice() }
        BugeyeStorage.ioQueue.async { [self] in load() }
        observers.append(BugeyeStorage.reloadWhenProtectedDataAvailable(on: BugeyeStorage.ioQueue) { [weak self] in self?.retryLoad() })
        observers.append(NotificationCenter.default.addObserver(forName: UIApplication.didEnterBackgroundNotification,
                                                                object: nil, queue: .main) { [weak self] _ in
            BugeyeStorage.flushInBackground(on: BugeyeStorage.ioQueue) { self?.coalescer.runNow() }
        })
    }

    deinit { for observer in observers { NotificationCenter.default.removeObserver(observer) } }

    func flush() {
        BugeyeStorage.sync { _ = coalescer.runNow() }
    }

    /// On the I/O queue.
    private func write() {
        file?.writeDocument(LaunchStatsDocument(samples: onDisk))
    }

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
            coalescer.markDirty()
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
            coalescer.cancel()
            file?.remove()
        }
    }

    private func load() {
        guard let file else { return }
        if let legacyFileURL { LegacyMigration.migrateLaunchStats(from: legacyFileURL, to: file) }
        merge(file.readDocument(LaunchStatsDocument.self))
    }

    /// Protected data is readable now: retry a failed read and write what was added since.
    private func retryLoad() {
        guard let file, file.readOnlyReason == .unreadable else { return }
        merge(file.readDocument(LaunchStatsDocument.self))
        coalescer.markDirty()
    }

    private func publishNotice() {
        let reason = file?.noticeReason
        DispatchQueue.main.async { [self] in readOnlyReason = reason }
    }

    private func merge(_ read: SpecFile.DocumentRead<LaunchStatsDocument>) {
        let reason = file?.noticeReason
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
