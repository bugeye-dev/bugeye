import Foundation
import Combine
import UIKit
import WebKit

// Sessions are main-thread state; disk writes are masked, coalesced and run on the I/O queue.
final class WebTrail: ObservableObject {
    static let shared = WebTrail(
        fileURL: BugeyeStorage.fileURL("web-trail.json"),
        legacyFileURL: BugeyeStorage.legacyDirectory?.appendingPathComponent("bugeye_webviews.json"))
    static let maxSessions = 20
    static let maxEntriesPerSession = 200
    static let maxPersistedBytes = 8 * 1024 * 1024
    static let maxValueLength = FieldCap.storageValue

    /// Newest first. Main thread only: WebKit delivers delegate callbacks there.
    @Published private(set) var sessions: [WebVisit] = []

    @Published private(set) var readOnlyReason: ReadOnlyReason?

    private let file: SpecFile?
    private let legacyFileURL: URL?
    /// On `ioQueue` only: the visits as last seen on disk, newest first.
    private var onDisk: [WebVisit] = []
    private var coalescer: WriteCoalescer!
    private var observers: [NSObjectProtocol] = []
    // Visits opened by the host this run that no web view has taken; loaded ones never join.
    private var unclaimed: Set<UUID> = []

    init(fileURL: URL?, legacyFileURL: URL? = nil, writeDelay: TimeInterval = 1) {
        file = fileURL.map { SpecFile(url: $0, format: "bugeye/web-trail") }
        self.legacyFileURL = legacyFileURL
        coalescer = WriteCoalescer(queue: .main, delay: writeDelay) { [weak self] in self?.writeSnapshot() }
        file?.onNoticeChange = { [weak self] in self?.publishNotice() }
        BugeyeStorage.ioQueue.async { [self] in load() }
        observers.append(
            BugeyeStorage.reloadWhenProtectedDataAvailable(on: BugeyeStorage.ioQueue) { [weak self] in self?.retryLoad()
            })
        observers.append(
            NotificationCenter.default.addObserver(
                forName: UIApplication.didEnterBackgroundNotification,
                object: nil, queue: .main
            ) { [weak self] _ in
                guard let self, self.coalescer.runNow() else { return }
                BugeyeStorage.flushInBackground(on: BugeyeStorage.ioQueue) {}
            })
    }

    deinit { for observer in observers { NotificationCenter.default.removeObserver(observer) } }

    func startSession(
        requestedURL: URL, authToken: String?, attributes: [String: String]? = nil, bound: Bool = false
    ) -> UUID {
        let session = WebVisit(
            startedAt: Date(), requestedURL: requestedURL.absoluteString,
            authToken: authToken, attributes: attributes)
        sessions.insert(session, at: 0)
        if !bound { unclaimed.insert(session.id) }
        if sessions.count > Self.maxSessions {
            for dropped in sessions.suffix(sessions.count - Self.maxSessions) { unclaimed.remove(dropped.id) }
            sessions.removeLast(sessions.count - Self.maxSessions)
        }
        persist()
        return session.id
    }

    /// The visit a main-frame load belongs to. `current` is the web view's visit, if it has one.
    func claimOrOpen(requestedURL: URL, current: UUID? = nil, isStart: Bool = true) -> UUID {
        let url = Self.normalized(requestedURL)
        // requestedURL is unmasked in memory, so it is the URL the host passed to started.
        let exact =
            isStart
            ? sessions.first {
                unclaimed.contains($0.id) && URL(string: $0.requestedURL).map(Self.normalized) == url
            } : nil
        let newest = current == nil ? sessions.first { unclaimed.contains($0.id) } : nil
        if let visit = exact ?? newest {
            unclaimed.remove(visit.id)
            return visit.id
        }
        if let current { return current }
        let id = startSession(requestedURL: requestedURL, authToken: nil)
        unclaimed.remove(id)
        return id
    }

