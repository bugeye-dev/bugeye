import Foundation
import Combine
import UIKit

enum LaunchTimer {
    private static var origin = Date()
    private static var prewarmed = false
    private static var coldStartRecorded = false
    private static var backgroundedAt: Date?
    private static var fullyDrawn: Set<LaunchMetric> = []
    private static var observers: [NSObjectProtocol] = []

    /// Call as early as possible, from the App's init.
    static func install() {
        guard observers.isEmpty else { return }
        prewarmed = ProcessInfo.processInfo.environment["ActivePrewarm"] == "1"
        origin = prewarmed ? Date() : (processStartDate() ?? Date())

        let center = NotificationCenter.default
        observers.append(
            center.addObserver(forName: UIScene.didActivateNotification, object: nil, queue: .main) { _ in
                sceneDidActivate()
            })
        // Apps without scenes never post the scene notification.
        observers.append(
            center.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { _ in
                if UIApplication.shared.connectedScenes.isEmpty { sceneDidActivate() }
            })
        observers.append(
            center.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { _ in
                backgroundedAt = Date()
            })
    }

    /// Records once per metric per process, on the next frame so it ends when content is drawn.
    static func markFullyDrawn(_ metric: LaunchMetric) {
        DispatchQueue.main.async {
            guard !fullyDrawn.contains(metric) else { return }
            fullyDrawn.insert(metric)
            NextFrame.after {
                LaunchStats.shared.add(metric, durationMs: milliseconds(since: origin), prewarmed: prewarmed)
            }
        }
    }

    private static func sceneDidActivate() {
        if !coldStartRecorded {
            coldStartRecorded = true
            // A launch also posts willEnterForeground. That must not count as a hot start later.
            backgroundedAt = nil
            NextFrame.after {
                LaunchStats.shared.add(.coldStart, durationMs: milliseconds(since: origin), prewarmed: prewarmed)
            }
        } else if let start = backgroundedAt {
            backgroundedAt = nil
            NextFrame.after {
                LaunchStats.shared.add(.hotStart, durationMs: milliseconds(since: start))
            }
        }
    }

    private static func milliseconds(since start: Date) -> Int {
        Int((Date().timeIntervalSince(start) * 1000).rounded())
    }

    static func processStartDate() -> Date? {
        var info = kinfo_proc()
        var size = MemoryLayout<kinfo_proc>.stride
        var mib: [Int32] = [CTL_KERN, KERN_PROC, KERN_PROC_PID, getpid()]
        guard sysctl(&mib, u_int(mib.count), &info, &size, nil, 0) == 0 else { return nil }
        let started = info.kp_proc.p_un.__p_starttime
        return Date(timeIntervalSince1970: TimeInterval(started.tv_sec) + TimeInterval(started.tv_usec) / 1_000_000)
    }
}

/// Runs `work` on the next display refresh, once the frame being built is on screen.
private final class NextFrame: NSObject {
    private var link: CADisplayLink?
    private var work: (() -> Void)?
    /// Keeps each waiter alive: the run loop only retains the link while it is scheduled.
    private static var pending: Set<NextFrame> = []

    static func after(_ work: @escaping () -> Void) {
        let waiter = NextFrame()
        waiter.work = work
        pending.insert(waiter)
        let link = CADisplayLink(target: waiter, selector: #selector(tick))
        waiter.link = link
        link.add(to: .main, forMode: .common)
    }

    @objc private func tick() {
        link?.invalidate()
        link = nil
        work?()
        work = nil
        Self.pending.remove(self)
    }
}
