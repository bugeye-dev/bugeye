import Foundation
import Combine

enum CrashCapture {
    private static var previousHandler: (@convention(c) (NSException) -> Void)?
    private static var installed = false

    /// Installs the NSException handler, chaining to whatever was there. Called once the first
    /// scene is active, so a handler installed by a crash reporter during launch is the one we
    /// chain to — installing earlier would let that reporter silently replace ours.
    static func installUncaughtExceptionHandler() {
        guard !installed else { return }
        installed = true
        previousHandler = NSGetUncaughtExceptionHandler()
        NSSetUncaughtExceptionHandler { exception in
            CrashLog.shared.record(CrashEntry(
                kind: .uncaught,
                type: exception.name.rawValue,
                message: exception.reason,
                stackTrace: exception.callStackSymbols.joined(separator: "\n"),
                threadName: CrashLog.currentThreadName,
                timestamp: Date()
            ), synchronous: true)
            CrashCapture.previousHandler?(exception)
        }
    }

    static func networkBreadcrumb(for transaction: HttpExchange) {
        if let message = breadcrumbMessage(for: transaction) {
            CrashLog.shared.breadcrumb(message)
        }
    }

    /// Breadcrumb for a call that failed or returned >= 400.
    /// Calls served by a mock are skipped there too; a pass-through rule's calls really ran, so stay.
    static func breadcrumbMessage(for transaction: HttpExchange) -> String? {
        guard !transaction.isMocked || transaction.mockReachedNetwork else { return nil }
        let path = transaction.path.components(separatedBy: "?").first ?? transaction.path
        if transaction.state == .failed, let error = transaction.errorDescription, error != "Cancelled" {
            return "net err: \(transaction.method) \(path) (\(error))"
        }
        if let code = transaction.statusCode, code >= 400 {
            return "net \(code): \(transaction.method) \(path)"
        }
        return nil
    }

    static func metricKitDiagnostic(_ info: [String: Any]) {
        CrashLog.shared.record(record(fromMetricKit: info))
    }

    /// One MetricKit diagnostic, from a MetricKit-style property map (see `Bugeye.logCrash`).
    static func record(fromMetricKit info: [String: Any]) -> CrashEntry {
        func text(_ key: String) -> String? {
            guard let value = info[key] else { return nil }
            let string = "\(value)"
            return string.isEmpty || string == "unknown" ? nil : string
        }
        let diagnosticType = text("diagnostic-type") ?? "diagnostic"
        let isCrash = diagnosticType == "crash"
        let type: String
        let message: String?
        switch diagnosticType {
        case "crash":
            let signal = [text("exception-type-name"), text("signal-name")].compactMap { $0 }.joined(separator: " / ")
            type = text("exception-name") ?? (signal.isEmpty ? "Crash" : signal)
            message = text("exception-message") ?? text("termination-reason")
        case "hang":
            type = "Hang"
            message = text("hang-seconds").map { "Main thread blocked for \($0) s" }
        default:
            type = diagnosticType
            message = nil
        }
        let frames = text("crashed-thread-frames") ?? text("main-thread-frames")
        var details: [String: String] = [:]
        for key in ["last-screen", "diagnostic-app-version",
                    "termination-reason", "signal-name", "exception-type-name", "vm-region-info"] {
            if let value = text(key) { details[key] = value }
        }
        let windowEnd = (info["payload-window-end"] as? Double).map { Date(timeIntervalSince1970: $0) }
        return CrashEntry(
            kind: isCrash ? .crash : .diagnostic,
            type: type,
            message: message,
            stackTrace: frames?.replacingOccurrences(of: " ; ", with: "\n"),
            threadName: nil,
            timestamp: windowEnd ?? Date(),
            details: details
        )
    }
}
