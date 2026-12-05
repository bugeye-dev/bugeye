import Foundation
import Combine
import UIKit

final class PerfMonitor: ObservableObject {
    static let shared = PerfMonitor()
    /// Two minutes of one-second samples.
    static let historyLength = 120

    struct Sample: Equatable {
        let date: Date
        /// All threads together, % of one core (can exceed 100).
        let cpu: Double
        let footprintMB: Double
        /// Headroom before iOS kills the app; nil on the simulator.
        let availableMB: Double?
        let fps: Int?
    }

    @Published private(set) var history: [Sample] = []
    /// Busiest first.
    @Published private(set) var threads: [ThreadInfo] = []
    @Published private(set) var peakFootprintMB: Double = 0
    @Published private(set) var memoryWarnings: [Date] = []
    @Published private(set) var thermalState = ProcessInfo.processInfo.thermalState

    var latest: Sample? { history.last }

    private let queue = DispatchQueue(label: "dev.bugeye.performance", qos: .utility)
    private var clients = 0
    private var timer: DispatchSourceTimer?
    private let frameCounter = FrameCounter()
    private var observers: [NSObjectProtocol] = []

    private init() {
        let center = NotificationCenter.default
        observers.append(center.addObserver(forName: UIApplication.didReceiveMemoryWarningNotification, object: nil, queue: .main) { [weak self] _ in
            self?.memoryWarnings.append(Date())
        })
        observers.append(center.addObserver(forName: ProcessInfo.thermalStateDidChangeNotification, object: nil, queue: .main) { [weak self] _ in
            self?.thermalState = ProcessInfo.processInfo.thermalState
        })
    }

    /// Start sampling (main thread). Balanced by `release()`.
    func acquire() {
        clients += 1
        guard clients == 1 else { return }
        frameCounter.start()
        let timer = DispatchSource.makeTimerSource(queue: queue)
        timer.schedule(deadline: .now(), repeating: 1, leeway: .milliseconds(100))
        timer.setEventHandler { [weak self] in self?.sample() }
        timer.resume()
        self.timer = timer
    }

    func release() {
        clients = max(0, clients - 1)
        guard clients == 0 else { return }
        timer?.cancel()
        timer = nil
        frameCounter.stop()
    }

    private func sample() {
        let threads = MachStats.threads()
        let footprint = MachStats.memoryFootprint().map { Double($0) / 1_048_576 } ?? 0
        let available = MachStats.availableMemory().map { Double($0) / 1_048_576 }
        let sample = Sample(date: Date(), cpu: MachStats.totalCPU(threads), footprintMB: footprint,
                            availableMB: available, fps: frameCounter.framesLastSecond)
        DispatchQueue.main.async {
            self.threads = threads
            self.peakFootprintMB = max(self.peakFootprintMB, footprint)
            self.history.append(sample)
            if self.history.count > Self.historyLength {
                self.history.removeFirst(self.history.count - Self.historyLength)
            }
        }
    }
}

/// Frames actually drawn per second, from a display link on the main run loop. A frozen or
/// overloaded main thread shows up here first: 60 (or 120 on ProMotion) is smooth.
final class FrameCounter: NSObject {
    private var link: CADisplayLink?
    private let lock = NSLock()
    private var frames = 0
    private var windowStart: CFTimeInterval = 0
    private var lastCount: Int?

    var framesLastSecond: Int? {
        lock.lock()
        defer { lock.unlock() }
        return lastCount
    }

    func start() {
        DispatchQueue.main.async {
            guard self.link == nil else { return }
            let link = CADisplayLink(target: self, selector: #selector(self.tick(_:)))
            link.add(to: .main, forMode: .common)
            self.link = link
        }
    }

    func stop() {
        DispatchQueue.main.async {
            self.link?.invalidate()
            self.link = nil
            self.lock.lock()
            self.lastCount = nil
            self.lock.unlock()
        }
    }

    @objc private func tick(_ link: CADisplayLink) {
        if windowStart == 0 { windowStart = link.timestamp }
        frames += 1
        let elapsed = link.timestamp - windowStart
        guard elapsed >= 1 else { return }
        lock.lock()
        lastCount = Int((Double(frames) / elapsed).rounded())
        lock.unlock()
        frames = 0
        windowStart = link.timestamp
    }
}
