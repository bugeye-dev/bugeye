import Foundation
import Combine
import UIKit

final class LaunchStats: ObservableObject {
    static let shared = LaunchStats(fileURL: LaunchStats.defaultFileURL)
    static let maxSamples = 11

    /// Newest first per metric. Main thread only.
    @Published private(set) var samples: [LaunchMetric: [LaunchSample]] = [:]

    private let fileURL: URL?

    private static var defaultFileURL: URL? {
        guard let directory = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first else {
            return nil
        }
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        return directory.appendingPathComponent("bugeye_benchmarks.json")
    }

    init(fileURL: URL?) {
        self.fileURL = fileURL
        guard let fileURL, let data = try? Data(contentsOf: fileURL),
              let decoded = try? Self.decoder.decode([String: [LaunchSample]].self, from: data) else { return }
        // Keyed by raw value so a metric renamed or retired later is dropped instead of failing the load.
        for (key, list) in decoded {
            if let metric = LaunchMetric(rawValue: key) {
                samples[metric] = Array(list.prefix(Self.maxSamples))
            }
        }
    }

    func add(_ metric: LaunchMetric, durationMs: Int, prewarmed: Bool = false) {
        guard durationMs >= 0 else { return }
        var list = samples[metric] ?? []
        list.insert(LaunchSample(durationMs: durationMs, timestamp: Date(), prewarmed: prewarmed), at: 0)
        samples[metric] = Array(list.prefix(Self.maxSamples))
        persist()
    }

    func average(_ metric: LaunchMetric) -> Int? {
        guard let list = samples[metric], !list.isEmpty else { return nil }
        return Int((Double(list.map(\.durationMs).reduce(0, +)) / Double(list.count)).rounded())
    }

    func clear() {
        samples = [:]
        if let fileURL { try? FileManager.default.removeItem(at: fileURL) }
    }

    /// Synchronous and tiny (at most 44 samples): a launch sample must not be lost if the app is
    /// killed straight after.
    private func persist() {
        guard let fileURL else { return }
        let keyed = Dictionary(uniqueKeysWithValues: samples.map { ($0.key.rawValue, $0.value) })
        if let data = try? Self.encoder.encode(keyed) {
            try? data.write(to: fileURL, options: .atomic)
        }
    }

    private static let encoder: JSONEncoder = {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .millisecondsSince1970
        encoder.outputFormatting = .sortedKeys
        return encoder
    }()

    private static let decoder: JSONDecoder = {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .millisecondsSince1970
        return decoder
    }()
}
