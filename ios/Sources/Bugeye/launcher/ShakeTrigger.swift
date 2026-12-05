import UIKit

extension Notification.Name {
    static let bugeyeShakeDetected = Notification.Name("bugeye.shakeDetected")
}

enum ShakeTrigger {
    private static var observer: NSObjectProtocol?

    /// True between `start()` and the end of the process. Shakes are ignored until then, so an
    /// app that never calls `Bugeye.install()` is not affected by the `UIWindow` override below.
    static var isActive = false

    /// Toggles the tools whenever a shake is detected.
    static func start() {
        isActive = true
        guard observer == nil else { return }
        observer = NotificationCenter.default.addObserver(forName: .bugeyeShakeDetected,
                                                          object: nil,
                                                          queue: .main) { _ in
            OverlayPresenter.shared.toggle()
        }
    }

    /// Posts the shake notification when `motion` is a shake and shake handling is on.
    /// Returns whether it was posted.
    @discardableResult
    static func notifyIfShake(_ motion: UIEvent.EventSubtype,
                              isActive: Bool = ShakeTrigger.isActive,
                              opensOnShake: Bool = BugeyeConfig.shared.opensOnShake) -> Bool {
        guard motion == .motionShake, isActive, opensOnShake else { return false }
        NotificationCenter.default.post(name: .bugeyeShakeDetected, object: nil)
        return true
    }
}

extension UIWindow {
    // UIWindow is the last responder, so overriding here catches shakes no matter which view is focused.
    // Inert unless Bugeye is installed and `BugeyeConfig.opensOnShake` is on.
    open override func motionEnded(_ motion: UIEvent.EventSubtype, with event: UIEvent?) {
        ShakeTrigger.notifyIfShake(motion)
        super.motionEnded(motion, with: event)
    }
}