    /// The URL as the spec compares it: lowercase scheme and host, no default port or fragment.
    static func normalized(_ url: URL) -> String {
        guard var parts = URLComponents(url: url, resolvingAgainstBaseURL: false) else { return url.absoluteString }
        parts.scheme = parts.scheme?.lowercased()
        parts.host = parts.host?.lowercased()
        parts.fragment = nil
        if (parts.scheme == "http" && parts.port == 80) || (parts.scheme == "https" && parts.port == 443) {
            parts.port = nil
        }
        if parts.path.isEmpty { parts.path = "/" }
        return parts.string ?? url.absoluteString
    }

    func contains(_ id: UUID) -> Bool { sessions.contains { $0.id == id } }

    func hasTitle(_ id: UUID) -> Bool { sessions.first { $0.id == id }?.title != nil }

    func setTitle(_ title: String?, for id: UUID) {
        guard let title, !title.isEmpty else { return }
        mutate(id) { $0.title = title }
    }

    func navigation(_ url: String, phase: NavigationPhase, for id: UUID) {
        mutate(id) { session in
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
        unclaimed.removeAll()
        coalescer.cancel()
        BugeyeStorage.ioQueue.async { [self] in
            onDisk = []
            file?.remove()
        }
    }

    private func mutate(_ id: UUID, _ change: (inout WebVisit) -> Void) {
        guard let index = sessions.firstIndex(where: { $0.id == id }) else { return }
        change(&sessions[index])
        persist()
    }

    private func persist() {
        coalescer.markDirty()
    }

    // Snapshots are masked on the I/O queue, so no secret sits in its copy either.
    private func writeSnapshot() {
        let snapshot = sessions
        BugeyeStorage.ioQueue.async { [self] in
            let masked = snapshot.map(\.persistable)
            // Visits on disk this process has not seen (a write racing the first load) stay, older.
            let known = Set(masked.map(\.id))
            let merged = masked + onDisk.filter { !known.contains($0.id) }
            onDisk = Self.capped(Array(merged.prefix(Self.maxSessions)), toBytes: Self.maxPersistedBytes)
            file?.writeDocument(WebTrailDocument(visits: onDisk.reversed()))
        }
    }

    // Sheds the oldest visits first; a lone oversize visit loses its oldest entries instead.
    static func capped(_ visits: [WebVisit], toBytes limit: Int) -> [WebVisit] {
        let encoder = SpecJSON.makeEncoder()
        func size(_ visit: WebVisit) -> Int { (try? encoder.encode(visit).count) ?? 0 }
        var kept: [WebVisit] = []
        var total = 0
        for visit in visits {
            let bytes = size(visit)
            if total + bytes > limit, !kept.isEmpty { break }
            kept.append(visit)
            total += bytes
        }
        guard var newest = kept.first, total > limit else { return kept }
        while size(newest) > limit, !(newest.localStorage.isEmpty && newest.navigations.isEmpty) {
            if newest.localStorage.count >= newest.navigations.count {
                newest.localStorage.removeFirst(max(1, newest.localStorage.count / 10))
            } else {
                newest.navigations.removeFirst(max(1, newest.navigations.count / 10))
            }
        }
        kept[0] = newest
        return kept
    }

    func flush() {
        coalescer.runNow()
        BugeyeStorage.flush()
    }

    private func load() {
        guard let file else { return }
        if let legacyFileURL { LegacyMigration.migrateWebTrail(from: legacyFileURL, to: file) }
        merge(file.readDocument(WebTrailDocument.self))
    }

    private func retryLoad() {
        guard let file, file.readOnlyReason == .unreadable else { return }
        merge(file.readDocument(WebTrailDocument.self))
        coalescer.markDirty()
    }

    private func publishNotice() {
        let reason = file?.noticeReason
        DispatchQueue.main.async { [self] in readOnlyReason = reason }
    }

    private func merge(_ read: SpecFile.DocumentRead<WebTrailDocument>) {
        let reason = file?.noticeReason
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
