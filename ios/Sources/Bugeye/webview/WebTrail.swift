import Foundation
import Combine
import WebKit

final class WebTrail: ObservableObject {
    static let shared = WebTrail(fileURL: WebTrail.defaultFileURL)
    static let maxSessions = 20
    static let maxEntriesPerSession = 200
    /// One injected value (e.g. the whole currentUser JSON) is kept up to this many characters.
    static let maxValueLength = 32_768

    /// Newest first. Main thread only — WebKit delivers delegate and script-message callbacks there.
    @Published private(set) var sessions: [WebVisit] = []

    private let fileURL: URL?
    private let ioQueue = DispatchQueue(label: "dev.bugeye.webviews")

    private static var defaultFileURL: URL? {
        guard let directory = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first else {
            return nil
        }
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        return directory.appendingPathComponent("bugeye_webviews.json")
    }

    init(fileURL: URL?) {
        self.fileURL = fileURL
        guard let fileURL, let data = try? Data(contentsOf: fileURL) else { return }
        if let decoded = Self.decodeSessions(data) {
            // Stored oldest first.
            sessions = Array(decoded.reversed().prefix(Self.maxSessions))
        } else {
            // Not a list of sessions at all. Set the file aside rather than let the next write
            // replace it: what the user had stays recoverable.
            let aside = fileURL.appendingPathExtension("unreadable")
            try? FileManager.default.removeItem(at: aside)
            try? FileManager.default.moveItem(at: fileURL, to: aside)
        }
    }

    /// Decodes each session on its own, so one damaged or newer-format entry costs only itself.
    /// Returns nil when `data` is not a JSON array.
    private static func decodeSessions(_ data: Data) -> [WebVisit]? {
        struct Lossy: Decodable {
            let value: WebVisit?
            init(from decoder: Decoder) throws { value = try? WebVisit(from: decoder) }
        }
        guard let boxes = try? decoder.decode([Lossy].self, from: data) else { return nil }
        return boxes.compactMap(\.value)
    }

    func startSession(requestedURL: URL, authToken: String?) -> UUID {
        let session = WebVisit(startedAt: Date(), requestedURL: requestedURL.absoluteString,
                                             authToken: authToken)
        sessions.insert(session, at: 0)
        if sessions.count > Self.maxSessions {
            sessions.removeLast(sessions.count - Self.maxSessions)
        }
        persist()
        return session.id
    }

    func setTitle(_ title: String?, for id: UUID) {
        guard let title, !title.isEmpty else { return }
        mutate(id) { $0.title = title }
    }

    func navigation(_ url: String, phase: NavigationPhase, for id: UUID) {
        mutate(id) { session in
            // Dedupe: the same URL in the same phase twice in a row adds nothing.
            if let last = session.navigations.last, last.url == url, last.phase == phase { return }
            session.navigations.append(.init(url: url, phase: phase, timestamp: Date()))
            if session.navigations.count > Self.maxEntriesPerSession {
                session.navigations.removeFirst(session.navigations.count - Self.maxEntriesPerSession)
            }
        }
    }

    func storage(_ operation: StorageOperation, key: String?, value: String?, for id: UUID) {
        let kept = value.map { text -> String in
            guard text.count > Self.maxValueLength else { return text }
            return String(text.prefix(Self.maxValueLength)) + "… (cut at \(Self.maxValueLength) of \(text.count) characters)"
        }
        mutate(id) { session in
            session.localStorage.append(.init(operation: operation, key: key, value: kept, timestamp: Date()))
            if session.localStorage.count > Self.maxEntriesPerSession {
                session.localStorage.removeFirst(session.localStorage.count - Self.maxEntriesPerSession)
            }
        }
    }

    func clear() {
        sessions.removeAll()
        let fileURL = fileURL
        ioQueue.async {
            if let fileURL { try? FileManager.default.removeItem(at: fileURL) }
        }
    }

    /// Drops writes for a session that already aged out of the last 20.
    private func mutate(_ id: UUID, _ change: (inout WebVisit) -> Void) {
        guard let index = sessions.firstIndex(where: { $0.id == id }) else { return }
        change(&sessions[index])
        persist()
    }

    /// Whole-file rewrite off the main thread, in order, so a slow write never stalls a page load.
    private func persist() {
        guard let fileURL else { return }
        let snapshot = sessions.reversed().map(\.persistable)
        ioQueue.async {
            guard let data = try? Self.encoder.encode(snapshot) else { return }
            try? data.write(to: fileURL, options: .atomic)
        }
    }

    /// Waits for pending writes. Tests only.
    func flush() {
        ioQueue.sync {}
    }

    private static let encoder: JSONEncoder = {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .millisecondsSince1970
        return encoder
    }()

    private static let decoder: JSONDecoder = {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .millisecondsSince1970
        return decoder
    }()
}

/// One per web view. Owns the session id, so writes from two web views open at once land on
/// the right session.
