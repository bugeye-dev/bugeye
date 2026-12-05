import Foundation

enum MockImportError: Error, Equatable {
    case unreadable
    case newerVersion(Int)
    case tooLarge
    case unreadableSource

    var message: String {
        switch self {
        case .unreadable:
            return "This is not a Bugeye mock rules document."
        case .newerVersion(let version):
            return "These rules were saved with a newer Bugeye (format version \(version)). Update Bugeye to import them."
        case .tooLarge:
            return "That file is too large to import (the limit is 5 MiB)."
        case .unreadableSource:
            return "Could not read that file."
        }
    }
}

struct MockImportSkip: Equatable {
    var position: Int
    var name: String?
    var reason: String

    var label: String { "#\(position)" + (name.map { " “\($0)”" } ?? "") + ": \(reason)" }
}

struct MockImportSummary: Equatable {
    var added: Int
    var skipped: Int
    var renumbered: Int
    var names: [String] = []
    var skips: [MockImportSkip] = []

    private static let listedLimit = 8

    var message: String {
        var text = added == 1 ? "Imported 1 rule" : "Imported \(added) rules"
        if skipped > 0 { text += ", skipped \(skipped) invalid" }
        return text
    }

    var detail: String {
        var lines = [message + "."]
        if !names.isEmpty {
            let shown = names.prefix(Self.listedLimit).map { "• " + ($0.isEmpty ? "(unnamed rule)" : $0) }
            lines.append(shown.joined(separator: "\n") + (names.count > Self.listedLimit ? "\n…and \(names.count - Self.listedLimit) more" : ""))
        }
        if !skips.isEmpty {
            let shown = skips.prefix(Self.listedLimit).map { "• " + $0.label }
            lines.append("Skipped:\n" + shown.joined(separator: "\n")
                         + (skips.count > Self.listedLimit ? "\n…and \(skips.count - Self.listedLimit) more" : ""))
        }
        if renumbered > 0 {
            lines.append(renumbered == 1 ? "1 rule got a new id because its id was already in use."
                                         : "\(renumbered) rules got new ids because their ids were already in use.")
        }
        return lines.joined(separator: "\n\n")
    }
}

enum MockRulesTransfer {
    static let maxImportBytes = 5 * 1_024 * 1_024

    static func exportData(_ rules: [MockRule], masked: Bool) -> Data? {
        SpecFile.encodeDocument(format: "bugeye/mock-rules",
                                body: MockRulesDocument(rules: masked ? rules.map { $0.masked() } : rules))
    }

    /// Blocking, so call off the main thread. The picker's copy is deleted whatever happens.
    static func readPickedCopy(at url: URL) throws -> Data {
        defer { try? FileManager.default.removeItem(at: url) }
        let size = (try? url.resourceValues(forKeys: [.fileSizeKey]))?.fileSize
        if let size, size > maxImportBytes { throw MockImportError.tooLarge }
        guard let handle = try? FileHandle(forReadingFrom: url) else { throw MockImportError.unreadableSource }
        defer { try? handle.close() }
        // One byte past the limit tells a growing or mis-reported file from one that fits.
        guard let data = try? handle.read(upToCount: maxImportBytes + 1) else { throw MockImportError.unreadableSource }
        if data.count > maxImportBytes { throw MockImportError.tooLarge }
        return data
    }

    /// A bad rule is skipped; a wrong format, newer version or oversized document fails the import.
    static func parse(_ data: Data) throws -> (rules: [MockRule], skips: [MockImportSkip]) {
        if data.count > maxImportBytes { throw MockImportError.tooLarge }
        guard let object = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              object["format"] as? String == "bugeye/mock-rules",
              let number = object["version"] as? NSNumber, CFGetTypeID(number) != CFBooleanGetTypeID(),
              number.intValue >= 1, Double(number.intValue) == number.doubleValue,
              object["rules"] is [Any] else {
            throw MockImportError.unreadable
        }
        if number.intValue > SpecFile.supportedVersion { throw MockImportError.newerVersion(number.intValue) }
        guard let list = try? SpecJSON.makeDecoder().decode(RuleList.self, from: data) else {
            throw MockImportError.unreadable
        }
        var rules: [MockRule] = []
        var skips: [MockImportSkip] = []
        for (index, attempt) in list.rules.enumerated() {
            switch attempt.result {
            case .success(let rule): rules.append(rule)
            case .failure(let error):
                skips.append(MockImportSkip(position: index + 1, name: attempt.name, reason: reason(for: error)))
            }
        }
        return (rules, skips)
    }

    static func reason(for error: Error) -> String {
        guard let error = error as? DecodingError else { return "invalid rule" }
        func field(_ path: [CodingKey]) -> String { path.last.map(\.stringValue) ?? "rule" }
        switch error {
        case .keyNotFound(let key, _): return "missing “\(key.stringValue)”"
        case .typeMismatch(_, let context), .valueNotFound(_, let context): return "wrong type for “\(field(context.codingPath))”"
        case .dataCorrupted(let context):
            let detail = context.debugDescription
            return detail.hasPrefix("The given data") ? "invalid “\(field(context.codingPath))”" : "\(detail) (\(field(context.codingPath)))"
        @unknown default: return "invalid rule"
        }
    }

    private struct Attempt: Decodable {
        let result: Result<MockRule, Error>
        let name: String?

        private enum NameKey: String, CodingKey { case name }

        init(from decoder: Decoder) throws {
            name = try? decoder.container(keyedBy: NameKey.self).decode(String.self, forKey: .name)
            result = Result { try MockRule(from: decoder) }
        }
    }

    private struct RuleList: Decodable {
        let rules: [Attempt]
    }
}

extension MockBook {
    func importDocument(_ data: Data) throws -> MockImportSummary {
        let parsed = try MockRulesTransfer.parse(data)
        let renumbered = append(parsed.rules)
        return MockImportSummary(added: parsed.rules.count, skipped: parsed.skips.count, renumbered: renumbered,
                                 names: parsed.rules.map(\.name), skips: parsed.skips)
    }
}
