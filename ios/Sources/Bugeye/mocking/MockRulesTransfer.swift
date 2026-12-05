import Foundation

/// Why a mock rules document could not be imported.
enum MockImportError: Error, Equatable {
    /// Not JSON, not the `bugeye/mock-rules` format, or no `rules` list.
    case unreadable
    /// Written by a newer Bugeye than this one understands.
    case newerVersion(Int)

    var message: String {
        switch self {
        case .unreadable:
            return "This is not a Bugeye mock rules document."
        case .newerVersion(let version):
            return "These rules were saved with a newer Bugeye (format version \(version)). Update Bugeye to import them."
        }
    }
}

/// What importing a document added.
struct MockImportSummary: Equatable {
    var added: Int
    /// Rules in the document that failed validation and were left out.
    var skipped: Int
    /// Added rules that got a new id because theirs was already taken.
    var renumbered: Int

    var message: String {
        var text = added == 1 ? "Imported 1 rule" : "Imported \(added) rules"
        if skipped > 0 { text += ", skipped \(skipped) invalid" }
        return text
    }
}

/// Reads and writes the `bugeye/mock-rules` document for sharing, by the same rules as the file on disk.
enum MockRulesTransfer {
    /// The document for `rules`. A masked document hides secrets the way a masked session export does
    /// (see ``MockRule/masked()``); the rules on the device are untouched either way.
    static func exportData(_ rules: [MockRule], masked: Bool) -> Data? {
        SpecFile.encodeDocument(format: "bugeye/mock-rules",
                                body: MockRulesDocument(rules: masked ? rules.map { $0.masked() } : rules))
    }

    /// The valid rules in `data`, and how many entries were left out. A bad rule costs only itself;
    /// a wrong format or a newer version fails the whole import.
    static func parse(_ data: Data) throws -> (rules: [MockRule], skipped: Int) {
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
        let rules = list.rules.compactMap(\.value)
        return (rules, list.rules.count - rules.count)
    }

    private struct RuleList: Decodable {
        let rules: [Lossy<MockRule>]
    }
}

extension MockBook {
    /// Validates `data` as a mock rules document and appends its valid rules.
    func importDocument(_ data: Data) throws -> MockImportSummary {
        let parsed = try MockRulesTransfer.parse(data)
        let renumbered = append(parsed.rules)
        return MockImportSummary(added: parsed.rules.count, skipped: parsed.skipped, renumbered: renumbered)
    }
}
