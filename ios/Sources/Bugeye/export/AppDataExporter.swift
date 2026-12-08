import Foundation

/// Spec: `app-data.schema.json`. Values are null when absent; an item that failed carries `error`.
struct AppDataDocument: Codable {
    struct Info: Codable, Equatable {
        var id: String
        var section: String
        var title: String
        var value: String?
        var masked: Bool?
        var error: String?
    }

    struct Choice: Codable, Equatable {
        var id: String
        var section: String
        var title: String
        var value: String?
        var error: String?
    }

    struct Entry: Codable, Equatable {
        var id: String
        var title: String
        var contentType: String
        var body: String?
        var error: String?
    }

    var info: [Info]
    var choices: [Choice]
    var data: [Entry]

    private enum Keys: String, CodingKey { case info, choices, data }
    private enum ItemKeys: String, CodingKey { case id, section, title, value, masked, error, contentType, body }

    init(info: [Info], choices: [Choice], data: [Entry]) {
        self.info = info
        self.choices = choices
        self.data = data
    }

    // The arrays are required; an entry with a bad id or a missing field is dropped.
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        func valid<Item: Decodable>(_ items: [Lossy<Item>], _ id: (Item) -> String) -> [Item] {
            items.compactMap(\.value).filter { ToolRegistry.isValidId(id($0)) }
        }
        info = valid(try c.decode([Lossy<Info>].self, forKey: .info), \.id)
        choices = valid(try c.decode([Lossy<Choice>].self, forKey: .choices), \.id)
        data = valid(try c.decode([Lossy<Entry>].self, forKey: .data), \.id)
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: Keys.self)
        var infoList = c.nestedUnkeyedContainer(forKey: .info)
        for item in info {
            var e = infoList.nestedContainer(keyedBy: ItemKeys.self)
            try e.encode(item.id, forKey: .id)
            try e.encode(item.section, forKey: .section)
            try e.encode(item.title, forKey: .title)
            try e.encode(item.value, forKey: .value)
            try e.encodeIfPresent(item.masked, forKey: .masked)
            try e.encodeIfPresent(item.error, forKey: .error)
        }
        var choiceList = c.nestedUnkeyedContainer(forKey: .choices)
        for item in choices {
            var e = choiceList.nestedContainer(keyedBy: ItemKeys.self)
            try e.encode(item.id, forKey: .id)
            try e.encode(item.section, forKey: .section)
            try e.encode(item.title, forKey: .title)
            try e.encode(item.value, forKey: .value)
            try e.encodeIfPresent(item.error, forKey: .error)
        }
        var dataList = c.nestedUnkeyedContainer(forKey: .data)
        for item in data {
            var e = dataList.nestedContainer(keyedBy: ItemKeys.self)
            try e.encode(item.id, forKey: .id)
            try e.encode(item.title, forKey: .title)
            try e.encode(item.contentType, forKey: .contentType)
            try e.encode(item.body, forKey: .body)
            try e.encodeIfPresent(item.error, forKey: .error)
        }
    }
}

enum AppDataExporter {
    static let fileName = "app-data.json"
    static let format = "bugeye/app-data"
    /// Session data longer than this, in UTF-8, is left out.
    static let bodyLimit = 256 * 1024

    static func data(for tools: [ToolItem], masked: Bool) -> Data? {
        document(for: tools, masked: masked).flatMap { SpecFile.encodeDocument(format: format, body: $0) }
    }

    /// Nil when no info, choice or session data is registered. Every read starts at once, so this waits
    /// about 2 s at most; call it off the main thread.
    static func document(for tools: [ToolItem], masked: Bool) -> AppDataDocument? {
        var reads: [String: Pending<String?>] = [:]
        for item in tools {
            switch item.kind {
            // A secret is never read for an export: it would only be masked.
            case .info(true, _): continue
            case .info(_, let value): reads[item.id] = ToolCalls.start(limit: ToolCalls.readLimit, value)
            case .choice(_, _, let current, _): reads[item.id] = ToolCalls.start(limit: ToolCalls.readLimit, current)
            case .sessionData(_, let data): reads[item.id] = ToolCalls.start(limit: ToolCalls.readLimit, data)
            case .action, .form, .callAction, .screen: continue
            }
        }
        var document = AppDataDocument(info: [], choices: [], data: [])
        for item in tools {
            let outcome = reads[item.id]?.wait()
            switch item.kind {
            case .info(let secret, _):
                document.info.append(info(item, secret: secret, outcome: outcome, masked: masked))
            case .choice:
                let (value, error) = split(outcome)
                document.choices.append(
                    .init(id: item.id, section: item.section ?? "", title: item.title, value: value, error: error))
            case .sessionData(let contentType, _):
                if let entry = entry(item, contentType: contentType, outcome: outcome, masked: masked) {
                    document.data.append(entry)
                }
            case .action, .form, .callAction, .screen: continue
            }
        }
        let exported = tools.contains {
            switch $0.kind {
            case .info, .choice, .sessionData: return true
            default: return false
            }
        }
        return exported ? document : nil
    }

    private static func info(
        _ item: ToolItem, secret: Bool, outcome: ToolCalls.Outcome<String?>?, masked: Bool
    ) -> AppDataDocument.Info {
        let section = item.section ?? ""
        if secret { return .init(id: item.id, section: section, title: item.title, value: Redactor.mask, masked: true) }
        let (value, error) = split(outcome)
        let sensitive = Redactor.isSensitiveName(item.id) || Redactor.isSensitiveName(item.title)
        guard masked, sensitive, value != nil else {
            return .init(id: item.id, section: section, title: item.title, value: value, error: error)
        }
        return .init(id: item.id, section: section, title: item.title, value: Redactor.mask, masked: true)
    }

    /// Nil leaves the entry out.
    private static func entry(
        _ item: ToolItem, contentType: String, outcome: ToolCalls.Outcome<String?>?, masked: Bool
    ) -> AppDataDocument.Entry? {
        func failed(_ error: String) -> AppDataDocument.Entry {
            .init(id: item.id, title: item.title, contentType: contentType, body: nil, error: error)
        }
        switch outcome {
        case .value(let body?)?:
            if body.utf8.count > bodyLimit { return failed("too-large") }
            let shown = masked ? Redactor.maskBody(body, contentType: contentType) : body
            return .init(id: item.id, title: item.title, contentType: contentType, body: shown)
        case .value(nil)?, nil: return nil
        case .timedOut?: return failed("timeout")
        case .failed?: return failed("failed")
        }
    }

    private static func split(_ outcome: ToolCalls.Outcome<String?>?) -> (value: String?, error: String?) {
        switch outcome {
        case .value(let value)?: return (value, nil)
        case .timedOut?: return (nil, "timeout")
        case .failed?: return (nil, "failed")
        case nil: return (nil, nil)
        }
    }
}
