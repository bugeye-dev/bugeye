import Foundation
import Combine
import UIKit

/// The `session-state.json` body: internal state, not part of the spec's exports.
struct SessionStateDocument: Codable {
    var marker: ExitMarker
}

struct ExitMarker: Codable, Equatable {
    var startedAt: Date
    var lastUpdate: Date
    var inForeground = false
    var cleanExit = false
    var footprintMB: Double?
    var peakFootprintMB: Double?
    /// Headroom before the memory limit; nil on the simulator.
    var availableMB: Double?
    var memoryWarnings = 0
    var debuggerAttached = false
    var build: String
}

enum PreviousRun: Equatable {
    /// First launch with the tools, or the marker was cleared.
    case unknown
    case clean
    /// An uncaught exception was recorded during it (already in the Exceptions log).
    case crashed(type: String)
    /// Ended in the foreground with no clean exit and no exception.
    case killed(ExitMarker)
    /// Same, but a debugger was attached — almost always Xcode's Stop button, not a bug.
    case stoppedByDebugger(ExitMarker)
}

/// Tracks whether the last run ended cleanly. Its marker is rewritten every few seconds, so all of
/// its work runs on `BugeyeStorage.criticalQueue` (shared with the crash log, never with bulk
/// stores); the lifecycle handlers that must land before the
/// process is suspended wait for it (the marker is one of the two synchronous writes).
final class ExitWatch: ObservableObject {
    static let shared = ExitWatch(fileURL: BugeyeStorage.fileURL("session-state.json"),
                                  legacyFileURL: BugeyeStorage.legacyDirectory?.appendingPathComponent("bugeye_session.json"),
                                  store: .shared)
    static let updateInterval: TimeInterval = 5

    @Published private(set) var previous: PreviousRun = .unknown

    private let file: SpecFile?
    private let legacyFileURL: URL?
    private let store: CrashLog
    private var queue: DispatchQueue { BugeyeStorage.criticalQueue }
    /// Touched only on the I/O queue.
    private var marker: ExitMarker
    private var timer: DispatchSourceTimer?
    private var observers: [NSObjectProtocol] = []

    init(fileURL: URL?, legacyFileURL: URL? = nil, store: CrashLog) {
        file = fileURL.map { SpecFile(url: $0, format: "bugeye/session-state") }
        self.legacyFileURL = legacyFileURL
        self.store = store
        let build = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "?"
        marker = ExitMarker(startedAt: Date(), lastUpdate: Date(), build: build)
    }

    /// Call once at launch, before anything else can crash. Returns at once: the previous run is
    /// read and judged on the I/O queue, and `previous` is published to main.
    func start() {
        // Queued first, so the previous marker is read before any lifecycle write replaces it.
        queue.async { [self] in begin() }
        observeLifecycle()
        startTimer()
    }

    /// Waits for pending I/O. Tests only.
    func flush() { BugeyeStorage.flushCritical() }

    /// On the I/O queue.
    private func begin() {
        if let file, let legacyFileURL { LegacyMigration.migrateSessionState(from: legacyFileURL, to: file) }
        var previousMarker: ExitMarker?
        if let file, case .loaded(let document) = file.readDocument(SessionStateDocument.self) {
            previousMarker = document.marker
        }
        let verdict = Self.classify(previousMarker, records: store.recordsOnQueue)
        if case .killed(let lastSeen) = verdict {
            store.recordOnQueue(Self.record(forKilledSession: lastSeen))
        }
        marker.debuggerAttached = MachStats.isDebuggerAttached()
        write()
        DispatchQueue.main.async { self.previous = verdict }
    }

    // MARK: - Verdict

    static func classify(_ previous: ExitMarker?, records: [CrashEntry]) -> PreviousRun {
        guard let previous else { return .unknown }
        guard previous.inForeground, !previous.cleanExit else { return .clean }
        // Only `.uncaught` counts: it is written solely by the exception handler. Errors the app
        // logs itself (`.handledError`) say nothing about how the run ended.
        if let exception = records.first(where: { $0.kind == .uncaught && $0.timestamp >= previous.startedAt }) {
            return .crashed(type: exception.type)
        }
        return previous.debuggerAttached ? .stoppedByDebugger(previous) : .killed(previous)
    }

