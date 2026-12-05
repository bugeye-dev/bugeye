import Foundation

/// One-time conversion of the pre-spec stores to spec v1 (see `spec/MIGRATION.md`).
///
/// Each `migrate...` runs on the I/O queue at the start of its store's first load. It converts
/// only when the new file does not exist yet and the old store does, writes the new file
/// atomically, and only then deletes the old store. If anything fails the old store stays where
/// it is, untouched. Running it again is a no-op.
enum LegacyMigration {

    // MARK: - Crash log

    static func migrateCrashes(from legacy: URL, to file: SpecFile) {
        guard !file.exists, let data = try? Data(contentsOf: legacy) else { return }
        let lines = data.split(separator: 0x0A).filter { !$0.allSatisfy { $0 == 0x20 || $0 == 0x0D } }
        let decoder = SpecJSON.makeDecoder()
        // Oldest first on disk. A bad line costs only itself.
        var entries = lines.compactMap { try? decoder.decode(LegacyCrash.self, from: Data($0)).entry }
        if !lines.isEmpty && entries.isEmpty { return }
        entries.reverse()
        CrashLog.trim(&entries)
        let encoder = SpecJSON.makeEncoder()
        let encoded = entries.reversed().compactMap { try? encoder.encode($0.capped()) }
        guard file.rewrite(lines: encoded) else { return }
        try? FileManager.default.removeItem(at: legacy)
    }

    private struct LegacyCrash: Decodable {
        let id: UUID?
        let kind: String
        let type: String
        let message: String?
        let stackTrace: String?
        let threadName: String?
        let timestamp: Double
        let details: [String: String]?

        var entry: CrashEntry {
            // Old files could not tell logCrash entries apart from uncaught ones, and an unknown
            // kind falls back to handledError, as it did.
            CrashEntry(id: id ?? UUID(),
                       kind: CrashEntry.Kind(rawValue: kind) ?? .handledError,
                       type: type, message: message, stackTrace: stackTrace, threadName: threadName,
                       timestamp: Date(timeIntervalSince1970: max(0, timestamp) / 1000),
                       details: details ?? [:])
        }
    }

    // MARK: - Mock rules

    static let legacyMockRulesKey = "bugeye.mockRules"
    /// Legacy rules that could not be converted are kept here, as the original JSON list, so
    /// migration never deletes a rule the user wrote.
    static let unconvertedMockRulesKey = "bugeye.mockRules.unconverted"

