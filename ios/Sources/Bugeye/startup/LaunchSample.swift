import Foundation
import Combine
import UIKit

enum LaunchMetric: String, CaseIterable, Identifiable {
    case coldStart = "COLD_START"
    case hotStart = "HOT_START"
    case fullyDrawn = "FULLY_DRAWN"

    var id: String { rawValue }

    /// The spec v1 `metric` name.
    var specName: String {
        switch self {
        case .coldStart: return "coldStart"
        case .hotStart: return "hotStart"
        case .fullyDrawn: return "fullyDrawn"
        }
    }

    var title: String {
        switch self {
        case .coldStart: return "Cold start"
        case .hotStart: return "Hot start"
        case .fullyDrawn: return "Time to fully drawn"
        }
    }

    var subtitle: String {
        switch self {
        case .coldStart: return "Process created fresh, to the first frame of the app"
        case .hotStart: return "App brought back from the background"
        case .fullyDrawn: return "Launch to the first screen reporting its content is drawn (Bugeye.markFullyDrawn)"
        }
    }
}

struct LaunchSample: Equatable {
    let durationMs: Int
    let timestamp: Date
    /// Cold start measured from app init because iOS had prewarmed the process.
    var prewarmed = false
}

/// One entry of the spec's flat `samples` list. Metrics this platform does not measure
/// (`warmStart`, `milestone`) are kept as they are, so they survive a rewrite.
struct SpecLaunchSample: Codable, Equatable {
    var metric: String
    var name: String?
    var durationMs: Int
    var timestamp: Date
    var prewarmed: Bool

    private enum Keys: String, CodingKey { case metric, name, durationMs, timestamp, prewarmed }
    static let metrics: Set<String> = ["coldStart", "warmStart", "hotStart", "fullyDrawn", "milestone"]

    init(metric: String, name: String? = nil, durationMs: Int, timestamp: Date, prewarmed: Bool = false) {
        self.metric = metric
        self.name = name
        self.durationMs = durationMs
        self.timestamp = timestamp
        self.prewarmed = prewarmed
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        metric = try c.decode(String.self, forKey: .metric)
        guard Self.metrics.contains(metric) else {
            throw DecodingError.dataCorruptedError(forKey: .metric, in: c, debugDescription: "unknown metric")
        }
        name = try c.decodeIfPresent(String.self, forKey: .name)
        if name?.isEmpty == true || (metric == "milestone" && name == nil) {
            throw DecodingError.dataCorruptedError(forKey: .name, in: c, debugDescription: "milestone needs a name")
        }
        durationMs = try c.decodeDuration(forKey: .durationMs)
        timestamp = try c.decodeInstant(forKey: .timestamp)
        prewarmed = try c.decodeIfPresent(Bool.self, forKey: .prewarmed) ?? false
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: Keys.self)
        try c.encode(metric, forKey: .metric)
        try c.encodeIfPresent(name, forKey: .name)
        try c.encode(durationMs, forKey: .durationMs)
        try c.encode(SpecJSON.milliseconds(timestamp), forKey: .timestamp)
        if prewarmed { try c.encode(true, forKey: .prewarmed) }
    }
}

/// The `launch-stats.json` body.
struct LaunchStatsDocument: Codable, ReportsUnderstanding {
    var samples: [SpecLaunchSample]
    /// False when a sample was skipped for content this build does not know, or the file has an unknown key.
    private(set) var isFullyUnderstood = true

    private enum Keys: String, CodingKey { case samples }

    init(samples: [SpecLaunchSample]) { self.samples = samples }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        let records = try c.decode([LossyRecord<SpecLaunchSample>].self, forKey: .samples)
        samples = records.compactMap(\.value)
        isFullyUnderstood = records.allSatisfy(\.isUnderstood) && !decoder.hasUnknownKey(besides: ["samples"])
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: Keys.self)
        try c.encode(samples, forKey: .samples)
    }

    /// Newest `limit` samples per metric (per name for milestones), oldest first.
    func trimmed(perMetric limit: Int) -> [SpecLaunchSample] {
        var seen: [String: Int] = [:]
        var keep = [SpecLaunchSample]()
        for sample in samples.reversed() {
            let key = sample.metric + "|" + (sample.name ?? "")
            seen[key, default: 0] += 1
            if seen[key]! <= limit { keep.append(sample) }
        }
        return keep.reversed()
    }
}