    /// Low headroom or a memory warning shortly before the end points at an out-of-memory kill.
    static func likelyCause(_ marker: ExitMarker) -> String {
        if let available = marker.availableMB, available < 100 {
            return "Out of memory: only \(Int(available)) MB was left before iOS's limit at the last reading."
        }
        if marker.memoryWarnings > 0 {
            return "Possibly out of memory: iOS sent \(marker.memoryWarnings) memory warning\(marker.memoryWarnings == 1 ? "" : "s") during the session."
        }
        return """
            Not memory pressure at the last reading — most likely a Swift crash (force-unwrap, fatalError, \
            out-of-range index) or a watchdog kill (main thread blocked too long). Check your crash reporter or MetricKit \
            for this time.
            """
    }

    static func record(forKilledSession marker: ExitMarker) -> CrashEntry {
        var details: [String: String] = [
            "session-started": dateFormatter.string(from: marker.startedAt),
            "last-seen-alive": dateFormatter.string(from: marker.lastUpdate),
            "build": marker.build,
            "memory-warnings": "\(marker.memoryWarnings)",
            "likely-cause": likelyCause(marker)
        ]
        if let footprint = marker.footprintMB { details["memory-mb-at-last-reading"] = String(format: "%.0f", footprint) }
        if let peak = marker.peakFootprintMB { details["peak-memory-mb"] = String(format: "%.0f", peak) }
        if let available = marker.availableMB { details["headroom-mb-at-last-reading"] = String(format: "%.0f", available) }
        return CrashEntry(
            kind: .abnormalExit,
            type: "Died in the foreground",
            message: "The last session ended while on screen with no clean exit and no exception. \(likelyCause(marker))",
            stackTrace: nil,
            threadName: nil,
            timestamp: marker.lastUpdate,
            details: details
        )
    }

    // MARK: - Keeping the marker current

    private func observeLifecycle() {
        let center = NotificationCenter.default
        let foreground: (Notification) -> Void = { [weak self] _ in
            self?.queue.async {
                self?.marker.inForeground = true
                self?.sampleLocked()
            }
        }
        observers.append(center.addObserver(forName: UIApplication.didFinishLaunchingNotification, object: nil, queue: .main) { note in
            // A background launch (push, fetch) is not "on screen".
            guard UIApplication.shared.applicationState != .background else { return }
            foreground(note)
        })
        observers.append(center.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main, using: foreground))
        // Written synchronously: the process may be suspended or ended right after these.
        observers.append(center.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { [weak self] _ in
            BugeyeStorage.criticalSync {
                self?.marker.inForeground = false
                self?.write()
            }
        })
        observers.append(center.addObserver(forName: UIApplication.willTerminateNotification, object: nil, queue: .main) { [weak self] _ in
            BugeyeStorage.criticalSync {
                self?.marker.cleanExit = true
                self?.write()
            }
        })
        observers.append(center.addObserver(forName: UIApplication.didReceiveMemoryWarningNotification, object: nil, queue: .main) { [weak self] _ in
            self?.queue.async {
                self?.marker.memoryWarnings += 1
                self?.sampleLocked()
            }
        })
    }

    private func startTimer() {
        let timer = DispatchSource.makeTimerSource(queue: queue)
        timer.schedule(deadline: .now() + Self.updateInterval, repeating: Self.updateInterval, leeway: .seconds(1))
        timer.setEventHandler { [weak self] in
            guard let self, self.marker.inForeground else { return }
            self.sampleLocked()
        }
        timer.resume()
        self.timer = timer
    }

    /// On the I/O queue only.
    private func sampleLocked() {
        if let footprint = MachStats.memoryFootprint() {
            let megabytes = Double(footprint) / 1_048_576
            marker.footprintMB = megabytes
            marker.peakFootprintMB = max(marker.peakFootprintMB ?? 0, megabytes)
        }
        marker.availableMB = MachStats.availableMemory().map { Double($0) / 1_048_576 }
        marker.debuggerAttached = MachStats.isDebuggerAttached()
        marker.lastUpdate = Date()
        write()
    }

    /// On the I/O queue only.
    private func write() {
        file?.writeDocument(SessionStateDocument(marker: marker))
    }

    static let dateFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return formatter
    }()
}