    static func migrateMockRules(from defaults: UserDefaults, to file: SpecFile) {
        guard !file.exists, let data = defaults.data(forKey: legacyMockRulesKey) else { return }
        guard let list = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] else { return }
        let converted = list.map(convertMockRule)
        let rules = converted.compactMap { $0 }
        if !list.isEmpty && rules.isEmpty { return }
        guard file.writeDocument(MockRulesDocument(rules: rules)) else { return }
        if rules.count != list.count {
            let failed = zip(list, converted).filter { $1 == nil }.map(\.0)
            var kept = (defaults.data(forKey: unconvertedMockRulesKey))
                .flatMap { (try? JSONSerialization.jsonObject(with: $0)) as? [[String: Any]] } ?? []
            kept += failed
            guard let keptData = try? JSONSerialization.data(withJSONObject: kept) else { return }
            defaults.set(keptData, forKey: unconvertedMockRulesKey)
        }
        defaults.removeObject(forKey: legacyMockRulesKey)
    }

    /// The old iOS action was Swift's synthesised enum JSON: `{"mock":{"statusCode":..,...}}`,
    /// `{"fail":{}}`, `{"passthrough":{}}`.
    private static func convertMockRule(_ old: [String: Any]) -> MockRule? {
        guard let name = old["name"] as? String, let action = old["action"] as? [String: Any] else { return nil }
        let converted: MockRule.Action
        if let mock = action["mock"] as? [String: Any] {
            let status = (mock["statusCode"] as? Int) ?? 200
            let contentType = (mock["contentType"] as? String) ?? ""
            let headers = contentType.isEmpty ? [] : [MockHeader(name: "Content-Type", value: contentType)]
            converted = .respond(status: min(max(status, 100), 599), headers: headers,
                                 body: (mock["body"] as? String) ?? "")
        } else if action["fail"] != nil {
            let message = (old["failureMessage"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
            if let message, !message.isEmpty {
                converted = .fail(error: .custom, message: message)
            } else {
                converted = .fail(error: .connectionLost)
            }
        } else if action["passthrough"] != nil {
            converted = .passthrough
        } else {
            return nil
        }
        let method = (old["method"] as? String)?.trimmingCharacters(in: .whitespaces).uppercased()
        let pattern = ((old["pattern"] as? String) ?? "").trimmingCharacters(in: .whitespaces)
        return MockRule(id: (old["id"] as? String).flatMap(UUID.init(uuidString:)) ?? UUID(),
                        name: name,
                        enabled: (old["enabled"] as? Bool) ?? true,
                        method: (method?.isEmpty == false) ? method : nil,
                        url: .init(type: (old["isRegex"] as? Bool) == true ? .regex : .contains, value: pattern),
                        action: converted,
                        delayMs: max(0, (old["latencyMs"] as? Int) ?? 0))
    }

    // MARK: - Flags

    static let legacyFlagPrefix = "bugeye.flag."

    static func migrateFlags(from defaults: UserDefaults, to file: SpecFile) {
        guard !file.exists else { return }
        var overrides: [String: Bool] = [:]
        var keys: [String] = []
        for (key, value) in defaults.dictionaryRepresentation() where key.hasPrefix(legacyFlagPrefix) {
            keys.append(key)
            if let flag = value as? Bool { overrides[String(key.dropFirst(legacyFlagPrefix.count))] = flag }
        }
        guard !keys.isEmpty else { return }
        guard file.writeDocument(FlagsDocument(overrides: overrides)) else { return }
        keys.forEach(defaults.removeObject(forKey:))
    }

    // MARK: - Web trail

    static func migrateWebTrail(from legacy: URL, to file: SpecFile) {
        // The legacy file may hold auth tokens. Once the new file exists it is deleted on every
        // start, so a delete that failed once cannot leave it behind (spec/MIGRATION.md).
        if file.exists {
            try? FileManager.default.removeItem(at: legacy)
            return
        }
        guard let data = try? Data(contentsOf: legacy) else { return }
        guard let list = (try? JSONSerialization.jsonObject(with: data)) as? [Any] else { return }
        let decoded = (try? SpecJSON.makeDecoder().decode([Lossy<LegacyVisit>].self, from: data)) ?? []
        // Re-mask everything on the way through: old files kept tokens, raw URLs and raw values.
        let visits = decoded.compactMap { $0.value?.visit.persistable }.suffix(WebTrail.maxSessions)
        if !list.isEmpty && visits.isEmpty { return }
        guard file.writeDocument(WebTrailDocument(visits: Array(visits))) else { return }
        try? FileManager.default.removeItem(at: legacy)
    }

    private struct LegacyVisit: Decodable {
        struct Write: Decodable {
            let operation: String
            let key: String?
            let value: String?
            let timestamp: Date
        }
        struct Step: Decodable {
            let url: String
            let phase: String
            let timestamp: Date
        }
        let id: UUID
        let startedAt: Date
        let requestedURL: String
        let title: String?
        let localStorage: [Write]?
        let navigations: [Step]?

        var visit: WebVisit {
            let phases: [String: NavigationPhase] = ["requested": .requested, "committed": .committed,
                                                    "finished": .finished, "openedInSafari": .openedInSafari]
            let writes: [WebVisit.StorageWrite] = (localStorage ?? []).compactMap {
                guard let op = StorageOperation(rawValue: $0.operation) else { return nil }
                return WebVisit.StorageWrite(operation: op, key: $0.key, value: $0.value, timestamp: $0.timestamp)
            }
            let steps: [WebVisit.Navigation] = (navigations ?? []).compactMap {
                guard let phase = phases[$0.phase] else { return nil }
                return WebVisit.Navigation(url: $0.url, phase: phase, timestamp: $0.timestamp)
            }
            // The stored authToken (if any) is deliberately not read.
            return WebVisit(id: id, startedAt: startedAt, requestedURL: requestedURL, authToken: nil,
                            title: title, attributes: nil, localStorage: writes, navigations: steps)
        }
    }

    // MARK: - Launch stats

    static func migrateLaunchStats(from legacy: URL, to file: SpecFile) {
        guard !file.exists, let data = try? Data(contentsOf: legacy) else { return }
        guard let keyed = try? SpecJSON.makeDecoder().decode([String: [LegacySample]].self, from: data) else { return }
        let names = ["COLD_START": "coldStart", "WARM_START": "warmStart", "HOT_START": "hotStart",
                     "FULLY_DRAWN": "fullyDrawn"]
        var flat: [SpecLaunchSample] = []
        for (key, list) in keyed {
            guard let metric = names[key] else { continue }
            flat += list.map {
                SpecLaunchSample(metric: metric, durationMs: max(0, $0.durationMs), timestamp: $0.timestamp,
                                 prewarmed: $0.prewarmed ?? false)
            }
        }
        flat.sort { $0.timestamp < $1.timestamp }
        let document = LaunchStatsDocument(samples: LaunchStatsDocument(samples: flat).trimmed(perMetric: LaunchStats.maxSamples))
        guard file.writeDocument(document) else { return }
        try? FileManager.default.removeItem(at: legacy)
    }

    private struct LegacySample: Decodable {
        let durationMs: Int
        let timestamp: Date
        let prewarmed: Bool?
    }

    // MARK: - Exit watch

    static func migrateSessionState(from legacy: URL, to file: SpecFile) {
        guard !file.exists, let data = try? Data(contentsOf: legacy),
              let marker = try? SpecJSON.makeDecoder().decode(ExitMarker.self, from: data) else { return }
        guard file.writeDocument(SessionStateDocument(marker: marker)) else { return }
        try? FileManager.default.removeItem(at: legacy)
    }

    // MARK: - UI preferences

    /// Moves keys the old builds wrote to `UserDefaults.standard` into Bugeye's own suite.
    static func migratePreferences(keys: [String], from source: UserDefaults = .standard,
                                   to destination: UserDefaults = BugeyeStorage.preferences) {
        for key in keys {
            guard let value = source.object(forKey: key) else { continue }
            if destination.object(forKey: key) == nil { destination.set(value, forKey: key) }
            source.removeObject(forKey: key)
        }
    }
}
