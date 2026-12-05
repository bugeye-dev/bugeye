import Foundation
import Combine
import WebKit

enum StorageOperation: String { case set, remove, clear }

public enum NavigationPhase: String {
    /// Main-frame navigation the web view allowed (the initial load, a link, a redirect).
    case requested
    /// Refused in-app and handed to Safari instead.
    case openedInSafari
    case committed
    case finished
    /// The server redirected the main frame.
    case redirected
    /// Refused, and not opened anywhere else.
    case blocked
    /// The page changed its URL without loading (`pushState`, hash change).
    case historyUpdated

    /// The spec v1 `phase` name.
    var specName: String {
        switch self {
        case .requested: return "started"
        case .openedInSafari: return "openedExternally"
        case .committed: return "committed"
        case .finished: return "finished"
        case .redirected: return "redirected"
        case .blocked: return "blocked"
        case .historyUpdated: return "historyUpdated"
        }
    }

    init?(specName: String) {
        guard let phase = Self.all.first(where: { $0.specName == specName }) else { return nil }
        self = phase
    }

    private static let all: [NavigationPhase] = [.requested, .openedInSafari, .committed, .finished,
                                                 .redirected, .blocked, .historyUpdated]
}

struct WebVisit: Identifiable, Equatable {
    struct StorageWrite: Equatable {
        let operation: StorageOperation
        let key: String?
        let value: String?
        let timestamp: Date
    }

    struct Navigation: Equatable {
        let url: String
        let phase: NavigationPhase
        let timestamp: Date
    }

    var id = UUID()
    let startedAt: Date
    var requestedURL: String
    /// Auth token the host passed when the page was opened, if any. Kept in memory for this
    /// process only: it is never written to disk and never read back.
    var authToken: String? = nil
    var title: String?
    /// Host-supplied labels for the visit (spec `attributes`).
    var attributes: [String: String]? = nil
    var localStorage: [StorageWrite] = []
    var navigations: [Navigation] = []

    /// The copy that goes to disk: URLs and values of sensitive keys are masked, JSON values are
    /// masked inside, storage values are capped at 32 KiB, and the auth token is absent.
    var persistable: WebVisit {
        var copy = self
        copy.authToken = nil
        copy.requestedURL = Redactor.maskURL(requestedURL)
        copy.navigations = navigations.map {
            Navigation(url: Redactor.maskURL($0.url), phase: $0.phase, timestamp: $0.timestamp)
        }
        copy.localStorage = localStorage.filter { $0.operation == .clear || $0.key != nil }.map {
            let masked = Redactor.maskStorageValue($0.value, forKey: $0.key)
            return StorageWrite(operation: $0.operation, key: $0.key,
                                value: FieldCap.truncate(masked, toBytes: FieldCap.storageValue),
                                timestamp: $0.timestamp)
        }
        return copy
    }

    /// Where the page ended up: the last navigation, else what was asked for.
    var currentURL: String { navigations.last?.url ?? requestedURL }

    func matches(query: String) -> Bool {
        let needle = query.trimmingCharacters(in: .whitespaces)
        guard !needle.isEmpty else { return true }
        let haystacks = [title ?? "", requestedURL, currentURL] + localStorage.flatMap { [$0.key ?? "", $0.value ?? ""] }
        return haystacks.contains { $0.range(of: needle, options: .caseInsensitive) != nil }
    }
}

// MARK: - Spec v1 coding

extension WebVisit.StorageWrite: Codable {
    private enum Keys: String, CodingKey { case op, key, value, timestamp }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        guard let op = StorageOperation(rawValue: try c.decode(String.self, forKey: .op)) else {
            throw DecodingError.dataCorruptedError(forKey: .op, in: c, debugDescription: "unknown op")
        }
        let key = try c.decodeIfPresent(String.self, forKey: .key)
        let value = try c.decodeIfPresent(String.self, forKey: .value)
        switch op {
        case .set: guard key != nil else { throw DecodingError.keyNotFound(Keys.key, .init(codingPath: c.codingPath, debugDescription: "set needs key")) }
        case .remove:
            guard key != nil, value == nil else { throw DecodingError.dataCorruptedError(forKey: .key, in: c, debugDescription: "bad remove") }
        case .clear:
            guard key == nil, value == nil else { throw DecodingError.dataCorruptedError(forKey: .key, in: c, debugDescription: "bad clear") }
        }
        self.init(operation: op, key: key, value: value, timestamp: try c.decodeInstant(forKey: .timestamp))
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: Keys.self)
        try c.encode(operation.rawValue, forKey: .op)
        if operation != .clear { try c.encodeIfPresent(key, forKey: .key) }
        if operation == .set { try c.encodeIfPresent(value, forKey: .value) }
        try c.encode(SpecJSON.milliseconds(timestamp), forKey: .timestamp)
    }
}

extension WebVisit.Navigation: Codable {
    private enum Keys: String, CodingKey { case url, phase, timestamp }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        guard let phase = NavigationPhase(specName: try c.decode(String.self, forKey: .phase)) else {
            throw DecodingError.dataCorruptedError(forKey: .phase, in: c, debugDescription: "unknown phase")
        }
        self.init(url: try c.decode(String.self, forKey: .url), phase: phase,
                  timestamp: try c.decodeInstant(forKey: .timestamp))
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: Keys.self)
        try c.encode(url, forKey: .url)
        try c.encode(phase.specName, forKey: .phase)
        try c.encode(SpecJSON.milliseconds(timestamp), forKey: .timestamp)
    }
}

extension WebVisit: Codable {
    private enum Keys: String, CodingKey { case id, startedAt, title, requestedUrl, attributes, navigations, storage }

    /// Spec v1 visit. The auth token and the load payload are never read or written.
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        self.init(id: try c.decodeUUID(forKey: .id),
                  startedAt: try c.decodeInstant(forKey: .startedAt),
                  requestedURL: try c.decode(String.self, forKey: .requestedUrl),
                  authToken: nil,
                  title: try c.decodeIfPresent(String.self, forKey: .title),
                  attributes: try c.decodeIfPresent([String: String].self, forKey: .attributes),
                  localStorage: try c.decode([StorageWrite].self, forKey: .storage),
                  navigations: try c.decode([Navigation].self, forKey: .navigations))
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: Keys.self)
        try c.encode(SpecJSON.string(id), forKey: .id)
        try c.encode(SpecJSON.milliseconds(startedAt), forKey: .startedAt)
        if let title, !title.isEmpty { try c.encode(title, forKey: .title) }
        try c.encode(requestedURL, forKey: .requestedUrl)
        if let attributes, !attributes.isEmpty { try c.encode(attributes, forKey: .attributes) }
        try c.encode(navigations, forKey: .navigations)
        try c.encode(localStorage, forKey: .storage)
    }
}

/// The `web-trail.json` body.
struct WebTrailDocument: Codable, ReportsUnderstanding {
    var visits: [WebVisit]
    /// False when a visit was skipped for content this build does not know, or the file has an unknown key.
    private(set) var isFullyUnderstood = true

    private enum Keys: String, CodingKey { case visits }

    init(visits: [WebVisit]) { self.visits = visits }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        let records = try c.decode([LossyRecord<WebVisit>].self, forKey: .visits)
        visits = records.compactMap(\.value)
        isFullyUnderstood = records.allSatisfy(\.isUnderstood) && !decoder.hasUnknownKey(besides: ["visits"])
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: Keys.self)
        try c.encode(visits, forKey: .visits)
    }
}
