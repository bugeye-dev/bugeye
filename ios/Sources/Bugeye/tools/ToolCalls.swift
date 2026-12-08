import Foundation

/// App code, wrapped: off the main thread, time-limited where the spec says so, and never throwing.
enum ToolCalls {
    static let readLimit: TimeInterval = 2
    static let matchLimit: TimeInterval = 0.5
    static let slowAfter: TimeInterval = 30

    enum Outcome<Value> {
        case value(Value)
        case failed(String)
        case timedOut
    }

    struct RunResult: Equatable {
        var succeeded: Bool
        var message: String
        var body: String?
    }

    /// Starts `work` off the main thread now. Past `limit` it gives up waiting and cancels the task.
    static func start<Value>(
        limit: TimeInterval?, _ work: @escaping @Sendable () async throws -> Value
    ) -> Pending<Value> {
        let pending = Pending<Value>()
        let task = Task.detached(priority: .userInitiated) {
            do {
                pending.resolve(.value(try await work()))
            } catch {
                pending.resolve(.failed(message(for: error)))
            }
        }
        if let limit {
            DispatchQueue.global(qos: .userInitiated).asyncAfter(deadline: .now() + limit) {
                if pending.resolve(.timedOut) { task.cancel() }
            }
        }
        return pending
    }

    /// The error's own message, else its type: a Swift error without a description bridges to a generic text.
    static func message(for error: Error) -> String {
        if let text = (error as? LocalizedError)?.errorDescription, !text.isEmpty { return text }
        let bridged = error as NSError
        let cocoa = [NSURLErrorDomain, NSCocoaErrorDomain, NSPOSIXErrorDomain].contains(bridged.domain)
        if type(of: error) is NSError.Type || cocoa { return bridged.localizedDescription }
        return String(describing: type(of: error))
    }

    /// An info value or a choice's current option.
    static func read(_ item: ToolItem) async -> Outcome<String?> {
        switch item.kind {
        case .info(_, let value): return await start(limit: readLimit, value).value()
        case .choice(_, _, let current, _): return await start(limit: readLimit, current).value()
        default: return .value(nil)
        }
    }

    static func run(_ action: @escaping @Sendable () async throws -> String?) async -> RunResult {
        switch await start(limit: nil, action).value() {
        case .value(let text): return RunResult(succeeded: true, message: nonEmpty(text) ?? "Done")
        case .failed(let message): return RunResult(succeeded: false, message: message)
        case .timedOut: return RunResult(succeeded: false, message: "Timed out")
        }
    }

    static func submit(_ form: ToolForm, values: [String: String]) async -> RunResult {
        switch await start(limit: nil, { try await form.submit(values) }).value() {
        case .value(let result):
            return RunResult(
                succeeded: result.isSuccess,
                message: nonEmpty(result.message) ?? (result.isSuccess ? "Done" : "Failed"),
                body: result.body)
        case .failed(let message): return RunResult(succeeded: false, message: message)
        case .timedOut: return RunResult(succeeded: false, message: "Timed out")
        }
    }

    /// Nil when `select` took the option, else its error.
    @MainActor
    static func select(_ option: String, with select: @MainActor (String) throws -> Void) -> String? {
        do {
            try select(option)
            return nil
        } catch {
            return message(for: error)
        }
    }

    private static func nonEmpty(_ text: String?) -> String? { text?.isEmpty == false ? text : nil }
}

extension ToolCalls.Outcome: Equatable where Value: Equatable {}

/// The outcome of app code started with `ToolCalls.start`; the first of result and time limit wins.
final class Pending<Value>: @unchecked Sendable {
    private let lock = NSLock()
    private var outcome: ToolCalls.Outcome<Value>?
    private var waiters: [(ToolCalls.Outcome<Value>) -> Void] = []

    @discardableResult
    func resolve(_ new: ToolCalls.Outcome<Value>) -> Bool {
        lock.lock()
        guard outcome == nil else {
            lock.unlock()
            return false
        }
        outcome = new
        let waiting = waiters
        waiters = []
        lock.unlock()
        waiting.forEach { $0(new) }
        return true
    }

    func value() async -> ToolCalls.Outcome<Value> {
        await withCheckedContinuation { continuation in whenDone { continuation.resume(returning: $0) } }
    }

    /// Blocks the calling thread until the outcome is in: not for a task, nor the main thread in the app.
    func wait() -> ToolCalls.Outcome<Value> {
        let semaphore = DispatchSemaphore(value: 0)
        let box = Box()
        whenDone {
            box.outcome = $0
            semaphore.signal()
        }
        semaphore.wait()
        return box.outcome ?? .timedOut
    }

    private final class Box: @unchecked Sendable { var outcome: ToolCalls.Outcome<Value>? }

    private func whenDone(_ handler: @escaping (ToolCalls.Outcome<Value>) -> Void) {
        lock.lock()
        if let outcome {
            lock.unlock()
            handler(outcome)
            return
        }
        waiters.append(handler)
        lock.unlock()
    }
}
