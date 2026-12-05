import Foundation
import Combine
import WebKit

/// The web trail (`web-trail.json`). The in-memory sessions update at once on the main thread;
/// the file is read and written on the I/O queue, and only ever holds masked data.
final class WebTrail: ObservableObject {
    static let shared = WebTrail(fileURL: BugeyeStorage.fileURL("web-trail.json"),
                                 legacyFileURL: BugeyeStorage.legacyDirectory?.appendingPathComponent("bugeye_webviews.json"))
    static let maxSessions = 20
    static let maxEntriesPerSession = 200
    /// One injected value (e.g. the whole currentUser JSON) is kept up to this many bytes.
    static let maxValueLength = FieldCap.storageValue

    /// Newest first. Main thread only: WebKit delivers delegate and script-message callbacks there.
    @Published private(set) var sessions: [WebVisit] = []

    /// Why changes are not being saved, if they are not. Published on main after the load.
    @Published private(set) var readOnlyReason: ReadOnlyReason?

    private let file: SpecFile?
    private let legacyFileURL: URL?
    /// On `ioQueue` only: the visits as last seen on disk, newest first (masked copies).
    private var onDisk: [WebVisit] = []
    private var observers: [NSObjectProtocol] = []

    init(fileURL: URL?, legacyFileURL: URL? = nil) {
        file = fileURL.map { SpecFile(url: $0, format: "bugeye/web-trail") }
        self.legacyFileURL = legacyFileURL
        BugeyeStorage.ioQueue.async { [self] in load() }
        observers.append(BugeyeStorage.reloadWhenProtectedDataAvailable(on: BugeyeStorage.ioQueue) { [weak self] in self?.retryLoad() })
    }

    deinit { for observer in observers { NotificationCenter.default.removeObserver(observer) } }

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
        let kept = FieldCap.truncate(value, toBytes: Self.maxValueLength)
        mutate(id) { session in
            session.localStorage.append(.init(operation: operation, key: key, value: kept, timestamp: Date()))
            if session.localStorage.count > Self.maxEntriesPerSession {
                session.localStorage.removeFirst(session.localStorage.count - Self.maxEntriesPerSession)
            }
        }
    }

    func clear() {
        sessions.removeAll()
        BugeyeStorage.ioQueue.async { [self] in
            onDisk = []
            file?.remove()
        }
    }

    /// Drops writes for a session that already aged out of the last 20.
    private func mutate(_ id: UUID, _ change: (inout WebVisit) -> Void) {
        guard let index = sessions.firstIndex(where: { $0.id == id }) else { return }
        change(&sessions[index])
        persist()
    }

    /// Whole-file rewrite off the main thread, in order, so a slow write never stalls a page load.
    /// Masking happens here too, so no secret reaches the queue's copy either.
    private func persist() {
        let snapshot = sessions
        BugeyeStorage.ioQueue.async { [self] in
            let masked = snapshot.map(\.persistable)
            // Visits still on disk that this process has not seen (a write racing the first load)
            // stay, older than everything in the snapshot.
            let known = Set(masked.map(\.id))
            let merged = masked + onDisk.filter { !known.contains($0.id) }
            onDisk = Array(merged.prefix(Self.maxSessions))
            file?.writeDocument(WebTrailDocument(visits: onDisk.reversed()))
        }
    }

    /// Waits for pending writes. Tests only.
    func flush() { BugeyeStorage.flush() }

    private func load() {
        guard let file else { return }
        if let legacyFileURL { LegacyMigration.migrateWebTrail(from: legacyFileURL, to: file) }
        merge(file.readDocument(WebTrailDocument.self))
    }

    /// Protected data became available: read again if the first read failed, and write what happened since.
    private func retryLoad() {
        guard let file, file.readOnlyReason == .unreadable else { return }
        merge(file.readDocument(WebTrailDocument.self))
        DispatchQueue.main.async { self.persist() }
    }

    private func merge(_ read: SpecFile.DocumentRead<WebTrailDocument>) {
        let reason = file?.readOnlyReason
        if case .loaded(let document) = read {
            // On disk oldest first; held newest first.
            let loaded = Array(document.visits.map(\.persistable).reversed().prefix(Self.maxSessions))
            onDisk = loaded
            DispatchQueue.main.async { [self] in
                let known = Set(sessions.map(\.id))
                sessions = Array((sessions + loaded.filter { !known.contains($0.id) }).prefix(Self.maxSessions))
                readOnlyReason = reason
            }
        } else {
            DispatchQueue.main.async { self.readOnlyReason = reason }
        }
    }
}
