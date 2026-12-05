import Foundation
import Combine

struct ProfileEntry: Identifiable, Equatable {
    let id: String
    let function: String
    let image: String
    let isAppCode: Bool
    let selfSamples: Int
    let totalSamples: Int
}

struct ProfileResult: Equatable {
    let threadName: String
    let duration: TimeInterval
    let sampleCount: Int
    let entries: [ProfileEntry]
    var runningSamples = 0
    var idleSamples = 0
    /// Waiting on a lock, I/O or timer. On main that is a freeze in the making.
    var blockedSamples = 0

    /// Ranked without wait states, or an idle main thread would always be the top row.
    var bySelf: [ProfileEntry] {
        entries.filter { $0.selfSamples > 0 && !SamplingProfiler.waitFunctions.contains($0.function) }
            .sorted { $0.selfSamples > $1.selfSamples }
    }

    var summary: String {
        String(
            format: "Running %.0f%% · idle in run loop %.0f%% · blocked %.0f%%",
            percent(runningSamples), percent(idleSamples), percent(blockedSamples))
    }

    func percent(_ samples: Int) -> Double {
        sampleCount == 0 ? 0 : Double(samples) / Double(sampleCount) * 100
    }

    var report: String {
        var lines = [
            "Profile of \(threadName): \(sampleCount) samples over \(String(format: "%.1f", duration)) s",
            summary, "", "Self (doing the work itself):"
        ]
        lines += bySelf.prefix(25).map {
            String(format: "%5.1f%%  %@  [%@]", percent($0.selfSamples), $0.function, $0.image)
        }
        lines += ["", "Total (it or what it called):"]
        lines += entries.prefix(40).map {
            String(format: "%5.1f%%  %@  [%@]", percent($0.totalSamples), $0.function, $0.image)
        }
        return lines.joined(separator: "\n")
    }
}

final class SamplingProfiler: ObservableObject {
    static let shared = SamplingProfiler()
    static let sampleInterval: TimeInterval = 0.01

    static let waitFunctions: Set<String> = [
        "mach_msg2_trap", "mach_msg_trap", "mach_msg_overwrite_trap",
        "semaphore_wait_trap", "semaphore_timedwait_trap",
        "__psynch_cvwait", "__psynch_mutexwait", "__psynch_rw_rdlock", "__psynch_rw_wrlock",
        "__ulock_wait", "__ulock_wait2", "__semwait_signal", "__workq_kernreturn",
        "kevent", "kevent_id", "kevent_qos", "__select", "__select_nocancel", "__pselect", "poll"
    ]

    @Published private(set) var isRunning = false
    @Published private(set) var progress: Double = 0
    @Published private(set) var result: ProfileResult?

    func profile(threadId: UInt64, name: String, duration: TimeInterval = 5) {
        guard !isRunning else { return }
        isRunning = true
        progress = 0
        let sampler = Thread { [weak self] in
            let samples = Self.collect(threadId: threadId, duration: duration) { fraction in
                DispatchQueue.main.async { self?.progress = fraction }
            }
            let result = Self.aggregate(
                samples, threadName: name, duration: duration,
                symbolicate: MachStats.symbolicate)
            DispatchQueue.main.async {
                self?.result = result
                self?.isRunning = false
                self?.progress = 1
            }
        }
        sampler.name = "dev.bugeye.profiler"
        sampler.qualityOfService = .userInitiated
        sampler.start()
    }

    /// Runs on the sampler thread, never the one being sampled.
    private static func collect(
        threadId: UInt64, duration: TimeInterval,
        progress: (Double) -> Void
    ) -> [[UInt]] {
        guard threadId != MachStats.currentThreadId, let port = MachStats.port(ofThreadWithId: threadId) else {
            return []
        }
        defer { MachStats.releasePort(port) }
        var samples: [[UInt]] = []
        samples.reserveCapacity(Int(duration / sampleInterval))
        let start = Date()
        var lastReported = 0.0
        while true {
            let elapsed = Date().timeIntervalSince(start)
            guard elapsed < duration else { break }
            let stack = MachStats.rawBacktrace(of: port)
            if stack.isEmpty { break }
            samples.append(stack)
            if elapsed - lastReported >= 0.25 {
                lastReported = elapsed
                progress(elapsed / duration)
            }
            Thread.sleep(forTimeInterval: sampleInterval)
        }
        return samples
    }

    static func aggregate(
        _ samples: [[UInt]], threadName: String, duration: TimeInterval,
        symbolicate: ([UInt]) -> [StackFrame]
    ) -> ProfileResult {
        let unique = Array(Set(samples.flatMap { $0 }))
        // Lookup steps back a byte, so a sample on a function's first instruction lands in its caller.
        var frameByAddress: [UInt: StackFrame] = [:]
        for frame in symbolicate(unique) {
            frameByAddress[frame.address] = frame
        }
        var selfCounts: [String: Int] = [:]
        var totalCounts: [String: Int] = [:]
        var descriptions: [String: StackFrame] = [:]
        var running = 0
        var idle = 0
        var blocked = 0

        for stack in samples {
            var seen = Set<String>()
            var functions: [String] = []
            for (depth, address) in stack.enumerated() {
                guard let frame = frameByAddress[address] else { continue }
                let function = frame.symbol ?? String(format: "0x%llx", UInt64(frame.imageOffset))
                functions.append(function)
                let key = "\(frame.image)|\(function)"
                descriptions[key] = frame
                if depth == 0 { selfCounts[key, default: 0] += 1 }
                if seen.insert(key).inserted { totalCounts[key, default: 0] += 1 }
            }
            switch classify(functions) {
            case .running: running += 1
            case .idle: idle += 1
            case .blocked: blocked += 1
            }
        }
        let entries = totalCounts.map { key, total -> ProfileEntry in
            let frame = descriptions[key]
            let function = frame?.symbol ?? frame.map { String(format: "0x%llx", UInt64($0.imageOffset)) } ?? "?"
            return ProfileEntry(
                id: key, function: function, image: frame?.image ?? "?",
                isAppCode: frame?.isAppCode ?? false, selfSamples: selfCounts[key] ?? 0,
                totalSamples: total)
        }
        .sorted { $0.totalSamples != $1.totalSamples ? $0.totalSamples > $1.totalSamples : $0.id < $1.id }
        return ProfileResult(
            threadName: threadName, duration: duration, sampleCount: samples.count,
            entries: entries, runningSamples: running, idleSamples: idle, blockedSamples: blocked)
    }

    enum SampleState { case running, idle, blocked }

    static func classify(_ functions: [String]) -> SampleState {
        guard let leaf = functions.first, waitFunctions.contains(leaf) else { return .running }
        return functions.contains { $0.contains("__CFRunLoopServiceMachPort") } ? .idle : .blocked
    }
}
